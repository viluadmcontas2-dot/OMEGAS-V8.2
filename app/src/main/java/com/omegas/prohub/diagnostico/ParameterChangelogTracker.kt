package com.omegas.prohub.diagnostico

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.math.floor

/**
 * Rastreio automático (SOMENTE LEITURA) de mudanças de parâmetros da central Landi:
 *
 * - Toda vez que o app LÊ a configuração da central, compara com o último snapshot salvo.
 * - Cada mudança (parâmetro, valor antigo, valor novo, hora) é anexada em `mudancas/changelog.jsonl`.
 * - Para cada época (entre mudanças), acumula estatísticas por célula `rpm × MAP` comparável:
 *   taxa por hora de volta à gasolina, anti-apagão, quase-apagou, apagou; % O2 pobre/rica;
 *   trims (STFT/LTFT); razão gás/gasolina; torque na retomada; consumo.
 * - Produz veredito específico por mudança com números reais ou "dados insuficientes (n=..., precisa >=...)".
 */
class ParameterChangelogTracker(
    private val mudancasDir: File,
    private val minSamplesPerSide: Long = 30L,
) {
    class CellStats(
        var samples: Long = 0L,
        var durationSec: Double = 0.0,
        var o2Poor: Long = 0L,
        var o2Rich: Long = 0L,
        var o2Total: Long = 0L,
        val stft: WelfordStat = WelfordStat(),
        val ltft: WelfordStat = WelfordStat(),
        val gasPetrolRatio: WelfordStat = WelfordStat(),
        val pickupTorqueKgfm: WelfordStat = WelfordStat(),
        val consumption: WelfordStat = WelfordStat(),
        var voltaGasolinaCount: Long = 0L,
        var antiApagaoCount: Long = 0L,
        var quaseApagouCount: Long = 0L,
        var apagouCount: Long = 0L,
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("samples", samples)
            .put("durationSec", durationSec)
            .put("o2Poor", o2Poor)
            .put("o2Rich", o2Rich)
            .put("o2Total", o2Total)
            .put("stft", stft.toJson())
            .put("ltft", ltft.toJson())
            .put("gasPetrolRatio", gasPetrolRatio.toJson())
            .put("pickupTorqueKgfm", pickupTorqueKgfm.toJson())
            .put("consumption", consumption.toJson())
            .put("voltaGasolinaCount", voltaGasolinaCount)
            .put("antiApagaoCount", antiApagaoCount)
            .put("quaseApagouCount", quaseApagouCount)
            .put("apagouCount", apagouCount)

        companion object {
            fun fromJson(o: JSONObject?): CellStats {
                if (o == null) return CellStats()
                return CellStats(
                    samples = o.optLong("samples", 0L),
                    durationSec = o.optDouble("durationSec", 0.0),
                    o2Poor = o.optLong("o2Poor", 0L),
                    o2Rich = o.optLong("o2Rich", 0L),
                    o2Total = o.optLong("o2Total", 0L),
                    stft = WelfordStat.fromJson(o.optJSONObject("stft")),
                    ltft = WelfordStat.fromJson(o.optJSONObject("ltft")),
                    gasPetrolRatio = WelfordStat.fromJson(o.optJSONObject("gasPetrolRatio")),
                    pickupTorqueKgfm = WelfordStat.fromJson(o.optJSONObject("pickupTorqueKgfm")),
                    consumption = WelfordStat.fromJson(o.optJSONObject("consumption")),
                    voltaGasolinaCount = o.optLong("voltaGasolinaCount", 0L),
                    antiApagaoCount = o.optLong("antiApagaoCount", 0L),
                    quaseApagouCount = o.optLong("quaseApagouCount", 0L),
                    apagouCount = o.optLong("apagouCount", 0L),
                )
            }
        }
    }

    private val lock = Any()
    private val snapshotFile = File(mudancasDir, "last_snapshot.json")
    private val changelogFile = File(mudancasDir, "changelog.jsonl")
    private val epochStatsFile = File(mudancasDir, "epoch_stats.json")

    private val lastSnapshot = LinkedHashMap<String, String>()
    private val changes = ArrayList<ParameterChangeEntry>()
    private val epochs = LinkedHashMap<String, MutableMap<String, CellStats>>()
    private var activeEpochId: String = "ep_0"
    private var epochSeq = 0
    private var lastFrameElapsedMs: Long? = null

    init {
        mudancasDir.mkdirs()
        load()
    }

    fun cellKey(rpm: Double, mapBar: Double): String {
        val rBin = ((rpm / 250.0).toInt().coerceAtLeast(0)) * 250
        val mBin = (floor(mapBar / 0.05).toInt().coerceAtLeast(0)) * 5
        return "$rBin|$mBin"
    }

    fun onParametersRead(newSnapshot: Map<String, String>, wallMs: Long): List<ParameterChangeEntry> {
        if (newSnapshot.isEmpty()) return emptyList()
        val detected = ArrayList<ParameterChangeEntry>()
        synchronized(lock) {
            if (lastSnapshot.isEmpty()) {
                lastSnapshot.putAll(newSnapshot)
                saveSnapshotLocked()
                if (!epochs.containsKey(activeEpochId)) {
                    epochs[activeEpochId] = LinkedHashMap()
                    saveEpochsLocked()
                }
                return emptyList()
            }

            val diffs = ArrayList<Triple<String, String, String>>()
            for ((k, newVal) in newSnapshot) {
                val oldVal = lastSnapshot[k]
                if (oldVal != null && oldVal != newVal) {
                    diffs.add(Triple(k, oldVal, newVal))
                }
            }

            if (diffs.isNotEmpty()) {
                val beforeEpoch = activeEpochId
                epochSeq++
                val afterEpoch = "ep_$epochSeq"
                epochs.putIfAbsent(afterEpoch, LinkedHashMap())
                activeEpochId = afterEpoch

                diffs.forEachIndexed { idx, (param, oldVal, newVal) ->
                    val entry = ParameterChangeEntry(
                        id = "chg_${wallMs}_${epochSeq}_$idx",
                        wallMs = wallMs,
                        parameter = param,
                        oldValue = oldVal,
                        newValue = newVal,
                        epochBeforeId = beforeEpoch,
                        epochAfterId = afterEpoch,
                        unit = unitOf(param),
                    )
                    changes.add(entry)
                    detected.add(entry)
                    appendChangelogLocked(entry)
                }
            }

            lastSnapshot.putAll(newSnapshot)
            saveSnapshotLocked()
            saveEpochsLocked()
        }
        return detected
    }

    fun observeFrame(frame: DiagnosticoFrame, metrics: DerivedMetrics) {
        val rpm = frame.effectiveRpm ?: return
        val mapBar = frame.effectiveMapBar ?: return
        if (rpm < 500.0 || mapBar <= 0.10) return

        val key = cellKey(rpm, mapBar)
        synchronized(lock) {
            val prev = lastFrameElapsedMs
            lastFrameElapsedMs = frame.elapsedMs
            val dtSec = if (prev != null && frame.elapsedMs > prev) {
                ((frame.elapsedMs - prev) / 1000.0).coerceAtMost(2.5)
            } else 0.0

            val epochMap = epochs.getOrPut(activeEpochId) { LinkedHashMap() }
            val cell = epochMap.getOrPut(key) { CellStats() }
            cell.samples++
            if (dtSec > 0.0) cell.durationSec += dtSec

            frame.obdO2B1S1V?.let { o2 ->
                cell.o2Total++
                if (o2 < 0.20) cell.o2Poor++
                else if (o2 > 0.80) cell.o2Rich++
            }
            frame.obdStftPct?.let { cell.stft.add(it) }
            frame.obdLtftPct?.let { cell.ltft.add(it) }

            if (frame.hasMp48 && frame.fuelState == "GNV" && frame.gasMs != null && frame.gasMs > 0.0 && frame.petrolMs > 0.2) {
                cell.gasPetrolRatio.add(frame.gasMs / frame.petrolMs)
            }
            if (rpm < 1500.0 && mapBar >= 0.45) {
                (metrics.torqueDynKgfm ?: metrics.torqueLoadKgfm)?.let { cell.pickupTorqueKgfm.add(it) }
            }
            val cons = metrics.gnvM3Per100km ?: metrics.gasolineLPer100km
            if (cons != null && cons.isFinite() && cons in 0.1..50.0) {
                cell.consumption.add(cons)
            }
        }
    }

    fun observeEvent(event: DiagnosticoEvent) {
        if (event.rpmStart <= 0.0 && event.rpmMin <= 0.0) return
        val rpmRef = if (event.rpmStart > 0.0) event.rpmStart else event.rpmMin
        val key = cellKey(rpmRef, event.mapBar.coerceAtLeast(0.15))
        synchronized(lock) {
            val epochMap = epochs.getOrPut(activeEpochId) { LinkedHashMap() }
            val cell = epochMap.getOrPut(key) { CellStats() }
            when (event.type) {
                DiagnosticoEventType.VOLTA_AUTOMATICA_GASOLINA -> cell.voltaGasolinaCount++
                DiagnosticoEventType.ACAO_ANTI_APAGAO -> cell.antiApagaoCount++
                DiagnosticoEventType.QUASE_APAGOU -> cell.quaseApagouCount++
                DiagnosticoEventType.APAGOU -> cell.apagouCount++
                else -> {}
            }
            saveEpochsLocked()
        }
    }

    fun persist() = synchronized(lock) {
        saveSnapshotLocked()
        saveEpochsLocked()
    }

    fun computeEffects(): List<ChangeEffectVerdict> = synchronized(lock) {
        changes.asReversed().map { ch -> evaluateChangeLocked(ch) }
    }

    fun changeCount(): Int = synchronized(lock) { changes.size }

    private fun evaluateChangeLocked(ch: ParameterChangeEntry): ChangeEffectVerdict {
        val beforeMap = epochs[ch.epochBeforeId].orEmpty()
        val afterMap = epochs[ch.epochAfterId].orEmpty()
        val commonKeys = beforeMap.keys.intersect(afterMap.keys)

        var nBefore = 0L; var nAfter = 0L
        var secBefore = 0.0; var secAfter = 0.0
        var voltaBefore = 0L; var voltaAfter = 0L
        var antiBefore = 0L; var antiAfter = 0L
        var nearBefore = 0L; var nearAfter = 0L
        var stallBefore = 0L; var stallAfter = 0L
        var o2PoorB = 0L; var o2RichB = 0L; var o2TotB = 0L
        var o2PoorA = 0L; var o2RichA = 0L; var o2TotA = 0L

        val stftB = WeightedMean(); val stftA = WeightedMean()
        val ltftB = WeightedMean(); val ltftA = WeightedMean()
        val ratioB = WeightedMean(); val ratioA = WeightedMean()
        val torqueB = WeightedMean(); val torqueA = WeightedMean()
        val consB = WeightedMean(); val consA = WeightedMean()

        for (k in commonKeys) {
            val b = beforeMap[k]!!
            val a = afterMap[k]!!
            nBefore += b.samples; nAfter += a.samples
            secBefore += b.durationSec; secAfter += a.durationSec
            voltaBefore += b.voltaGasolinaCount; voltaAfter += a.voltaGasolinaCount
            antiBefore += b.antiApagaoCount; antiAfter += a.antiApagaoCount
            nearBefore += b.quaseApagouCount; nearAfter += a.quaseApagouCount
            stallBefore += b.apagouCount; stallAfter += a.apagouCount
            o2PoorB += b.o2Poor; o2RichB += b.o2Rich; o2TotB += b.o2Total
            o2PoorA += a.o2Poor; o2RichA += a.o2Rich; o2TotA += a.o2Total
            stftB.add(b.stft); stftA.add(a.stft)
            ltftB.add(b.ltft); ltftA.add(a.ltft)
            ratioB.add(b.gasPetrolRatio); ratioA.add(a.gasPetrolRatio)
            torqueB.add(b.pickupTorqueKgfm); torqueA.add(a.pickupTorqueKgfm)
            consB.add(b.consumption); consA.add(a.consumption)
        }

        val hoursBefore = secBefore / 3600.0
        val hoursAfter = secAfter / 3600.0
        val sufficient = commonKeys.isNotEmpty() && nBefore >= minSamplesPerSide && nAfter >= minSamplesPerSide

        fun ratePerHour(count: Long, hours: Double): Double? = if (hours > 1e-4) count / hours else null
        val vRateB = ratePerHour(voltaBefore, hoursBefore)
        val vRateA = ratePerHour(voltaAfter, hoursAfter)
        val aRateB = ratePerHour(antiBefore, hoursBefore)
        val aRateA = ratePerHour(antiAfter, hoursAfter)
        val qRateB = ratePerHour(nearBefore, hoursBefore)
        val qRateA = ratePerHour(nearAfter, hoursAfter)
        val sRateB = ratePerHour(stallBefore, hoursBefore)
        val sRateA = ratePerHour(stallAfter, hoursAfter)

        val o2PoorDelta = if (o2TotB > 0 && o2TotA > 0) (o2PoorA * 100.0 / o2TotA) - (o2PoorB * 100.0 / o2TotB) else null
        val o2RichDelta = if (o2TotB > 0 && o2TotA > 0) (o2RichA * 100.0 / o2TotA) - (o2RichB * 100.0 / o2TotB) else null
        val stftDelta = diffOpt(stftB.mean(), stftA.mean())
        val ltftDelta = diffOpt(ltftB.mean(), ltftA.mean())
        val ratioDelta = diffOpt(ratioB.mean(), ratioA.mean())
        val torqueDelta = diffOpt(torqueB.mean(), torqueA.mean())
        val consDelta = diffOpt(consB.mean(), consA.mean())

        val header = "${ch.parameter} ${ch.oldValue}→${ch.newValue}" + if (ch.unit.isNotBlank()) " ${ch.unit}" else ""
        val verdict = if (!sufficient) {
            "$header: dados insuficientes (n=$nBefore antes / $nAfter depois em ${commonKeys.size} células rpm×MAP, precisa ≥$minSamplesPerSide de cada lado)"
        } else {
            val parts = ArrayList<String>()
            if (vRateB != null && vRateA != null && (voltaBefore > 0 || voltaAfter > 0 || ch.parameter.contains("PRESS") || ch.parameter.contains("RITORNO"))) {
                parts.add(String.format(Locale.US, "volta à gasolina %.1f/h→%.1f/h", vRateB, vRateA))
            }
            if (aRateB != null && aRateA != null && (antiBefore > 0 || antiAfter > 0 || ch.parameter.contains("ANTI_STALLO"))) {
                parts.add(String.format(Locale.US, "anti-apagão %.1f/h→%.1f/h", aRateB, aRateA))
            }
            if (qRateB != null && qRateA != null && (nearBefore > 0 || nearAfter > 0)) {
                parts.add(String.format(Locale.US, "quase-apagou %.1f/h→%.1f/h", qRateB, qRateA))
            }
            if (sRateB != null && sRateA != null && (stallBefore > 0 || stallAfter > 0)) {
                parts.add(String.format(Locale.US, "apagou %.1f/h→%.1f/h", sRateB, sRateA))
            }
            if (o2PoorDelta != null) {
                parts.add(String.format(Locale.US, "O2 pobre %+.0f%%", o2PoorDelta))
            }
            if (o2RichDelta != null && kotlin.math.abs(o2RichDelta) >= 1.0) {
                parts.add(String.format(Locale.US, "O2 rica %+.0f%%", o2RichDelta))
            }
            if (stftDelta != null && kotlin.math.abs(stftDelta) >= 0.5) {
                parts.add(String.format(Locale.US, "STFT %+.1f%%", stftDelta))
            }
            if (ratioDelta != null) {
                parts.add(String.format(Locale.US, "razão gás/gasolina %+.2f", ratioDelta))
            }
            if (torqueDelta != null) {
                parts.add(String.format(Locale.US, "torque retomada %+.2f kgfm", torqueDelta))
            }
            if (consDelta != null) {
                parts.add(String.format(Locale.US, "consumo %+.2f/100km", consDelta))
            }
            if (parts.isEmpty()) {
                parts.add("sem variação relevante nos indicadores")
            }
            parts.add("n=${minOf(nBefore, nAfter)} (${commonKeys.size} células rpm×MAP)")
            "$header: ${parts.joinToString(", ")}"
        }

        return ChangeEffectVerdict(
            change = ch,
            comparableCells = commonKeys.size,
            samplesBefore = nBefore,
            samplesAfter = nAfter,
            hoursBefore = hoursBefore,
            hoursAfter = hoursAfter,
            sufficientData = sufficient,
            voltaGasolinaRateBefore = vRateB,
            voltaGasolinaRateAfter = vRateA,
            antiApagaoRateBefore = aRateB,
            antiApagaoRateAfter = aRateA,
            quaseApagouRateBefore = qRateB,
            quaseApagouRateAfter = qRateA,
            apagouRateBefore = sRateB,
            apagouRateAfter = sRateA,
            o2PoorPctDelta = o2PoorDelta,
            o2RichPctDelta = o2RichDelta,
            stftDeltaPct = stftDelta,
            ltftDeltaPct = ltftDelta,
            gasPetrolRatioDelta = ratioDelta,
            pickupTorqueDeltaKgfm = torqueDelta,
            consumptionDelta = consDelta,
            verdict = verdict,
        )
    }

    private class WeightedMean {
        var n: Long = 0L
        var sum: Double = 0.0
        fun add(w: WelfordStat) {
            if (w.n > 0) {
                n += w.n
                sum += w.mean * w.n
            }
        }
        fun mean(): Double? = if (n > 0) sum / n else null
    }

    private fun diffOpt(a: Double?, b: Double?): Double? = if (a != null && b != null) b - a else null

    private fun unitOf(param: String): String = when {
        param.startsWith("RIF_PRESS_DIFF") -> "bar"
        param == "TEMPO_RITORNO_BENZINA" -> "s"
        param.startsWith("ANTI_STALLO[0]") -> "rpm"
        param.startsWith("ANTI_STALLO[2]") -> "ms"
        param.startsWith("ANTI_STALLO[") -> "rpm/ciclo"
        else -> ""
    }

    private fun appendChangelogLocked(entry: ParameterChangeEntry) {
        runCatching {
            mudancasDir.mkdirs()
            changelogFile.appendText(entry.toJson().toString() + "\n", Charsets.UTF_8)
        }
    }

    private fun saveSnapshotLocked() {
        runCatching {
            val obj = JSONObject()
            for ((k, v) in lastSnapshot) obj.put(k, v)
            atomicWrite(snapshotFile, obj.toString())
        }
    }

    private fun saveEpochsLocked() {
        runCatching {
            val epochsObj = JSONObject()
            for ((epId, map) in epochs) {
                val cellObj = JSONObject()
                for ((k, stats) in map) cellObj.put(k, stats.toJson())
                epochsObj.put(epId, cellObj)
            }
            val root = JSONObject()
                .put("activeEpochId", activeEpochId)
                .put("epochSeq", epochSeq)
                .put("epochs", epochsObj)
            atomicWrite(epochStatsFile, root.toString())
        }
    }

    private fun atomicWrite(target: File, text: String) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, ".${target.name}.tmp")
        tmp.writeText(text, Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

    private fun load() {
        runCatching {
            if (snapshotFile.isFile) {
                val o = JSONObject(snapshotFile.readText(Charsets.UTF_8))
                for (k in o.keys()) lastSnapshot[k] = o.optString(k)
            }
        }
        runCatching {
            if (changelogFile.isFile) {
                changelogFile.forEachLine(Charsets.UTF_8) { line ->
                    val t = line.trim()
                    if (t.isNotEmpty()) {
                        runCatching { changes.add(ParameterChangeEntry.fromJson(JSONObject(t))) }
                    }
                }
            }
        }
        runCatching {
            if (epochStatsFile.isFile) {
                val root = JSONObject(epochStatsFile.readText(Charsets.UTF_8))
                activeEpochId = root.optString("activeEpochId", "ep_0")
                epochSeq = root.optInt("epochSeq", 0)
                val epObj = root.optJSONObject("epochs") ?: return@runCatching
                for (epId in epObj.keys()) {
                    val cellMap = LinkedHashMap<String, CellStats>()
                    val cObj = epObj.optJSONObject(epId) ?: continue
                    for (ck in cObj.keys()) {
                        cellMap[ck] = CellStats.fromJson(cObj.optJSONObject(ck))
                    }
                    epochs[epId] = cellMap
                }
            }
        }
        if (!epochs.containsKey(activeEpochId)) {
            epochs[activeEpochId] = LinkedHashMap()
        }
    }
}
