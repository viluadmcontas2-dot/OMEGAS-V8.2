package com.omegas.prohub.diagnostico

import com.omegas.prohub.calibration.KMapPhysicalAxes
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sqrt

/**
 * Gerador de Correção de Equivalência (Mapa K e Curva K — SOMENTE LEITURA / SUGESTÃO).
 *
 * - Aprende na GASOLINA o `petrol_ref_ms` por célula `rpm × MAP` via Welford online (só com MP48).
 * - No GNV, compara `petrol_ms_gnv` contra `petrol_ref_ms` da mesma célula `rpm × MAP`:
 *   fator de correção de K = `petrol_ms_gnv / petrol_ref_ms` (ex.: se K está 8% baixo/pobre, a ECU
 *   original alonga o `petrol_ms_gnv` em +8%, logo K precisa subir +5% neste passo e +3% no próximo).
 * - Confirma estequiometria com O2/STFT reais quando OBD presente, ou O2 virtual como fallback marcado.
 * - Gera:
 *   (a) Tabela Mapa K (colunas = `GIRI_PER_K`, linhas = `petrol_ms` via relação aprendida `MAP → petrol_ms`);
 *   (b) Tabela Curva K Global (30 pontos indexados por `petrol_inj_ms`);
 *   (c) Correção restante (meta 0%) e tendência ao longo dos regimes;
 *   (d) Patch Markdown + JSON idêntico.
 */
class EquivalenceCorrectionGenerator(
    private val file: File? = null,
    private val minSamples: Long = 20L,
) {
    companion object {
        const val SCHEMA = "omegas-equivalence-generator-v1"
        const val MAX_STEP_PCT = 5.0
        const val RPM_BIN = 250
        const val MAP_BIN_BAR = 0.05
        val DEFAULT_CURVE_AXIS_MS: DoubleArray = DoubleArray(30) { 1.5 + it * 0.5 }
    }

    class GasCell(
        val petrolMs: WelfordStat = WelfordStat(),
        val mapBar: WelfordStat = WelfordStat(),
    ) {
        fun merge(other: GasCell): GasCell = GasCell(
            petrolMs = petrolMs.merge(other.petrolMs),
            mapBar = mapBar.merge(other.mapBar),
        )

        fun toJson(): JSONObject = JSONObject()
            .put("petrolMs", petrolMs.toJson())
            .put("mapBar", mapBar.toJson())

        companion object {
            fun fromJson(o: JSONObject?): GasCell {
                if (o == null) return GasCell()
                return GasCell(
                    petrolMs = WelfordStat.fromJson(o.optJSONObject("petrolMs")),
                    mapBar = WelfordStat.fromJson(o.optJSONObject("mapBar")),
                )
            }
        }
    }

    class GnvCell(
        val petrolMs: WelfordStat = WelfordStat(),
        val gasMs: WelfordStat = WelfordStat(),
        val realO2V: WelfordStat = WelfordStat(),
        val realStft: WelfordStat = WelfordStat(),
        var o2Poor: Long = 0L,
        var o2Rich: Long = 0L,
        var o2Total: Long = 0L,
        val virtualO2V: WelfordStat = WelfordStat(),
        val virtualO2Conf: WelfordStat = WelfordStat(),
    ) {
        fun merge(other: GnvCell): GnvCell = GnvCell(
            petrolMs = petrolMs.merge(other.petrolMs),
            gasMs = gasMs.merge(other.gasMs),
            realO2V = realO2V.merge(other.realO2V),
            realStft = realStft.merge(other.realStft),
            o2Poor = o2Poor + other.o2Poor,
            o2Rich = o2Rich + other.o2Rich,
            o2Total = o2Total + other.o2Total,
            virtualO2V = virtualO2V.merge(other.virtualO2V),
            virtualO2Conf = virtualO2Conf.merge(other.virtualO2Conf),
        )

        fun toJson(): JSONObject = JSONObject()
            .put("petrolMs", petrolMs.toJson())
            .put("gasMs", gasMs.toJson())
            .put("realO2V", realO2V.toJson())
            .put("realStft", realStft.toJson())
            .put("o2Poor", o2Poor)
            .put("o2Rich", o2Rich)
            .put("o2Total", o2Total)
            .put("virtualO2V", virtualO2V.toJson())
            .put("virtualO2Conf", virtualO2Conf.toJson())

        companion object {
            fun fromJson(o: JSONObject?): GnvCell {
                if (o == null) return GnvCell()
                return GnvCell(
                    petrolMs = WelfordStat.fromJson(o.optJSONObject("petrolMs")),
                    gasMs = WelfordStat.fromJson(o.optJSONObject("gasMs")),
                    realO2V = WelfordStat.fromJson(o.optJSONObject("realO2V")),
                    realStft = WelfordStat.fromJson(o.optJSONObject("realStft")),
                    o2Poor = o.optLong("o2Poor", 0L),
                    o2Rich = o.optLong("o2Rich", 0L),
                    o2Total = o.optLong("o2Total", 0L),
                    virtualO2V = WelfordStat.fromJson(o.optJSONObject("virtualO2V")),
                    virtualO2Conf = WelfordStat.fromJson(o.optJSONObject("virtualO2Conf")),
                )
            }
        }
    }

    private val lock = Any()
    private val gasCells = LinkedHashMap<String, GasCell>()
    private val gnvByRegime = LinkedHashMap<String, MutableMap<String, GnvCell>>()
    private val regimeOrder = ArrayList<String>()

    init {
        load()
    }

    fun cellKey(rpm: Double, mapBar: Double): String {
        val rBin = ((rpm / RPM_BIN).toInt().coerceAtLeast(0)) * RPM_BIN
        val mBin = (floor(mapBar / MAP_BIN_BAR).toInt().coerceAtLeast(0)) * 5
        return "$rBin|$mBin"
    }

    fun observeFrame(frame: DiagnosticoFrame, virtualObd: VirtualObdEstimate?, regimeId: String) {
        if (!frame.hasMp48) return
        val rpm = frame.rpm.toDouble()
        if (rpm < 600.0 || frame.mapBar <= 0.12 || frame.petrolMs < 0.4) return
        // Somente regime estável
        val steadyTol = maxOf(25.0, 0.02 * rpm)
        if (abs(frame.rpmPerCycle.toDouble()) > steadyTol) return
        val water = frame.effectiveWaterC
        if (water != null && water < 60.0) return

        val key = cellKey(rpm, frame.mapBar)
        synchronized(lock) {
            when (frame.fuelState) {
                "GASOLINA" -> {
                    val gc = gasCells.getOrPut(key) { GasCell() }
                    gc.petrolMs.add(frame.petrolMs)
                    gc.mapBar.add(frame.mapBar)
                }
                "GNV" -> {
                    if (regimeOrder.lastOrNull() != regimeId) regimeOrder.add(regimeId)
                    val rMap = gnvByRegime.getOrPut(regimeId) { LinkedHashMap() }
                    val nc = rMap.getOrPut(key) { GnvCell() }
                    nc.petrolMs.add(frame.petrolMs)
                    frame.gasMs?.let { if (it > 0.0) nc.gasMs.add(it) }
                    frame.obdO2B1S1V?.let { o2 ->
                        nc.realO2V.add(o2)
                        nc.o2Total++
                        if (o2 < 0.20) nc.o2Poor++ else if (o2 > 0.80) nc.o2Rich++
                    }
                    frame.obdStftPct?.let { nc.realStft.add(it) }
                    if (frame.obdO2B1S1V == null && virtualObd?.o2EstV != null) {
                        nc.virtualO2V.add(virtualObd.o2EstV)
                        virtualObd.confidence?.let { nc.virtualO2Conf.add(it) }
                    }
                }
            }
        }
    }

    private data class CellEval(
        val cellKey: String,
        val rpmBin: Int,
        val refPetrolMs: Double?,
        val gnvPetrolMs: Double?,
        val nGas: Long,
        val nGnv: Long,
        val nEff: Long,
        val factor: Double?,
        val trimRatio: Double?,
        val rawDeltaPct: Double?,
        val stepPct: Double?,
        val remainingPct: Double?,
        val ciHalfPct: Double?,
        val confidence: String,
        val o2Confirmation: String,
        val sufficient: Boolean,
    )

    private fun evaluateRegimeCellsLocked(regimeId: String): List<CellEval> {
        val gnvMap = gnvByRegime[regimeId].orEmpty()
        val out = ArrayList<CellEval>()
        for ((key, nc) in gnvMap) {
            val gc = gasCells[key]
            val rpmBin = key.substringBefore("|").toIntOrNull() ?: 0
            val nGas = gc?.petrolMs?.n ?: 0L
            val nGnv = nc.petrolMs.n
            val nEff = minOf(nGas, nGnv)
            val suf = gc != null && nEff >= minSamples && gc.petrolMs.mean > 0.2 && nc.petrolMs.mean > 0.2

            val o2Conf = confirmO2Text(nc)
            if (gc == null || gc.petrolMs.n == 0L || nc.petrolMs.n == 0L || gc.petrolMs.mean <= 0.2) {
                out.add(
                    CellEval(
                        cellKey = key, rpmBin = rpmBin, refPetrolMs = gc?.petrolMs?.mean,
                        gnvPetrolMs = nc.petrolMs.mean.takeIf { nGnv > 0 },
                        nGas = nGas, nGnv = nGnv, nEff = nEff,
                        factor = null, trimRatio = null, rawDeltaPct = null, stepPct = null,
                        remainingPct = null, ciHalfPct = null,
                        confidence = "INSUFICIENTE", o2Confirmation = o2Conf, sufficient = false,
                    ),
                )
                continue
            }

            val refMean = gc.petrolMs.mean
            val gnvMean = nc.petrolMs.mean
            val factor = gnvMean / refMean
            val trimRatio = refMean / gnvMean
            val rawDeltaPct = (factor - 1.0) * 100.0
            val seRel = sqrt(
                (if (nGnv > 1) nc.petrolMs.variance() / (nGnv * gnvMean * gnvMean) else 0.0) +
                    (if (nGas > 1) gc.petrolMs.variance() / (nGas * refMean * refMean) else 0.0),
            )
            val ciHalfPct = 1.96 * factor * seRel * 100.0
            val stepPct = rawDeltaPct.coerceIn(-MAX_STEP_PCT, MAX_STEP_PCT)
            val remainingPct = (((1.0 + rawDeltaPct / 100.0) / (1.0 + stepPct / 100.0)) - 1.0) * 100.0

            val conf = when {
                !suf -> "INSUFICIENTE"
                nEff >= minSamples * 3 && ciHalfPct <= 2.0 -> "ALTA"
                nEff >= minSamples && ciHalfPct <= 4.0 -> "MEDIA"
                else -> "BAIXA"
            }

            out.add(
                CellEval(
                    cellKey = key, rpmBin = rpmBin, refPetrolMs = refMean, gnvPetrolMs = gnvMean,
                    nGas = nGas, nGnv = nGnv, nEff = nEff,
                    factor = factor, trimRatio = trimRatio, rawDeltaPct = rawDeltaPct,
                    stepPct = stepPct, remainingPct = remainingPct, ciHalfPct = ciHalfPct,
                    confidence = conf, o2Confirmation = o2Conf, sufficient = suf,
                ),
            )
        }
        return out
    }

    private fun confirmO2Text(nc: GnvCell): String {
        if (nc.o2Total >= 5L) {
            val poorPct = nc.o2Poor * 100.0 / nc.o2Total
            val richPct = nc.o2Rich * 100.0 / nc.o2Total
            val stftTxt = if (nc.realStft.n >= 3L) String.format(Locale.US, ", STFT %+.1f%%", nc.realStft.mean) else ""
            return String.format(Locale.US, "OBD O2 %.2f V (pobre %.0f%%, rica %.0f%%%s)", nc.realO2V.mean, poorPct, richPct, stftTxt)
        }
        if (nc.virtualO2V.n >= 5L) {
            val conf = if (nc.virtualO2Conf.n > 0L) nc.virtualO2Conf.mean * 100.0 else 0.0
            return String.format(Locale.US, "O2 virtual %.2f V (conf. %.0f%%)", nc.virtualO2V.mean, conf)
        }
        return "Só MP48 (sem O2)"
    }

    fun generateReportJson(ecuParams: EcuReadOnlyParams, activeRegimeId: String): JSONObject = synchronized(lock) {
        val targetRegime = if (gnvByRegime.containsKey(activeRegimeId)) activeRegimeId
        else gnvByRegime.keys.lastOrNull() ?: activeRegimeId

        val evals = evaluateRegimeCellsLocked(targetRegime)
        val rpmBins = ecuParams.rpmBins ?: KMapPhysicalAxes.rpmBins()
        val petrolBins = ecuParams.petrolBins ?: KMapPhysicalAxes.petrolBins()
        val curveAxis = ecuParams.kCurvePetrolAxis ?: DEFAULT_CURVE_AXIS_MS

        // (a) Mapa K agrupado por (row = petrol_ms bin, col = rpm bin de GIRI_PER_K)
        val mapBuckets = LinkedHashMap<Pair<Int, Int>, MutableList<CellEval>>()
        for (ev in evals) {
            val refMs = ev.refPetrolMs ?: ev.gnvPetrolMs ?: continue
            val row = petrolBins.indices.minByOrNull { abs(petrolBins[it] - refMs) } ?: continue
            val col = rpmBins.indices.minByOrNull { abs(rpmBins[it] - ev.rpmBin) } ?: continue
            mapBuckets.getOrPut(row to col) { ArrayList() }.add(ev)
        }

        val mapCellsArr = JSONArray()
        for ((coord, list) in mapBuckets.entries.sortedWith(compareBy({ it.key.first }, { it.key.second }))) {
            val (row, col) = coord
            val agg = aggregateBucket(list)
            val curK = ecuParams.kMapGrid?.getOrNull(row)?.getOrNull(col)
            val sugK = if (agg.sufficient && curK != null && agg.stepPct != null) {
                (curK * (1.0 + agg.stepPct / 100.0)).let { Math.round(it).toInt() }.coerceIn(50, 250)
            } else null

            val msg = if (!agg.sufficient) {
                "insuficiente (n=${agg.nGas} gas / ${agg.nGnv} GNV, precisa ≥$minSamples)"
            } else {
                String.format(
                    Locale.US,
                    "passo %+.1f%% (erro bruto %+.1f%%, restante %+.1f%%)",
                    agg.stepPct,
                    agg.rawDeltaPct,
                    agg.remainingPct,
                )
            }
            mapCellsArr.put(
                JSONObject()
                    .put("parameter", String.format(Locale.US, "Mapa K [%d,%d] (%d rpm · %.1f ms)", row + 1, col + 1, rpmBins[col], petrolBins[row]))
                    .put("row", row)
                    .put("col", col)
                    .put("rpmBin", rpmBins[col])
                    .put("petrolBinMs", petrolBins[row])
                    .put("currentK", curK ?: JSONObject.NULL)
                    .put("suggestedK", sugK ?: JSONObject.NULL)
                    .put("stepPct", agg.stepPct ?: JSONObject.NULL)
                    .put("rawDeltaPct", agg.rawDeltaPct ?: JSONObject.NULL)
                    .put("remainingPct", agg.remainingPct ?: JSONObject.NULL)
                    .put("nGasoline", agg.nGas)
                    .put("nGnv", agg.nGnv)
                    .put("nEffective", agg.nEff)
                    .put("ciHalfPct", agg.ciHalfPct ?: JSONObject.NULL)
                    .put("confidence", agg.confidence)
                    .put("o2Confirmation", agg.o2Conf)
                    .put("sufficient", agg.sufficient)
                    .put("message", msg)
                    .put("readOnly", true),
            )
        }

        // (b) Curva K global indexada por petrol_inj_ms (30 pontos)
        val curveBuckets = LinkedHashMap<Int, MutableList<CellEval>>()
        for (ev in evals) {
            val refMs = ev.refPetrolMs ?: ev.gnvPetrolMs ?: continue
            val ptIdx = curveAxis.indices.minByOrNull { abs(curveAxis[it] - refMs) } ?: continue
            curveBuckets.getOrPut(ptIdx) { ArrayList() }.add(ev)
        }

        val curvePointsArr = JSONArray()
        for ((idx, list) in curveBuckets.entries.sortedBy { it.key }) {
            val agg = aggregateBucket(list)
            val curFactor = ecuParams.kCurveFactors?.getOrNull(idx)
            val sugFactor = if (agg.sufficient && curFactor != null && agg.stepPct != null) {
                (curFactor * (1.0 + agg.stepPct / 100.0)).coerceIn(0.60, 1.80)
            } else null

            val msg = if (!agg.sufficient) {
                "insuficiente (n=${agg.nGas} gas / ${agg.nGnv} GNV, precisa ≥$minSamples)"
            } else {
                String.format(
                    Locale.US,
                    "passo %+.1f%% (erro bruto %+.1f%%, restante %+.1f%%)",
                    agg.stepPct,
                    agg.rawDeltaPct,
                    agg.remainingPct,
                )
            }
            curvePointsArr.put(
                JSONObject()
                    .put("parameter", String.format(Locale.US, "Curva K [%d] (%.2f ms)", idx + 1, curveAxis[idx]))
                    .put("pointIndex", idx)
                    .put("petrolMs", curveAxis[idx])
                    .put("currentFactor", curFactor ?: JSONObject.NULL)
                    .put("suggestedFactor", sugFactor ?: JSONObject.NULL)
                    .put("stepPct", agg.stepPct ?: JSONObject.NULL)
                    .put("rawDeltaPct", agg.rawDeltaPct ?: JSONObject.NULL)
                    .put("remainingPct", agg.remainingPct ?: JSONObject.NULL)
                    .put("nGasoline", agg.nGas)
                    .put("nGnv", agg.nGnv)
                    .put("nEffective", agg.nEff)
                    .put("ciHalfPct", agg.ciHalfPct ?: JSONObject.NULL)
                    .put("confidence", agg.confidence)
                    .put("o2Confirmation", agg.o2Conf)
                    .put("sufficient", agg.sufficient)
                    .put("message", msg)
                    .put("readOnly", true),
            )
        }

        // (c) Correção restante (meta 0) e tendência ao longo dos regimes
        val sufficientEvals = evals.filter { it.sufficient && it.remainingPct != null }
        val meanAbsRemaining = if (sufficientEvals.isNotEmpty()) {
            sufficientEvals.map { abs(it.remainingPct!!) }.average()
        } else null
        val meanAbsRawError = if (sufficientEvals.isNotEmpty()) {
            sufficientEvals.map { abs(it.rawDeltaPct!!) }.average()
        } else null

        val trendArr = JSONArray()
        val regimeErrors = ArrayList<Double>()
        for (reg in regimeOrder.distinct()) {
            val rEvals = evaluateRegimeCellsLocked(reg).filter { it.sufficient && it.rawDeltaPct != null }
            val rErr = if (rEvals.isNotEmpty()) rEvals.map { abs(it.rawDeltaPct!!) }.average() else null
            val rRem = if (rEvals.isNotEmpty()) rEvals.map { abs(it.remainingPct!!) }.average() else null
            if (rErr != null) regimeErrors.add(rErr)
            trendArr.put(
                JSONObject()
                    .put("regimeId", reg)
                    .put("cellsEvaluated", rEvals.size)
                    .put("meanAbsErrorPct", rErr ?: JSONObject.NULL)
                    .put("meanAbsRemainingPct", rRem ?: JSONObject.NULL),
            )
        }
        val trendStatus = when {
            regimeErrors.size < 2 -> "UNICO_REGIME"
            regimeErrors.last() < regimeErrors.first() - 0.5 -> "MELHORANDO"
            regimeErrors.last() > regimeErrors.first() + 0.5 -> "PIORANDO"
            else -> "ESTAVEL"
        }

        JSONObject()
            .put("schema", SCHEMA)
            .put("readOnly", true)
            .put("regimeId", targetRegime)
            .put("minSamples", minSamples)
            .put("maxStepPct", MAX_STEP_PCT)
            .put("targetRemainingPct", 0.0)
            .put("meanAbsErrorPct", meanAbsRawError ?: JSONObject.NULL)
            .put("meanAbsRemainingPct", meanAbsRemaining ?: JSONObject.NULL)
            .put("trendStatus", trendStatus)
            .put("regimeTrend", trendArr)
            .put("mapCells", mapCellsArr)
            .put("curvePoints", curvePointsArr)
    }

    private data class BucketAgg(
        val nGas: Long,
        val nGnv: Long,
        val nEff: Long,
        val rawDeltaPct: Double?,
        val stepPct: Double?,
        val remainingPct: Double?,
        val ciHalfPct: Double?,
        val confidence: String,
        val o2Conf: String,
        val sufficient: Boolean,
    )

    private fun aggregateBucket(list: List<CellEval>): BucketAgg {
        val totalGas = list.sumOf { it.nGas }
        val totalGnv = list.sumOf { it.nGnv }
        val totalEff = minOf(totalGas, totalGnv)
        val valid = list.filter { it.rawDeltaPct != null && it.nEff > 0L }
        if (valid.isEmpty() || totalEff < minSamples) {
            return BucketAgg(
                nGas = totalGas, nGnv = totalGnv, nEff = totalEff,
                rawDeltaPct = null, stepPct = null, remainingPct = null, ciHalfPct = null,
                confidence = "INSUFICIENTE",
                o2Conf = list.firstOrNull()?.o2Confirmation ?: "Só MP48 (sem O2)",
                sufficient = false,
            )
        }
        val wSum = valid.sumOf { it.nEff.toDouble() }
        val rawMean = valid.sumOf { it.rawDeltaPct!! * it.nEff } / wSum
        val ciMean = valid.sumOf { (it.ciHalfPct ?: 5.0) * it.nEff } / wSum
        val step = rawMean.coerceIn(-MAX_STEP_PCT, MAX_STEP_PCT)
        val rem = (((1.0 + rawMean / 100.0) / (1.0 + step / 100.0)) - 1.0) * 100.0
        val conf = when {
            totalEff >= minSamples * 3 && ciMean <= 2.0 -> "ALTA"
            totalEff >= minSamples && ciMean <= 4.0 -> "MEDIA"
            else -> "BAIXA"
        }
        val o2Best = list.firstOrNull { it.o2Confirmation.startsWith("OBD O2") }?.o2Confirmation
            ?: list.firstOrNull()?.o2Confirmation ?: "Só MP48 (sem O2)"
        return BucketAgg(
            nGas = totalGas, nGnv = totalGnv, nEff = totalEff,
            rawDeltaPct = rawMean, stepPct = step, remainingPct = rem, ciHalfPct = ciMean,
            confidence = conf, o2Conf = o2Best, sufficient = true,
        )
    }

    fun renderPatchMarkdown(report: JSONObject): String {
        val sb = StringBuilder()
        sb.append("# Patch de Equivalência (Somente Sugestão — Nunca Grava Sozinho)\n\n")
        sb.append("- Regime: `${report.optString("regimeId")}`\n")
        sb.append("- Limite por passo: ±${report.optDouble("maxStepPct", 5.0)}%\n")
        val rem = if (report.has("meanAbsRemainingPct") && !report.isNull("meanAbsRemainingPct")) {
            String.format(Locale.US, "%.2f%%", report.getDouble("meanAbsRemainingPct"))
        } else "—"
        sb.append("- Correção restante média (meta 0%): **$rem** · Tendência: **${report.optString("trendStatus")}**\n\n")

        fun appendTable(title: String, arr: JSONArray?, isMap: Boolean) {
            sb.append("## $title\n\n")
            if (arr == null || arr.length() == 0) {
                sb.append("Sem células suficientes.\n\n")
                return
            }
            sb.append("| Parâmetro | Atual | Sugerido | Passo | Restante | n | Confiança | Confirmação O2 |\n")
            sb.append("|---|---:|---:|---:|---:|---:|---|---|\n")
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val param = o.optString("parameter")
                val cur = if (isMap) {
                    if (o.isNull("currentK")) "—" else o.getInt("currentK").toString()
                } else {
                    if (o.isNull("currentFactor")) "—" else String.format(Locale.US, "%.3f", o.getDouble("currentFactor"))
                }
                val sug = if (isMap) {
                    if (o.isNull("suggestedK")) "—" else o.getInt("suggestedK").toString()
                } else {
                    if (o.isNull("suggestedFactor")) "—" else String.format(Locale.US, "%.3f", o.getDouble("suggestedFactor"))
                }
                val step = if (o.isNull("stepPct")) "—" else String.format(Locale.US, "%+.1f%%", o.getDouble("stepPct"))
                val rest = if (o.isNull("remainingPct")) "—" else String.format(Locale.US, "%+.1f%%", o.getDouble("remainingPct"))
                val n = o.optLong("nEffective", 0L)
                val conf = o.optString("confidence")
                val o2 = o.optString("o2Confirmation")
                sb.append("| $param | $cur | $sug | $step | $rest | $n | $conf | $o2 |\n")
            }
            sb.append("\n")
        }

        appendTable("Mapa K (células RPM × T.inj)", report.optJSONArray("mapCells"), isMap = true)
        appendTable("Curva K Global (30 pontos)", report.optJSONArray("curvePoints"), isMap = false)
        return sb.toString()
    }

    fun merge(other: EquivalenceCorrectionGenerator) {
        val oJson = other.toFullJson()
        synchronized(lock) {
            oJson.optJSONObject("gasCells")?.let { gObj ->
                for (k in gObj.keys()) {
                    val parsed = GasCell.fromJson(gObj.optJSONObject(k))
                    gasCells[k] = gasCells[k]?.merge(parsed) ?: parsed
                }
            }
            oJson.optJSONObject("gnvByRegime")?.let { rObj ->
                for (reg in rObj.keys()) {
                    if (regimeOrder.lastOrNull() != reg) regimeOrder.add(reg)
                    val srcMap = rObj.optJSONObject(reg) ?: continue
                    val dstMap = gnvByRegime.getOrPut(reg) { LinkedHashMap() }
                    for (k in srcMap.keys()) {
                        val parsed = GnvCell.fromJson(srcMap.optJSONObject(k))
                        dstMap[k] = dstMap[k]?.merge(parsed) ?: parsed
                    }
                }
            }
        }
    }

    fun toFullJson(): JSONObject = synchronized(lock) {
        val gObj = JSONObject()
        for ((k, v) in gasCells) gObj.put(k, v.toJson())
        val rObj = JSONObject()
        for ((reg, map) in gnvByRegime) {
            val cObj = JSONObject()
            for ((k, v) in map) cObj.put(k, v.toJson())
            rObj.put(reg, cObj)
        }
        JSONObject()
            .put("schema", SCHEMA)
            .put("regimeOrder", JSONArray(regimeOrder))
            .put("gasCells", gObj)
            .put("gnvByRegime", rObj)
    }

    fun save(target: File? = file) {
        val f = target ?: return
        val payload = toFullJson().toString()
        runCatching {
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, ".${f.name}.tmp")
            tmp.writeText(payload, Charsets.UTF_8)
            if (!tmp.renameTo(f)) {
                tmp.copyTo(f, overwrite = true)
                tmp.delete()
            }
        }
    }

    fun load(source: File? = file) {
        val f = source ?: return
        if (!f.isFile) return
        runCatching {
            val root = JSONObject(f.readText(Charsets.UTF_8))
            synchronized(lock) {
                gasCells.clear()
                gnvByRegime.clear()
                regimeOrder.clear()
                root.optJSONArray("regimeOrder")?.let { arr ->
                    for (i in 0 until arr.length()) regimeOrder.add(arr.optString(i))
                }
                root.optJSONObject("gasCells")?.let { gObj ->
                    for (k in gObj.keys()) gasCells[k] = GasCell.fromJson(gObj.optJSONObject(k))
                }
                root.optJSONObject("gnvByRegime")?.let { rObj ->
                    for (reg in rObj.keys()) {
                        val srcMap = rObj.optJSONObject(reg) ?: continue
                        val dstMap = LinkedHashMap<String, GnvCell>()
                        for (k in srcMap.keys()) dstMap[k] = GnvCell.fromJson(srcMap.optJSONObject(k))
                        gnvByRegime[reg] = dstMap
                    }
                }
            }
        }
    }
}
