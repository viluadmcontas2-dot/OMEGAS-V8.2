package com.omegas.prohub.diagnostico

import android.content.Context
import android.os.SystemClock
import com.omegas.prohub.calibration.KMapLiveAxes
import com.omegas.prohub.ecu.Mp48Telemetry
import com.omegas.prohub.settings.AppSettings
import com.omegas.prohub.storage.AppPaths
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Coordenador da inteligência embarcada (SOMENTE LEITURA).
 * Recebe quadros MP48 e OBD no mesmo relógio, calcula métricas, detecta eventos,
 * mantém linha de base na gasolina (Welford), gera sugestões e rastreia mudanças de parâmetros.
 */
class DiagnosticoCoordinator(
    private val context: Context,
    private val settings: AppSettings,
    private val paths: AppPaths,
) {
    companion object {
        private const val OBD_FAST_STALE_MS = 3_000L
        private const val OBD_SLOW_STALE_MS = 18_000L
        private const val SUMMARY_FLUSH_EVERY_FRAMES = 25
    }

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "omegas-diagnostico").apply { isDaemon = true }
    }

    private val storage = ExternalSessionStorage(context, settings, paths.externalRoot)
    private val baselineFile: File by lazy { File(storage.aprendizadoDir(), "gasoline_baseline.json") }
    private val baseline: GasolineBaselineStore by lazy { GasolineBaselineStore(baselineFile) }
    private val changelog: ParameterChangelogTracker by lazy { ParameterChangelogTracker(storage.mudancasDir()) }
    private val suggestionEngine = DiagnosticoSuggestionEngine()
    private val tripStats = TripStatsAccumulator()

    @Volatile private var ecuParams = EcuReadOnlyParams(
        rpmBins = KMapLiveAxes.rpmBins(),
        petrolBins = com.omegas.prohub.calibration.KMapPhysicalAxes.petrolBins(),
    )

    private val eventEngine = DiagnosticoEventEngine(
        configProvider = { buildConfig() },
        ecuParamsProvider = { ecuParams },
        baselineProvider = { baseline },
        onEventFinalized = { ev ->
            suggestionEngine.observeEvent(ev)
            changelog.observeEvent(ev)
            storage.appendEvent(ev)
        },
    )

    private val stateLock = Any()
    private var obdState = ObdSnapshot()
    private var latestFrame: DiagnosticoFrame? = null
    private var latestMetrics: DerivedMetrics = DerivedMetrics()
    private var lastMp48FrameElapsedMs = 0L
    private var prevSpeedSample: Pair<Long, Double>? = null
    private var prevTimingDeg: Double? = null
    private val o2Window = ArrayDeque<Pair<Long, Double>>()
    private var frameCounter = 0
    private var sessionId: String? = null
    private val stampFmt = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US)

    init {
        executor.execute {
            runCatching { storage.migrateAndroidDataOnce() }
            runCatching { baseline }
            runCatching { changelog }
        }
    }

    fun buildConfig(): VehicleConfig = VehicleConfig(
        afrGasoline = settings.afrGasoline,
        priceGasolineBrl = settings.fuelPriceGasolineBrl,
        priceGnvBrl = settings.fuelPriceGnvBrl,
        gnvInjectorFlowM3PerHourAt1Ms = settings.gnvInjectorFlowM3PerHourAt1Ms,
    )

    fun onAllFilesAccessGranted() {
        executor.execute {
            runCatching { storage.migrateAndroidDataOnce() }
        }
    }

    fun onObdEvent(kind: String, j: JSONObject) {
        val elapsed = j.optLong("elapsedMs", SystemClock.elapsedRealtime())
        executor.execute {
            synchronized(stateLock) {
                when (kind) {
                    "obd_state" -> {
                        val st = j.optString("state", "offline")
                        val pidsArr = j.optJSONArray("pids")
                        val pids = if (pidsArr != null) {
                            List(pidsArr.length()) { pidsArr.optString(it) }
                        } else obdState.supportedPids
                        obdState = obdState.copy(
                            connected = st == "online",
                            state = when (st) {
                                "online" -> "conectado"
                                "conectando" -> "conectando"
                                "sem_permissao" -> "sem_permissao"
                                else -> "desconectado"
                            },
                            deviceName = j.optString("device", obdState.deviceName),
                            deviceAddress = j.optString("address", obdState.deviceAddress),
                            protocol = j.optString("protocol", obdState.protocol),
                            error = j.optString("error").takeIf { it.isNotBlank() },
                            supportedPids = pids,
                        )
                    }
                    "obd_dtc" -> {
                        val arr = j.optJSONArray("codes")
                        val codes = if (arr != null) List(arr.length()) { arr.optString(it) } else emptyList()
                        obdState = obdState.copy(dtcCodes = codes)
                    }
                    "obd" -> {
                        if (!j.has("value") || j.isNull("value")) return@synchronized
                        val name = j.optString("name")
                        val value = j.optDouble("value")
                        if (!value.isFinite()) return@synchronized
                        var next = obdState.copy(connected = true, state = "conectado", lastSampleElapsedMs = elapsed)
                        next = when (name) {
                            "rpm" -> next.copy(rpm = value)
                            "mapKpa" -> next.copy(mapKpa = value)
                            "o2B1S1V" -> {
                                val trim = if (j.has("trimValue") && !j.isNull("trimValue")) j.optDouble("trimValue") else next.o2B1S1TrimPct
                                next.copy(o2B1S1V = value, o2B1S1TrimPct = trim)
                            }
                            "o2B1S2V" -> {
                                val trim = if (j.has("trimValue") && !j.isNull("trimValue")) j.optDouble("trimValue") else next.o2B1S2TrimPct
                                next.copy(o2B1S2V = value, o2B1S2TrimPct = trim)
                            }
                            "tpsPct" -> next.copy(tpsPct = value)
                            "relTpsPct" -> next.copy(relTpsPct = value)
                            "tpsBPct" -> next.copy(tpsBPct = value)
                            "pedalDPct" -> next.copy(pedalDPct = value)
                            "pedalEPct" -> next.copy(pedalEPct = value)
                            "speedKmh" -> next.copy(speedKmh = value)
                            "loadPct" -> next.copy(loadPct = value)
                            "ectC" -> next.copy(ectC = value)
                            "stftB1" -> next.copy(stftPct = value)
                            "ltftB1" -> next.copy(ltftPct = value)
                            "timingDeg" -> next.copy(timingDeg = value)
                            "iatC" -> next.copy(iatC = value)
                            "ecuVolt" -> next.copy(voltageV = value)
                            else -> next
                        }
                        obdState = next
                    }
                }
            }
            // Se não houver MP48 recente, o OBD sozinho também alimenta métricas e eventos
            if (kind == "obd" && elapsed - lastMp48FrameElapsedMs > 1_500L) {
                val frame = buildObdOnlyFrame(j.optLong("wall", System.currentTimeMillis()), elapsed)
                processFrame(frame)
            }
        }
    }

    fun onMp48Frame(
        telemetry: Mp48Telemetry,
        gpsSpeedKmh: Double?,
        activeK: Double? = null,
    ) {
        val wallMs = System.currentTimeMillis()
        val elapsedMs = telemetry.capturedAtElapsedMs.takeIf { it > 0L } ?: SystemClock.elapsedRealtime()
        lastMp48FrameElapsedMs = elapsedMs
        executor.execute {
            val obd = currentFreshObd(elapsedMs)
            val frame = DiagnosticoFrame(
                wallMs = wallMs,
                elapsedMs = elapsedMs,
                hasMp48 = true,
                rpm = telemetry.rpm,
                rpmPerCycle = telemetry.rpmPerCycle,
                mapBar = telemetry.mapBar,
                petrolMs = telemetry.petrolMs,
                gasMs = telemetry.gasMsDiagnostic,
                petrolRaw = telemetry.petrolRaw,
                gasRaw = telemetry.gasRaw,
                gasPressureAbsBar = telemetry.gasPressureAbsBar,
                pressureDiffBar = telemetry.pressureDiffBar,
                waterC = telemetry.waterC,
                gasC = telemetry.gasC,
                ecuVoltageV = telemetry.unknownRaw19 / 16.0,
                fuelState = telemetry.fuel.wireName,
                stateRaw = telemetry.state,
                fuelByte = telemetry.fuelByte,
                byte10 = telemetry.byte10,
                levelRaw = telemetry.levelRaw,
                plausible = telemetry.plausible,
                activeK = activeK,
                obdConnected = obd.connected,
                obdRpm = obd.rpm,
                obdMapKpa = obd.mapKpa,
                obdO2B1S1V = obd.o2B1S1V,
                obdO2B1S1TrimPct = obd.o2B1S1TrimPct,
                obdO2B1S2V = obd.o2B1S2V,
                obdTpsPct = obd.tpsPct,
                obdRelTpsPct = obd.relTpsPct,
                obdTpsBPct = obd.tpsBPct,
                obdPedalDPct = obd.pedalDPct,
                obdPedalEPct = obd.pedalEPct,
                obdSpeedKmh = obd.speedKmh,
                obdLoadPct = obd.loadPct,
                obdEctC = obd.ectC,
                obdStftPct = obd.stftPct,
                obdLtftPct = obd.ltftPct,
                obdTimingDeg = obd.timingDeg,
                obdIatC = obd.iatC,
                obdVoltageV = obd.voltageV,
                obdDtcCodes = obd.dtcCodes,
                gpsSpeedKmh = gpsSpeedKmh,
            )
            processFrame(frame)
        }
    }

    /** Recebe snapshot somente-leitura de parâmetros da central e registra mudanças em changelog.jsonl. */
    fun onParametersRead(paramsJson: JSONObject, kMapGrid: Array<IntArray>? = null, kCurveAvg: Double? = null) {
        val wallMs = System.currentTimeMillis()
        val copy = JSONObject(paramsJson.toString())
        executor.execute {
            val p = copy.optJSONObject("params") ?: copy
            val flat = LinkedHashMap<String, String>()

            fun okValues(name: String): List<Int>? {
                val item = p.optJSONObject(name) ?: return null
                if (item.optString("state") != "OK") return null
                val arr = item.optJSONArray("values") ?: return null
                return List(arr.length()) { arr.optInt(it) }
            }

            val anti = okValues("ANTI_STALLO")?.toIntArray()
            if (anti != null && anti.size >= 5) {
                anti.forEachIndexed { idx, v -> flat["ANTI_STALLO[$idx]"] = v.toString() }
            }
            val rif = okValues("RIF_PRESS_DIFF")?.toIntArray()
            val rif0 = rif?.getOrNull(0)
            if (rif0 != null) {
                flat["RIF_PRESS_DIFF[0]"] = String.format(Locale.US, "%.2f", rif0 / 1000.0)
            }
            val tempoRet = okValues("TEMPO_RITORNO_BENZINA")?.getOrNull(0)
            if (tempoRet != null) {
                flat["TEMPO_RITORNO_BENZINA"] = if (tempoRet == 255) "desligada (255)" else tempoRet.toString()
            }
            val tempRid = okValues("TEMP_RID_CAMBIO")?.getOrNull(0)
            if (tempRid != null) {
                flat["TEMP_RID_CAMBIO"] = tempRid.toString()
            }
            val giriK = okValues("GIRI_PER_K")?.toIntArray()
            if (giriK != null) {
                flat["GIRI_PER_K"] = giriK.joinToString(",")
            }
            listOf("FLAG_CONF1", "FLAG_CONF2", "FLAG_CONF3", "GIRI_MIN_CAMBIO", "RITARDO_CAMBIO", "TEMPO_CORRENTE_CUTOFF", "MAX_RPM_FOR_AUTOCAL")
                .forEach { name ->
                    okValues(name)?.let { vals -> flat[name] = vals.joinToString(",") }
                }

            val currentParams = ecuParams
            ecuParams = currentParams.copy(
                antiStallo = anti ?: currentParams.antiStallo,
                rifPressDiff0Mbar = rif0 ?: currentParams.rifPressDiff0Mbar,
                tempoRitornoBenzinaS = tempoRet ?: currentParams.tempoRitornoBenzinaS,
                tempRidCambioC = tempRid ?: currentParams.tempRidCambioC,
                kMapGrid = kMapGrid ?: currentParams.kMapGrid,
                rpmBins = giriK ?: KMapLiveAxes.rpmBins(),
                kCurveAvg = kCurveAvg ?: currentParams.kCurveAvg,
            )

            changelog.onParametersRead(flat, wallMs)
        }
    }

    fun updateKMapReadOnly(grid: Array<IntArray>, rpmBins: IntArray) {
        executor.execute {
            ecuParams = ecuParams.copy(kMapGrid = grid, rpmBins = rpmBins)
        }
    }

    fun exportToAntigravityInbox(): JSONObject = storage.exportToAntigravityInbox()

    fun snapshotJson(): JSONObject {
        val cfg = buildConfig()
        val obd = synchronized(stateLock) { obdState }
        val frame = synchronized(stateLock) { latestFrame }
        val metrics = synchronized(stateLock) { latestMetrics }
        val events = eventEngine.recentEvents(30)
        val suggestions = suggestionEngine.suggestions(ecuParams)
        val effects = changelog.computeEffects()
        val summary = buildSummaryJson(cfg, obd, events, suggestions, effects)

        return JSONObject()
            .put("ok", true)
            .put("readOnly", true)
            .put("sessionId", sessionId ?: JSONObject.NULL)
            .put("storage", storage.storageStatusJson())
            .put("config", cfg.toJson())
            .put("obd", obd.toJson())
            .put("live", JSONObject().apply {
                put("hasMp48", frame?.hasMp48 == true)
                put("fuelState", frame?.fuelState ?: "—")
                put("rpm", frame?.effectiveRpm ?: JSONObject.NULL)
                put("mapBar", frame?.effectiveMapBar ?: JSONObject.NULL)
                put("petrolMs", if (frame?.hasMp48 == true) frame.petrolMs else JSONObject.NULL)
                put("gasMs", frame?.gasMs ?: JSONObject.NULL)
                put("pressureDiffBar", if (frame?.hasMp48 == true) frame.pressureDiffBar else JSONObject.NULL)
                put("gasPressureAbsBar", if (frame?.hasMp48 == true) frame.gasPressureAbsBar else JSONObject.NULL)
                put("waterC", frame?.effectiveWaterC ?: JSONObject.NULL)
                put("gasC", frame?.gasC ?: JSONObject.NULL)
                put("voltageV", frame?.effectiveVoltageV ?: JSONObject.NULL)
            })
            .put("metrics", metrics.toJson())
            .put("trip", tripStats.toJson())
            .put("baseline", baseline.summaryJson())
            .put("events", JSONArray(events.asReversed().map { it.toJson() }))
            .put("suggestions", JSONArray(suggestions.map { it.toJson() }))
            .put("changes", JSONArray(effects.map { it.toJson() }))
            .put("ecuParams", JSONObject().apply {
                put("antiStallo", ecuParams.antiStallo?.let { JSONArray(it.toList()) } ?: JSONObject.NULL)
                put("rifPressDiff0Bar", ecuParams.rifPressDiff0Mbar?.let { it / 1000.0 } ?: JSONObject.NULL)
                put("tempoRitornoBenzinaS", ecuParams.tempoRitornoBenzinaS ?: JSONObject.NULL)
            })
            .put("summary", summary)
    }

    fun close() {
        executor.execute {
            runCatching { eventEngine.flushPending() }
            runCatching { baseline.save(baselineFile) }
            runCatching { changelog.persist() }
            runCatching {
                val cfg = buildConfig()
                val obd = synchronized(stateLock) { obdState }
                val summary = buildSummaryJson(cfg, obd, eventEngine.allEvents(), suggestionEngine.suggestions(ecuParams), changelog.computeEffects())
                storage.writeSummary(summary)
            }
            runCatching { storage.closeActiveSession() }
        }
        executor.shutdown()
    }

    private fun currentFreshObd(nowElapsed: Long): ObdSnapshot = synchronized(stateLock) {
        if (!obdState.connected) return@synchronized obdState
        val age = nowElapsed - obdState.lastSampleElapsedMs
        if (obdState.lastSampleElapsedMs > 0L && age > OBD_SLOW_STALE_MS) {
            return@synchronized obdState.copy(
                rpm = null, mapKpa = null, o2B1S1V = null, o2B1S1TrimPct = null,
                tpsPct = null, pedalDPct = null, pedalEPct = null, speedKmh = null,
                loadPct = null, ectC = null, stftPct = null, ltftPct = null,
                timingDeg = null, iatC = null, voltageV = null,
            )
        }
        if (obdState.lastSampleElapsedMs > 0L && age > OBD_FAST_STALE_MS) {
            return@synchronized obdState.copy(rpm = null, mapKpa = null, o2B1S1V = null, speedKmh = null)
        }
        obdState
    }

    private fun buildObdOnlyFrame(wallMs: Long, elapsedMs: Long): DiagnosticoFrame {
        val obd = currentFreshObd(elapsedMs)
        return DiagnosticoFrame(
            wallMs = wallMs,
            elapsedMs = elapsedMs,
            hasMp48 = false,
            fuelState = "GASOLINA",
            obdConnected = obd.connected,
            obdRpm = obd.rpm,
            obdMapKpa = obd.mapKpa,
            obdO2B1S1V = obd.o2B1S1V,
            obdO2B1S1TrimPct = obd.o2B1S1TrimPct,
            obdO2B1S2V = obd.o2B1S2V,
            obdTpsPct = obd.tpsPct,
            obdRelTpsPct = obd.relTpsPct,
            obdTpsBPct = obd.tpsBPct,
            obdPedalDPct = obd.pedalDPct,
            obdPedalEPct = obd.pedalEPct,
            obdSpeedKmh = obd.speedKmh,
            obdLoadPct = obd.loadPct,
            obdEctC = obd.ectC,
            obdStftPct = obd.stftPct,
            obdLtftPct = obd.ltftPct,
            obdTimingDeg = obd.timingDeg,
            obdIatC = obd.iatC,
            obdVoltageV = obd.voltageV,
            obdDtcCodes = obd.dtcCodes,
        )
    }

    private fun processFrame(frame: DiagnosticoFrame) {
        if (sessionId == null) {
            val id = "sessao_${stampFmt.format(Date(frame.wallMs))}"
            sessionId = id
            storage.ensureSessionStarted(id)
        }

        // Aceleração longitudinal
        val speed = frame.effectiveSpeedKmh
        val accelMs2 = if (speed != null) {
            val prev = prevSpeedSample
            prevSpeedSample = frame.elapsedMs to speed
            if (prev != null && frame.elapsedMs > prev.first && frame.elapsedMs - prev.first <= 3_000L) {
                (speed - prev.second) / 3.6 / ((frame.elapsedMs - prev.first) / 1000.0)
            } else null
        } else null

        // Janela O2 de 3 s
        frame.obdO2B1S1V?.let { o2Window.addLast(frame.elapsedMs to it) }
        while (o2Window.isNotEmpty() && frame.elapsedMs - o2Window.first().first > 3_000L) {
            o2Window.removeFirst()
        }

        val cfg = buildConfig()
        val metrics = DiagnosticoMetrics.compute(
            frame = frame,
            config = cfg,
            accelMs2 = accelMs2,
            o2Window = o2Window.map { it.second },
            prevTimingDeg = prevTimingDeg,
        )
        frame.obdTimingDeg?.let { prevTimingDeg = it }

        synchronized(stateLock) {
            latestFrame = frame
            latestMetrics = metrics
        }

        tripStats.accept(frame, metrics, cfg)
        baseline.observe(frame)
        eventEngine.accept(frame)
        suggestionEngine.observeFrame(frame, ecuParams)
        changelog.observeFrame(frame, metrics)
        storage.appendTelemetryRow(frame, metrics)

        frameCounter++
        if (frameCounter % SUMMARY_FLUSH_EVERY_FRAMES == 0) {
            storage.flushCsv()
            baseline.save(baselineFile)
            changelog.persist()
            val obd = synchronized(stateLock) { obdState }
            storage.writeSummary(
                buildSummaryJson(
                    cfg,
                    obd,
                    eventEngine.allEvents(),
                    suggestionEngine.suggestions(ecuParams),
                    changelog.computeEffects(),
                ),
            )
        }
    }

    private fun buildSummaryJson(
        cfg: VehicleConfig,
        obd: ObdSnapshot,
        events: List<DiagnosticoEvent>,
        suggestions: List<DiagnosticoSuggestion>,
        effects: List<ChangeEffectVerdict>,
    ): JSONObject = JSONObject()
        .put("schema", "omegas-session-summary-v1")
        .put("sessionId", sessionId ?: JSONObject.NULL)
        .put("readOnly", true)
        .put("generatedAtMs", System.currentTimeMillis())
        .put("vehicleConfig", cfg.toJson())
        .put("obd", JSONObject().put("connected", obd.connected).put("protocol", obd.protocol).put("dtcCodes", JSONArray(obd.dtcCodes)))
        .put("trip", tripStats.toJson())
        .put("baseline", baseline.summaryJson())
        .put("eventCount", events.size)
        .put("events", JSONArray(events.map { it.toJson() }))
        .put("suggestions", JSONArray(suggestions.map { it.toJson() }))
        .put("changes", JSONArray(effects.map { it.toJson() }))
}
