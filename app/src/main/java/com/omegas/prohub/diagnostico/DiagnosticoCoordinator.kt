package com.omegas.prohub.diagnostico

import android.content.Context
import android.os.SystemClock
import com.omegas.prohub.calibration.KMapLiveAxes
import com.omegas.prohub.calibration.KMapPhysicalAxes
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
 * Une linha do tempo MP48 + OBD num relógio monotônico único, calcula métricas,
 * executa correlação cruzada configuração × desempenho, aprendizado online (Welford + RLS + Page-Hinkley),
 * OBD virtual e monitor de confiabilidade.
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
    private val baselineModelFile: File by lazy { File(storage.modelosDir(), "gasoline_baseline_v2.json") }
    private val baselineMirrorFile: File by lazy { File(storage.aprendizadoDir(), "gasoline_baseline.json") }
    private val virtualObdFile: File by lazy { File(storage.modelosDir(), "virtual_obd_v1.json") }
    private val regimesModelFile: File by lazy { File(storage.modelosDir(), "regimes_v1.json") }
    private val equivalenceModelFile: File by lazy { File(storage.modelosDir(), "equivalence_generator_v1.json") }

    private val baseline: GasolineBaselineStore by lazy {
        GasolineBaselineStore(baselineModelFile).also { store ->
            if (store.summaryJson().optLong("totalObservations", 0L) == 0L && baselineMirrorFile.isFile) {
                store.load(baselineMirrorFile)
            }
        }
    }
    private val virtualObd: VirtualObdModel by lazy { VirtualObdModel(virtualObdFile) }
    private val crossCorrelation: CrossCorrelationEngine by lazy { CrossCorrelationEngine(regimesModelFile) }
    private val equivalenceGenerator: EquivalenceCorrectionGenerator by lazy { EquivalenceCorrectionGenerator(equivalenceModelFile) }
    private val changelog: ParameterChangelogTracker by lazy { ParameterChangelogTracker(storage.mudancasDir()) }
    private val reliability = DataReliabilityMonitor()
    private val suggestionEngine = DiagnosticoSuggestionEngine()
    private val realtimeIntelligence = GnvRealtimeIntelligenceEngine()
    private val tripStats = TripStatsAccumulator()

    @Volatile private var ecuParams = EcuReadOnlyParams(
        rpmBins = KMapLiveAxes.rpmBins(),
        petrolBins = KMapPhysicalAxes.petrolBins(),
    )

    private val eventEngine = DiagnosticoEventEngine(
        configProvider = { buildConfig() },
        ecuParamsProvider = { ecuParams },
        baselineProvider = { baseline },
        onEventFinalized = { ev ->
            suggestionEngine.observeEvent(ev)
            changelog.observeEvent(ev)
            crossCorrelation.observeEvent(ev)
            storage.appendEvent(ev)
        },
    )

    private val stateLock = Any()
    private var obdState = ObdSnapshot()
    private val obdSignalTimestamps = HashMap<String, Long>()
    private var latestFrame: DiagnosticoFrame? = null
    private var latestMetrics: DerivedMetrics = DerivedMetrics()
    private var latestVirtualObd: VirtualObdEstimate = VirtualObdEstimate()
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
            runCatching { virtualObd }
            runCatching { crossCorrelation }
            runCatching { equivalenceGenerator }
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
                        obdSignalTimestamps[name] = elapsed
                        if (name == "o2B1S1V" && j.has("trimValue") && !j.isNull("trimValue")) {
                            obdSignalTimestamps["o2B1S1TrimPct"] = elapsed
                        }
                        if (name == "o2B1S2V" && j.has("trimValue") && !j.isNull("trimValue")) {
                            obdSignalTimestamps["o2B1S2TrimPct"] = elapsed
                        }
                        val isFast = name in setOf("rpm", "mapKpa", "o2B1S1V", "tpsPct", "pedalDPct", "pedalEPct", "speedKmh")
                        reliability.recordObd(elapsed, isFast, if (name == "rpm") value else null)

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
            reliability.recordMp48(elapsedMs, telemetry.rpm.toDouble())
            if (gpsSpeedKmh != null) reliability.recordGps(elapsedMs)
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
                ecuVoltageV = telemetry.unknownRaw19.takeIf { it > 0 }?.div(16.0),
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

    /** Recebe snapshot somente-leitura de parâmetros da central e registra mudanças + regime vigente. */
    fun onParametersRead(paramsJson: JSONObject, kMapGrid: Array<IntArray>? = null, kCurveAvg: Double? = null) {
        val wallMs = System.currentTimeMillis()
        val copy = JSONObject(paramsJson.toString())
        executor.execute {
            val p = copy.optJSONObject("params") ?: copy
            val flat = LinkedHashMap<String, String>(ecuParams.flatParams)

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
            val giriMin = okValues("GIRI_MIN_CAMBIO")?.getOrNull(0)
            if (giriMin != null) {
                flat["GIRI_MIN_CAMBIO"] = giriMin.toString()
            }
            val extraInj = okValues("TEMPI_EXTRAINIETTATE")?.getOrNull(0)
            if (extraInj != null) {
                flat["TEMPI_EXTRAINIETTATE[0]"] = extraInj.toString()
            }
            val giriK = okValues("GIRI_PER_K")?.toIntArray()
            if (giriK != null) {
                flat["GIRI_PER_K"] = giriK.joinToString(",")
            }
            listOf(
                "FLAG_CONF1", "FLAG_CONF2", "FLAG_CONF3",
                "RITARDO_CAMBIO", "TEMPO_CORRENTE_CUTOFF", "MAX_RPM_FOR_AUTOCAL",
                "GIRI_SUP_BENZINA", "SMAGRIMENTO_RIENTRO_CUTOFF",
            ).forEach { name ->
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
                extraInj0 = extraInj ?: currentParams.extraInj0,
                giriMinCambio = giriMin ?: currentParams.giriMinCambio,
                flatParams = flat,
            )

            changelog.onParametersRead(flat, wallMs)
            crossCorrelation.onParametersSnapshot(flat, wallMs)
            if (kMapGrid != null) {
                realtimeIntelligence.onKMapUpdated(kMapGrid, giriK ?: currentParams.rpmBins ?: KMapLiveAxes.rpmBins(), wallMs)
            }
        }
    }

    fun updateKMapReadOnly(grid: Array<IntArray>, rpmBins: IntArray, hash: String = "") {
        val wallMs = System.currentTimeMillis()
        executor.execute {
            val flat = LinkedHashMap(ecuParams.flatParams)
            if (hash.isNotBlank()) flat["K_MAP_HASH"] = hash.take(12)
            flat["GIRI_PER_K"] = rpmBins.joinToString(",")
            ecuParams = ecuParams.copy(kMapGrid = grid, rpmBins = rpmBins, flatParams = flat)
            crossCorrelation.onParametersSnapshot(flat, wallMs)
            realtimeIntelligence.onKMapUpdated(grid, rpmBins, wallMs)
        }
    }

    fun updateKCurveReadOnly(factors: DoubleArray, petrolAxis: DoubleArray, hash: String = "") {
        val wallMs = System.currentTimeMillis()
        executor.execute {
            val flat = LinkedHashMap(ecuParams.flatParams)
            if (hash.isNotBlank()) flat["K_CURVE_HASH"] = hash.take(12)
            val avg = if (factors.isNotEmpty()) factors.average() else null
            ecuParams = ecuParams.copy(
                kCurveFactors = factors.copyOf(),
                kCurvePetrolAxis = petrolAxis.copyOf(),
                kCurveAvg = avg ?: ecuParams.kCurveAvg,
                flatParams = flat,
            )
            crossCorrelation.onParametersSnapshot(flat, wallMs)
            realtimeIntelligence.onKCurveUpdated(factors, petrolAxis, wallMs)
        }
    }

    fun realtimeIntelligenceJson(): JSONObject = realtimeIntelligence.snapshotJson(ecuParams)

    fun exportToAntigravityInbox(): JSONObject = storage.exportToAntigravityInbox()

    fun exportEquivalencePatch(): JSONObject {
        val report = equivalenceGenerator.generateReportJson(ecuParams, crossCorrelation.activeRegimeId)
        val md = equivalenceGenerator.renderPatchMarkdown(report)
        val stamp = stampFmt.format(Date(System.currentTimeMillis()))
        return storage.exportEquivalencePatch(report, md, stamp)
    }

    fun snapshotJson(): JSONObject {
        val cfg = buildConfig()
        val obd = synchronized(stateLock) { obdState }
        val frame = synchronized(stateLock) { latestFrame }
        val metrics = synchronized(stateLock) { latestMetrics }
        val vObd = synchronized(stateLock) { latestVirtualObd }
        val events = eventEngine.recentEvents(30)
        val eqReport = equivalenceGenerator.generateReportJson(ecuParams, crossCorrelation.activeRegimeId)
        val rtIntel = realtimeIntelligence.snapshotJson(ecuParams)
        val suggestions = suggestionEngine.suggestions(ecuParams, eqReport, rtIntel)
        val effects = changelog.computeEffects()
        val drivers = crossCorrelation.rankDrivers()
        val rel = reliability.qualitySummaryJson(frame?.elapsedMs)
        val summary = buildSummaryJson(cfg, obd, events, suggestions, effects, rel, eqReport, rtIntel)

        return JSONObject()
            .put("ok", true)
            .put("readOnly", true)
            .put("sessionId", sessionId ?: JSONObject.NULL)
            .put("activeRegimeId", crossCorrelation.activeRegimeId)
            .put("storage", storage.storageStatusJson())
            .put("config", cfg.toJson())
            .put("obd", obd.toJson())
            .put("virtualObd", vObd.toJson())
            .put("reliability", rel)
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
            .put("drivers", drivers)
            .put("regimes", crossCorrelation.regimesJson())
            .put("equivalenceCorrection", eqReport)
            .put("realtimeIntelligence", rtIntel)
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
            runCatching { persistAllModels() }
            runCatching {
                val cfg = buildConfig()
                val obd = synchronized(stateLock) { obdState }
                val rel = reliability.qualitySummaryJson(latestFrame?.elapsedMs)
                val eqReport = equivalenceGenerator.generateReportJson(ecuParams, crossCorrelation.activeRegimeId)
                val rtIntel = realtimeIntelligence.snapshotJson(ecuParams)
                val summary = buildSummaryJson(cfg, obd, eventEngine.allEvents(), suggestionEngine.suggestions(ecuParams, eqReport, rtIntel), changelog.computeEffects(), rel, eqReport, rtIntel)
                storage.writeSummary(summary)
                storage.writeRegimes(crossCorrelation.regimesJson())
                storage.writeDrivers(crossCorrelation.driversJson())
            }
            runCatching { storage.closeActiveSession() }
        }
        executor.shutdown()
    }

    private fun persistAllModels() {
        baseline.save(baselineModelFile)
        baseline.save(baselineMirrorFile)
        virtualObd.save(virtualObdFile)
        crossCorrelation.save(regimesModelFile)
        equivalenceGenerator.save(equivalenceModelFile)
        changelog.persist()
    }

    private fun currentFreshObd(nowElapsed: Long): ObdSnapshot = synchronized(stateLock) {
        if (!obdState.connected) return@synchronized obdState
        fun <T> fresh(signalName: String, maxAgeMs: Long, value: T?): T? {
            if (value == null) return null
            val ts = obdSignalTimestamps[signalName] ?: obdState.lastSampleElapsedMs
            return if (ts > 0L && nowElapsed - ts in 0L..maxAgeMs) value else null
        }
        obdState.copy(
            rpm = fresh("rpm", OBD_FAST_STALE_MS, obdState.rpm),
            mapKpa = fresh("mapKpa", OBD_FAST_STALE_MS, obdState.mapKpa),
            o2B1S1V = fresh("o2B1S1V", OBD_FAST_STALE_MS, obdState.o2B1S1V),
            o2B1S1TrimPct = fresh("o2B1S1TrimPct", OBD_FAST_STALE_MS, obdState.o2B1S1TrimPct),
            o2B1S2V = fresh("o2B1S2V", OBD_SLOW_STALE_MS, obdState.o2B1S2V),
            o2B1S2TrimPct = fresh("o2B1S2TrimPct", OBD_SLOW_STALE_MS, obdState.o2B1S2TrimPct),
            tpsPct = fresh("tpsPct", OBD_FAST_STALE_MS, obdState.tpsPct),
            relTpsPct = fresh("relTpsPct", OBD_SLOW_STALE_MS, obdState.relTpsPct),
            tpsBPct = fresh("tpsBPct", OBD_SLOW_STALE_MS, obdState.tpsBPct),
            pedalDPct = fresh("pedalDPct", OBD_FAST_STALE_MS, obdState.pedalDPct),
            pedalEPct = fresh("pedalEPct", OBD_FAST_STALE_MS, obdState.pedalEPct),
            speedKmh = fresh("speedKmh", OBD_FAST_STALE_MS, obdState.speedKmh),
            loadPct = fresh("loadPct", OBD_SLOW_STALE_MS, obdState.loadPct),
            ectC = fresh("ectC", OBD_SLOW_STALE_MS, obdState.ectC),
            stftPct = fresh("stftB1", OBD_SLOW_STALE_MS, obdState.stftPct),
            ltftPct = fresh("ltftB1", OBD_SLOW_STALE_MS, obdState.ltftPct),
            timingDeg = fresh("timingDeg", OBD_SLOW_STALE_MS, obdState.timingDeg),
            iatC = fresh("iatC", OBD_SLOW_STALE_MS, obdState.iatC),
            voltageV = fresh("ecuVolt", OBD_SLOW_STALE_MS, obdState.voltageV),
        )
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

        val speed = frame.effectiveSpeedKmh
        val accelMs2 = if (speed != null) {
            val prev = prevSpeedSample
            prevSpeedSample = frame.elapsedMs to speed
            if (prev != null && frame.elapsedMs > prev.first && frame.elapsedMs - prev.first <= 3_000L) {
                (speed - prev.second) / 3.6 / ((frame.elapsedMs - prev.first) / 1000.0)
            } else null
        } else null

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

        val regimeId = crossCorrelation.activeRegimeId
        val torqueRealNm = metrics.torqueDynNm ?: metrics.torqueLoadNm

        // Aprendizado online do OBD virtual quando ambas as fontes existem; previsão *_est quando OBD falta
        if (frame.hasMp48 && frame.obdConnected) {
            virtualObd.observePaired(frame, torqueRealNm, regimeId)
        }
        val vObdEst = if (frame.hasMp48) virtualObd.predictWhenMissing(frame, regimeId) else VirtualObdEstimate()

        val rpmVal = frame.effectiveRpm
        val kMapInterp = if (frame.hasMp48 && rpmVal != null && frame.petrolMs > 0.2) {
            ecuParams.interpolateKMap(rpmVal, frame.petrolMs)
        } else null
        val kCurveInterp = if (frame.hasMp48 && frame.petrolMs > 0.2) {
            ecuParams.interpolateKCurve(frame.petrolMs)
        } else null
        val kApplied = KInterpolation.effectiveAppliedK(kMapInterp, kCurveInterp) ?: frame.activeK
        val cutoffActive = frame.fuelState == "CUTOFF" ||
            (frame.hasMp48 && rpmVal != null && rpmVal >= 1200.0 && frame.petrolMs < 0.70 && frame.gasRaw == 0)

        // Referência de gasolina aprendida online + avaliação de desvio em cada linha de GNV
        baseline.observe(frame, torqueRealNm)
        equivalenceGenerator.observeFrame(frame, vObdEst, regimeId)
        realtimeIntelligence.observeFrame(frame, ecuParams)
        val gasRef = baseline.evaluateGnvLine(frame, kApplied, torqueRealNm)

        synchronized(stateLock) {
            latestFrame = frame
            latestMetrics = metrics
            latestVirtualObd = vObdEst
        }

        tripStats.accept(frame, metrics, cfg)
        eventEngine.accept(frame)
        suggestionEngine.observeFrame(frame, ecuParams)
        changelog.observeFrame(frame, metrics)
        crossCorrelation.observeFrame(frame, metrics, ecuParams, gasRef, vObdEst.torqueEstNm)

        val ages = reliability.agesAt(frame.elapsedMs)
        storage.appendTelemetryRow(
            frame = frame,
            m = metrics,
            regimeId = regimeId,
            ages = ages,
            ecuParams = ecuParams,
            kMapInterp = kMapInterp,
            kCurveInterp = kCurveInterp,
            kApplied = kApplied,
            cutoffActive = cutoffActive,
            gasRef = gasRef,
            vObd = vObdEst,
        )

        frameCounter++
        if (frameCounter % SUMMARY_FLUSH_EVERY_FRAMES == 0) {
            storage.flushCsv()
            persistAllModels()
            val obd = synchronized(stateLock) { obdState }
            val rel = reliability.qualitySummaryJson(frame.elapsedMs)
            val eqReport = equivalenceGenerator.generateReportJson(ecuParams, crossCorrelation.activeRegimeId)
            val rtIntel = realtimeIntelligence.snapshotJson(ecuParams)
            storage.writeSummary(
                buildSummaryJson(
                    cfg,
                    obd,
                    eventEngine.allEvents(),
                    suggestionEngine.suggestions(ecuParams, eqReport, rtIntel),
                    changelog.computeEffects(),
                    rel,
                    eqReport,
                    rtIntel,
                ),
            )
            storage.writeRegimes(crossCorrelation.regimesJson())
            storage.writeDrivers(crossCorrelation.driversJson())
        }
    }

    private fun buildSummaryJson(
        cfg: VehicleConfig,
        obd: ObdSnapshot,
        events: List<DiagnosticoEvent>,
        suggestions: List<DiagnosticoSuggestion>,
        effects: List<ChangeEffectVerdict>,
        rel: JSONObject,
        eqReport: JSONObject = equivalenceGenerator.generateReportJson(ecuParams, crossCorrelation.activeRegimeId),
        rtIntel: JSONObject = realtimeIntelligence.snapshotJson(ecuParams),
    ): JSONObject = JSONObject()
        .put("schema", "omegas-session-summary-v2")
        .put("sessionId", sessionId ?: JSONObject.NULL)
        .put("activeRegimeId", crossCorrelation.activeRegimeId)
        .put("readOnly", true)
        .put("generatedAtMs", System.currentTimeMillis())
        .put("vehicleConfig", cfg.toJson())
        .put("obd", JSONObject().put("connected", obd.connected).put("protocol", obd.protocol).put("dtcCodes", JSONArray(obd.dtcCodes)))
        .put("virtualObdHoldout", virtualObd.holdoutSummaryJson())
        .put("reliability", rel)
        .put("trip", tripStats.toJson())
        .put("baseline", baseline.summaryJson())
        .put("eventCount", events.size)
        .put("events", JSONArray(events.map { it.toJson() }))
        .put("suggestions", JSONArray(suggestions.map { it.toJson() }))
        .put("changes", JSONArray(effects.map { it.toJson() }))
        .put("drivers", crossCorrelation.rankDrivers())
        .put("equivalenceCorrection", eqReport)
        .put("realtimeIntelligence", rtIntel)
}
