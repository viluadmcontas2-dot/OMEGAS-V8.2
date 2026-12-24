package com.omegas.prohub.diagnostico

import com.omegas.prohub.calibration.KMapPhysicalAxes
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Gerador de Correção de Equivalência (Mapa K e Curva K — SOMENTE LEITURA / SUGESTÃO).
 *
 * Etapa 3b — PARES CASADOS SEM MÍNIMOS:
 * - NÃO existe mínimo de amostras nem de tempo para sugerir.
 * - Assim que um tick de GNV cai numa condição `rpm × MAP` que já tem referência de gasolina
 *   (mesma célula ou vizinha próxima), calcula a equivalência 1:1 na hora e emite a sugestão
 *   imediatamente (`Mapa K` e `Curva K`, passo limitado a ±5%).
 * - Desduplicação estacionária: peso por informação (ticks estacionários repetidos têm peso
 *   exponencialmente decrescente `0.5^streak`, piso 0.05; mudança de condição restaura peso 1.0).
 * - Confiança (0–100% e rótulo ALTA/MEDIA/BAIXA) vem exclusivamente da QUALIDADE do par:
 *   (1) proximidade do casamento rpm×MAP, (2) regime estável vs transiente, (3) estabilidade do sinal,
 *   (4) concordância da sonda O2/STFT (real ou virtual), (5) frescor/idade dos dados — nunca de contagem.
 */
class EquivalenceCorrectionGenerator(
    private val file: File? = null,
    @Suppress("UNUSED_PARAMETER") minSamples: Long = 1L,
) {
    companion object {
        const val SCHEMA = "omegas-equivalence-generator-v2"
        const val MAX_STEP_PCT = 5.0
        const val ENVELOPE_MAP_TOL_BAR = 0.03
        const val ENVELOPE_RPM_TOL = 150.0
        const val RPM_BIN = 250
        const val MAP_BIN_BAR = 0.05
        private const val FINE_RPM_STEP = 50
        private const val FINE_MAP_STEP_BAR = 0.01
        private const val MAX_FINE_GAS_SAMPLES = 600
        val DEFAULT_CURVE_AXIS_MS: DoubleArray = DoubleArray(30) { 1.5 + it * 0.5 }
    }

    /** Estatística incremental ponderada (West's weighted online mean & M2) com fusão exata. */
    class WeightedStat(
        var rawCount: Long = 0L,
        var wSum: Double = 0.0,
        var wSqSum: Double = 0.0,
        var mean: Double = 0.0,
        var m2: Double = 0.0,
    ) {
        fun add(x: Double, weight: Double = 1.0) {
            if (!x.isFinite() || !weight.isFinite() || weight <= 0.0) return
            rawCount += 1L
            val temp = wSum + weight
            val delta = x - mean
            val r = delta * weight / temp
            mean += r
            m2 += wSum * delta * r
            wSum = temp
            wSqSum += weight * weight
        }

        fun variance(): Double = if (rawCount > 1L && wSum > 0.0) (m2 / wSum).coerceAtLeast(0.0) else 0.0

        fun stdDev(): Double = sqrt(variance())

        fun copy(): WeightedStat = WeightedStat(rawCount, wSum, wSqSum, mean, m2)

        fun merge(other: WeightedStat): WeightedStat {
            if (wSum <= 0.0 && rawCount == 0L) return other.copy()
            if (other.wSum <= 0.0 && other.rawCount == 0L) return copy()
            val totalW = wSum + other.wSum
            if (totalW <= 0.0) return copy()
            val delta = other.mean - mean
            val newMean = mean + delta * (other.wSum / totalW)
            val newM2 = m2 + other.m2 + delta * delta * (wSum * other.wSum / totalW)
            return WeightedStat(
                rawCount = rawCount + other.rawCount,
                wSum = totalW,
                wSqSum = wSqSum + other.wSqSum,
                mean = newMean,
                m2 = newM2,
            )
        }

        fun toJson(): JSONObject = JSONObject()
            .put("rawCount", rawCount)
            .put("wSum", wSum)
            .put("wSqSum", wSqSum)
            .put("mean", mean)
            .put("m2", m2)

        companion object {
            fun fromJson(o: JSONObject?): WeightedStat {
                if (o == null) return WeightedStat()
                val legacyN = o.optLong("n", 0L)
                val rawCount = o.optLong("rawCount", legacyN)
                val wSum = if (o.has("wSum")) o.optDouble("wSum", 0.0) else legacyN.toDouble()
                val wSqSum = if (o.has("wSqSum")) o.optDouble("wSqSum", 0.0) else legacyN.toDouble()
                return WeightedStat(
                    rawCount = rawCount,
                    wSum = wSum,
                    wSqSum = wSqSum,
                    mean = o.optDouble("mean", 0.0),
                    m2 = o.optDouble("m2", 0.0),
                )
            }
        }
    }

    class GasCell(
        val petrolMs: WeightedStat = WeightedStat(),
        val rpm: WeightedStat = WeightedStat(),
        val mapBar: WeightedStat = WeightedStat(),
        val o2V: WeightedStat = WeightedStat(),
        var lastWallMs: Long = 0L,
    ) {
        fun merge(other: GasCell): GasCell = GasCell(
            petrolMs = petrolMs.merge(other.petrolMs),
            rpm = rpm.merge(other.rpm),
            mapBar = mapBar.merge(other.mapBar),
            o2V = o2V.merge(other.o2V),
            lastWallMs = maxOf(lastWallMs, other.lastWallMs),
        )

        fun toJson(): JSONObject = JSONObject()
            .put("petrolMs", petrolMs.toJson())
            .put("rpm", rpm.toJson())
            .put("mapBar", mapBar.toJson())
            .put("o2V", o2V.toJson())
            .put("lastWallMs", lastWallMs)

        companion object {
            fun fromJson(o: JSONObject?): GasCell {
                if (o == null) return GasCell()
                return GasCell(
                    petrolMs = WeightedStat.fromJson(o.optJSONObject("petrolMs")),
                    rpm = WeightedStat.fromJson(o.optJSONObject("rpm")),
                    mapBar = WeightedStat.fromJson(o.optJSONObject("mapBar")),
                    o2V = WeightedStat.fromJson(o.optJSONObject("o2V")),
                    lastWallMs = o.optLong("lastWallMs", 0L),
                )
            }
        }
    }

    class GnvCell(
        val petrolMs: WeightedStat = WeightedStat(),
        val gasMs: WeightedStat = WeightedStat(),
        val rpm: WeightedStat = WeightedStat(),
        val mapBar: WeightedStat = WeightedStat(),
        val realO2V: WeightedStat = WeightedStat(),
        val realStft: WeightedStat = WeightedStat(),
        var o2Poor: Long = 0L,
        var o2Rich: Long = 0L,
        var o2Total: Long = 0L,
        val virtualO2V: WeightedStat = WeightedStat(),
        val virtualO2Conf: WeightedStat = WeightedStat(),
        val pairDeltaPct: WeightedStat = WeightedStat(),
        val pairQuality: WeightedStat = WeightedStat(),
        val qProximity: WeightedStat = WeightedStat(),
        val qRegime: WeightedStat = WeightedStat(),
        val qStability: WeightedStat = WeightedStat(),
        val qO2Agree: WeightedStat = WeightedStat(),
        val qFreshness: WeightedStat = WeightedStat(),
        var pairCount: Long = 0L,
        var infoWeightSum: Double = 0.0,
        var lastWallMs: Long = 0L,
    ) {
        fun merge(other: GnvCell): GnvCell = GnvCell(
            petrolMs = petrolMs.merge(other.petrolMs),
            gasMs = gasMs.merge(other.gasMs),
            rpm = rpm.merge(other.rpm),
            mapBar = mapBar.merge(other.mapBar),
            realO2V = realO2V.merge(other.realO2V),
            realStft = realStft.merge(other.realStft),
            o2Poor = o2Poor + other.o2Poor,
            o2Rich = o2Rich + other.o2Rich,
            o2Total = o2Total + other.o2Total,
            virtualO2V = virtualO2V.merge(other.virtualO2V),
            virtualO2Conf = virtualO2Conf.merge(other.virtualO2Conf),
            pairDeltaPct = pairDeltaPct.merge(other.pairDeltaPct),
            pairQuality = pairQuality.merge(other.pairQuality),
            qProximity = qProximity.merge(other.qProximity),
            qRegime = qRegime.merge(other.qRegime),
            qStability = qStability.merge(other.qStability),
            qO2Agree = qO2Agree.merge(other.qO2Agree),
            qFreshness = qFreshness.merge(other.qFreshness),
            pairCount = pairCount + other.pairCount,
            infoWeightSum = infoWeightSum + other.infoWeightSum,
            lastWallMs = maxOf(lastWallMs, other.lastWallMs),
        )

        fun toJson(): JSONObject = JSONObject()
            .put("petrolMs", petrolMs.toJson())
            .put("gasMs", gasMs.toJson())
            .put("rpm", rpm.toJson())
            .put("mapBar", mapBar.toJson())
            .put("realO2V", realO2V.toJson())
            .put("realStft", realStft.toJson())
            .put("o2Poor", o2Poor)
            .put("o2Rich", o2Rich)
            .put("o2Total", o2Total)
            .put("virtualO2V", virtualO2V.toJson())
            .put("virtualO2Conf", virtualO2Conf.toJson())
            .put("pairDeltaPct", pairDeltaPct.toJson())
            .put("pairQuality", pairQuality.toJson())
            .put("qProximity", qProximity.toJson())
            .put("qRegime", qRegime.toJson())
            .put("qStability", qStability.toJson())
            .put("qO2Agree", qO2Agree.toJson())
            .put("qFreshness", qFreshness.toJson())
            .put("pairCount", pairCount)
            .put("infoWeightSum", infoWeightSum)
            .put("lastWallMs", lastWallMs)

        companion object {
            fun fromJson(o: JSONObject?): GnvCell {
                if (o == null) return GnvCell()
                return GnvCell(
                    petrolMs = WeightedStat.fromJson(o.optJSONObject("petrolMs")),
                    gasMs = WeightedStat.fromJson(o.optJSONObject("gasMs")),
                    rpm = WeightedStat.fromJson(o.optJSONObject("rpm")),
                    mapBar = WeightedStat.fromJson(o.optJSONObject("mapBar")),
                    realO2V = WeightedStat.fromJson(o.optJSONObject("realO2V")),
                    realStft = WeightedStat.fromJson(o.optJSONObject("realStft")),
                    o2Poor = o.optLong("o2Poor", 0L),
                    o2Rich = o.optLong("o2Rich", 0L),
                    o2Total = o.optLong("o2Total", 0L),
                    virtualO2V = WeightedStat.fromJson(o.optJSONObject("virtualO2V")),
                    virtualO2Conf = WeightedStat.fromJson(o.optJSONObject("virtualO2Conf")),
                    pairDeltaPct = WeightedStat.fromJson(o.optJSONObject("pairDeltaPct")),
                    pairQuality = WeightedStat.fromJson(o.optJSONObject("pairQuality")),
                    qProximity = WeightedStat.fromJson(o.optJSONObject("qProximity")),
                    qRegime = WeightedStat.fromJson(o.optJSONObject("qRegime")),
                    qStability = WeightedStat.fromJson(o.optJSONObject("qStability")),
                    qO2Agree = WeightedStat.fromJson(o.optJSONObject("qO2Agree")),
                    qFreshness = WeightedStat.fromJson(o.optJSONObject("qFreshness")),
                    pairCount = o.optLong("pairCount", 0L),
                    infoWeightSum = o.optDouble("infoWeightSum", 0.0),
                    lastWallMs = o.optLong("lastWallMs", 0L),
                )
            }
        }
    }

    private data class LastTick(
        val rpm: Double,
        val mapBar: Double,
        val petrolMs: Double,
        val wallMs: Long,
        val streak: Int,
    )

    private data class QualityBreakdown(
        val overall: Double,
        val proximity: Double,
        val regime: Double,
        val stability: Double,
        val o2Agreement: Double,
        val freshness: Double,
    )

    private data class FineGasSample(
        val rpm: Double,
        val mapBar: Double,
        val petrolMs: Double,
        val cellKey: String,
        val wallMs: Long,
    )

    private data class GasMatchResult(
        val gasKey: String,
        val gasCell: GasCell,
        val refPetrolMs: Double,
        val deltaRpm: Double,
        val deltaMapBar: Double,
        val inStrictEnvelope: Boolean,
    )

    private val lock = Any()
    private val gasCells = LinkedHashMap<String, GasCell>()
    private val gasFineSamples = LinkedHashMap<String, FineGasSample>()
    private val gnvByRegime = LinkedHashMap<String, MutableMap<String, GnvCell>>()
    private val regimeOrder = ArrayList<String>()
    private val lastTickByFuel = HashMap<String, LastTick>()
    private var lastLivePairJson: JSONObject? = null

    init {
        load()
    }

    fun cellKey(rpm: Double, mapBar: Double): String {
        val rBin = ((rpm / RPM_BIN).toInt().coerceAtLeast(0)) * RPM_BIN
        val mBin = (floor(mapBar / MAP_BIN_BAR).toInt().coerceAtLeast(0)) * 5
        return "$rBin|$mBin"
    }

    private fun parseCellCoords(key: String): Pair<Int, Double> {
        val parts = key.split("|")
        val r = parts.getOrNull(0)?.toIntOrNull() ?: 0
        val m = (parts.getOrNull(1)?.toIntOrNull() ?: 0) / 100.0
        return r to m
    }

    /**
     * Peso por informação (desduplicação estacionária):
     * - Quando o tick repete a mesma condição estável (`|Δrpm|<=40`, `|Δmap|<=0.015`, `|Δpetrol|<=0.08`, `<5s`),
     *   o peso decai exponencialmente (`0.5^streak`, piso 0.05).
     * - Quando muda de condição, volta a 1.0 imediatamente.
     * - Em regime transiente, aplica fator 0.35 (não descarta, mas marca qualidade menor).
     */
    private fun computeInfoWeightLocked(fuel: String, rpm: Double, mapBar: Double, petrolMs: Double, wallMs: Long, isSteady: Boolean): Double {
        val prev = lastTickByFuel[fuel]
        val sameStationary = prev != null &&
            isSteady &&
            abs(rpm - prev.rpm) <= 40.0 &&
            abs(mapBar - prev.mapBar) <= 0.015 &&
            abs(petrolMs - prev.petrolMs) <= 0.08 &&
            (wallMs <= 0L || prev.wallMs <= 0L || abs(wallMs - prev.wallMs) < 5_000L)

        val streak = if (sameStationary) (prev!!.streak + 1).coerceAtMost(12) else 0
        lastTickByFuel[fuel] = LastTick(rpm, mapBar, petrolMs, wallMs, streak)

        val baseWeight = if (streak == 0) 1.0 else maxOf(0.05, 0.5.pow(streak.coerceAtMost(8)))
        return if (isSteady) baseWeight else (baseWeight * 0.35).coerceAtLeast(0.05)
    }

    private fun fineGasKey(rpm: Double, mapBar: Double): String {
        val r = (rpm / FINE_RPM_STEP).toInt().coerceAtLeast(0)
        val m = floor(mapBar / FINE_MAP_STEP_BAR).toInt().coerceAtLeast(0)
        return "$r|$m"
    }

    private fun findBestGasReferenceLocked(rpm: Double, mapBar: Double): GasMatchResult? {
        // 1. Prioriza envelope estrito 1:1 (MAP ±0,03 bar, RPM ±150 rpm)
        val rIdx = (rpm / FINE_RPM_STEP).toInt().coerceAtLeast(0)
        val mIdx = floor(mapBar / FINE_MAP_STEP_BAR).toInt().coerceAtLeast(0)
        val rSpan = (ENVELOPE_RPM_TOL / FINE_RPM_STEP).toInt() + 1
        val mSpan = (ENVELOPE_MAP_TOL_BAR / FINE_MAP_STEP_BAR).toInt() + 1
        var bestFine: FineGasSample? = null
        var bestFineDist = Double.MAX_VALUE
        for (dr in -rSpan..rSpan) {
            for (dm in -mSpan..mSpan) {
                val cand = gasFineSamples["${rIdx + dr}|${mIdx + dm}"] ?: continue
                val dRpm = abs(rpm - cand.rpm)
                val dMap = abs(mapBar - cand.mapBar)
                if (dRpm > ENVELOPE_RPM_TOL + 1e-9 || dMap > ENVELOPE_MAP_TOL_BAR + 1e-9) continue
                val dist = hypot(dRpm / ENVELOPE_RPM_TOL, dMap / ENVELOPE_MAP_TOL_BAR)
                if (dist < bestFineDist) {
                    bestFineDist = dist
                    bestFine = cand
                }
            }
        }
        if (bestFine != null) {
            val gc = gasCells[bestFine.cellKey]
            if (gc != null && gc.petrolMs.rawCount > 0L && gc.petrolMs.mean > 0.2) {
                return GasMatchResult(
                    gasKey = bestFine.cellKey,
                    gasCell = gc,
                    refPetrolMs = bestFine.petrolMs,
                    deltaRpm = abs(rpm - bestFine.rpm),
                    deltaMapBar = abs(mapBar - bestFine.mapBar),
                    inStrictEnvelope = true,
                )
            }
        }

        // 2. Fallback para célula exata (250 rpm × 0,05 bar) ou vizinha próxima
        val exactKey = cellKey(rpm, mapBar)
        val exact = gasCells[exactKey]
        if (exact != null && exact.petrolMs.rawCount > 0L && exact.petrolMs.mean > 0.2) {
            val refRpm = if (exact.rpm.rawCount > 0L) exact.rpm.mean else parseCellCoords(exactKey).first.toDouble()
            val refMap = if (exact.mapBar.rawCount > 0L) exact.mapBar.mean else parseCellCoords(exactKey).second
            val dRpm = abs(rpm - refRpm)
            val dMap = abs(mapBar - refMap)
            val strict = dRpm <= ENVELOPE_RPM_TOL && dMap <= ENVELOPE_MAP_TOL_BAR
            return GasMatchResult(exactKey, exact, exact.petrolMs.mean, dRpm, dMap, strict)
        }
        var bestKey: String? = null
        var bestCell: GasCell? = null
        var bestDist = Double.MAX_VALUE
        var bestDrpm = 0.0
        var bestDmap = 0.0
        for ((k, gc) in gasCells) {
            if (gc.petrolMs.rawCount == 0L || gc.petrolMs.mean <= 0.2) continue
            val refRpm = if (gc.rpm.rawCount > 0L) gc.rpm.mean else parseCellCoords(k).first.toDouble()
            val refMap = if (gc.mapBar.rawCount > 0L) gc.mapBar.mean else parseCellCoords(k).second
            val rawDrpm = abs(rpm - refRpm)
            val rawDmap = abs(mapBar - refMap)
            val dRpm = rawDrpm / RPM_BIN.toDouble()
            val dMap = rawDmap / MAP_BIN_BAR
            if (dRpm > 1.25 || dMap > 1.25) continue
            val dist = hypot(dRpm, dMap)
            if (dist <= 1.50 && dist < bestDist) {
                bestDist = dist
                bestKey = k
                bestCell = gc
                bestDrpm = rawDrpm
                bestDmap = rawDmap
            }
        }
        return if (bestKey != null && bestCell != null) {
            val strict = bestDrpm <= ENVELOPE_RPM_TOL && bestDmap <= ENVELOPE_MAP_TOL_BAR
            GasMatchResult(bestKey, bestCell, bestCell.petrolMs.mean, bestDrpm, bestDmap, strict)
        } else null
    }

    private fun scorePairQuality(
        rpm: Double,
        mapBar: Double,
        rpmPerCycle: Int,
        gnvWallMs: Long,
        gnvPetrolMs: Double,
        gasCell: GasCell,
        gasKey: String,
        gnvCell: GnvCell?,
        rawDeltaPct: Double,
        o2RealV: Double?,
        stftPct: Double?,
        virtualObd: VirtualObdEstimate?,
        ltftPct: Double? = null,
        inStrictEnvelope: Boolean = true,
    ): QualityBreakdown {
        val refRpm = if (gasCell.rpm.rawCount > 0L) gasCell.rpm.mean else parseCellCoords(gasKey).first.toDouble()
        val refMap = if (gasCell.mapBar.rawCount > 0L) gasCell.mapBar.mean else parseCellCoords(gasKey).second
        val normDist = hypot(abs(rpm - refRpm) / RPM_BIN.toDouble(), abs(mapBar - refMap) / MAP_BIN_BAR)
        val baseProximity = exp(-0.75 * normDist).coerceIn(0.15, 1.0)
        val proximity = if (inStrictEnvelope) baseProximity else (baseProximity * 0.78).coerceIn(0.15, 0.85)

        val steadyTol = maxOf(25.0, 0.02 * rpm)
        val transMax = maxOf(150.0, 0.10 * rpm)
        val absDrop = abs(rpmPerCycle.toDouble())
        val regime = if (absDrop <= steadyTol) {
            1.0
        } else {
            val frac = ((absDrop - steadyTol) / (transMax - steadyTol).coerceAtLeast(1.0)).coerceIn(0.0, 1.0)
            (1.0 - 0.75 * frac).coerceIn(0.25, 1.0)
        }

        // Estabilidade do sinal (dispersão relativa da referência + célula GNV; 1º par estável começa bem sem exigir contagem)
        val cvGas = if (gasCell.petrolMs.rawCount > 1L && gasCell.petrolMs.mean > 0.2) {
            gasCell.petrolMs.stdDev() / gasCell.petrolMs.mean
        } else null
        val cvGnv = if (gnvCell != null && gnvCell.petrolMs.rawCount > 1L && gnvCell.petrolMs.mean > 0.2) {
            gnvCell.petrolMs.stdDev() / gnvCell.petrolMs.mean
        } else null
        val maxCv = listOfNotNull(cvGas, cvGnv).maxOrNull()
        val stability = if (maxCv == null) {
            if (absDrop <= steadyTol) 0.78 else 0.45
        } else {
            (1.0 - (maxCv / 0.10)).coerceIn(0.25, 1.0)
        }

        // Concordância da O2 (primário, pobre <0,20 V / rica >0,75 V) e STFT1/LTFT1 (secundário)
        val o2Agree = when {
            o2RealV != null || stftPct != null || ltftPct != null -> {
                val trimLean = (stftPct != null && stftPct > 2.0) || (ltftPct != null && ltftPct > 4.0)
                val trimRich = (stftPct != null && stftPct < -2.0) || (ltftPct != null && ltftPct < -4.0)
                val leanSignal = (o2RealV != null && o2RealV < 0.35) || trimLean
                val richSignal = (o2RealV != null && o2RealV > 0.65) || trimRich
                val strongContradict = (rawDeltaPct > 2.0 && o2RealV != null && o2RealV > 0.75 && (stftPct == null || stftPct < -2.0)) ||
                    (rawDeltaPct < -2.0 && o2RealV != null && o2RealV < 0.20 && (stftPct == null || stftPct > 2.0))
                when {
                    strongContradict -> 0.15
                    rawDeltaPct > 1.2 && leanSignal -> 1.0
                    rawDeltaPct < -1.2 && richSignal -> 1.0
                    abs(rawDeltaPct) <= 1.2 && !leanSignal && !richSignal -> 0.95
                    leanSignal && rawDeltaPct < -1.2 -> 0.25
                    richSignal && rawDeltaPct > 1.2 -> 0.25
                    else -> 0.72
                }
            }
            virtualObd?.o2EstV != null -> {
                val vO2 = virtualObd.o2EstV
                val vConf = (virtualObd.confidence ?: 0.5).coerceIn(0.0, 1.0)
                val agrees = (rawDeltaPct > 1.2 && vO2 < 0.35) ||
                    (rawDeltaPct < -1.2 && vO2 > 0.65) ||
                    (abs(rawDeltaPct) <= 1.2 && vO2 in 0.30..0.70)
                val contradicts = (rawDeltaPct > 2.0 && vO2 > 0.78) || (rawDeltaPct < -2.0 && vO2 < 0.22)
                when {
                    contradicts -> 0.25
                    agrees -> (0.55 + 0.35 * vConf).coerceIn(0.50, 0.90)
                    else -> 0.58
                }
            }
            else -> 0.62 // Só MP48: não bloqueia nem infla artificialmente
        }

        // Idade dos dados (frescor)
        val freshness = if (gnvWallMs > 0L && gasCell.lastWallMs > 0L) {
            val ageHours = abs(gnvWallMs - gasCell.lastWallMs).toDouble() / 3_600_000.0
            (1.0 / (1.0 + ageHours / 72.0)).coerceIn(0.35, 1.0)
        } else {
            0.85
        }

        val overall = (0.28 * proximity + 0.22 * regime + 0.20 * stability + 0.18 * o2Agree + 0.12 * freshness)
            .coerceIn(0.05, 1.0)
        return QualityBreakdown(overall, proximity, regime, stability, o2Agree, freshness)
    }

    fun observeFrame(frame: DiagnosticoFrame, virtualObd: VirtualObdEstimate?, regimeId: String) {
        if (!frame.hasMp48) return
        val rpm = frame.rpm.toDouble()
        if (rpm < 600.0 || frame.mapBar <= 0.12 || frame.petrolMs < 0.4) return
        val steadyTol = maxOf(25.0, 0.02 * rpm)
        val transMax = maxOf(150.0, 0.10 * rpm)
        val absDrop = abs(frame.rpmPerCycle.toDouble())
        if (absDrop > transMax) return
        val isSteady = absDrop <= steadyTol
        val water = frame.effectiveWaterC
        if (water != null && water < 60.0) return

        val key = cellKey(rpm, frame.mapBar)
        synchronized(lock) {
            val infoWeight = computeInfoWeightLocked(
                fuel = frame.fuelState,
                rpm = rpm,
                mapBar = frame.mapBar,
                petrolMs = frame.petrolMs,
                wallMs = frame.wallMs,
                isSteady = isSteady,
            )

            when (frame.fuelState) {
                "GASOLINA" -> {
                    val gc = gasCells.getOrPut(key) { GasCell() }
                    gc.petrolMs.add(frame.petrolMs, infoWeight)
                    gc.rpm.add(rpm, infoWeight)
                    gc.mapBar.add(frame.mapBar, infoWeight)
                    frame.obdO2B1S1V?.let { gc.o2V.add(it, infoWeight) }
                    if (frame.wallMs > 0L) gc.lastWallMs = maxOf(gc.lastWallMs, frame.wallMs)
                    val fk = fineGasKey(rpm, frame.mapBar)
                    gasFineSamples.remove(fk)
                    gasFineSamples[fk] = FineGasSample(rpm, frame.mapBar, frame.petrolMs, key, frame.wallMs)
                    while (gasFineSamples.size > MAX_FINE_GAS_SAMPLES) {
                        val oldest = gasFineSamples.entries.firstOrNull()?.key ?: break
                        gasFineSamples.remove(oldest)
                    }
                }
                "GNV" -> {
                    if (regimeOrder.lastOrNull() != regimeId) regimeOrder.add(regimeId)
                    val rMap = gnvByRegime.getOrPut(regimeId) { LinkedHashMap() }
                    val nc = rMap.getOrPut(key) { GnvCell() }
                    nc.petrolMs.add(frame.petrolMs, infoWeight)
                    nc.rpm.add(rpm, infoWeight)
                    nc.mapBar.add(frame.mapBar, infoWeight)
                    nc.infoWeightSum += infoWeight
                    if (frame.wallMs > 0L) nc.lastWallMs = maxOf(nc.lastWallMs, frame.wallMs)
                    frame.gasMs?.let { if (it > 0.0) nc.gasMs.add(it, infoWeight) }
                    frame.obdO2B1S1V?.let { o2 ->
                        nc.realO2V.add(o2, infoWeight)
                        nc.o2Total++
                        if (o2 < 0.20) nc.o2Poor++ else if (o2 > 0.75) nc.o2Rich++
                    }
                    frame.obdStftPct?.let { nc.realStft.add(it, infoWeight) }
                    if (frame.obdO2B1S1V == null && virtualObd?.o2EstV != null) {
                        nc.virtualO2V.add(virtualObd.o2EstV, infoWeight)
                        virtualObd.confidence?.let { nc.virtualO2Conf.add(it, infoWeight) }
                    }

                    // Casamento 1:1 imediato no tick de GNV (envelope MAP ±0,03 bar, RPM ±150 rpm)!
                    val matched = findBestGasReferenceLocked(rpm, frame.mapBar)
                    if (matched != null) {
                        val gasKey = matched.gasKey
                        val gasCell = matched.gasCell
                        val refPetrolMs = matched.refPetrolMs
                        val pairFactor = frame.petrolMs / refPetrolMs
                        val rawDeltaPct = (pairFactor - 1.0) * 100.0
                        val q = scorePairQuality(
                            rpm = rpm,
                            mapBar = frame.mapBar,
                            rpmPerCycle = frame.rpmPerCycle,
                            gnvWallMs = frame.wallMs,
                            gnvPetrolMs = frame.petrolMs,
                            gasCell = gasCell,
                            gasKey = gasKey,
                            gnvCell = nc,
                            rawDeltaPct = rawDeltaPct,
                            o2RealV = frame.obdO2B1S1V,
                            stftPct = frame.obdStftPct,
                            virtualObd = virtualObd,
                            ltftPct = frame.obdLtftPct,
                            inStrictEnvelope = matched.inStrictEnvelope,
                        )
                        val pairWeight = infoWeight * (0.40 + 0.60 * q.overall)
                        nc.pairDeltaPct.add(rawDeltaPct, pairWeight)
                        nc.pairQuality.add(q.overall, infoWeight)
                        nc.qProximity.add(q.proximity, infoWeight)
                        nc.qRegime.add(q.regime, infoWeight)
                        nc.qStability.add(q.stability, infoWeight)
                        nc.qO2Agree.add(q.o2Agreement, infoWeight)
                        nc.qFreshness.add(q.freshness, infoWeight)
                        nc.pairCount += 1L

                        val stepPct = rawDeltaPct.coerceIn(-MAX_STEP_PCT, MAX_STEP_PCT)
                        val confPct = (q.overall * 100.0).roundToInt().coerceIn(0, 100)
                        lastLivePairJson = JSONObject()
                            .put("wallMs", frame.wallMs)
                            .put("rpm", rpm.roundToInt())
                            .put("mapBar", frame.mapBar)
                            .put("gnvPetrolMs", frame.petrolMs)
                            .put("gasRefPetrolMs", refPetrolMs)
                            .put("gasCellKey", gasKey)
                            .put("deltaRpm", matched.deltaRpm)
                            .put("deltaMapBar", matched.deltaMapBar)
                            .put("inStrictEnvelope", matched.inStrictEnvelope)
                            .put("envelopeRpmTol", ENVELOPE_RPM_TOL)
                            .put("envelopeMapTolBar", ENVELOPE_MAP_TOL_BAR)
                            .put("rawDeltaPct", rawDeltaPct)
                            .put("stepPct", stepPct)
                            .put("infoWeight", infoWeight)
                            .put("confidencePct", confPct)
                            .put("confidence", confidenceLabel(confPct))
                    }
                }
            }
        }
    }

    private fun confidenceLabel(pct: Int): String = when {
        pct >= 75 -> "ALTA"
        pct >= 50 -> "MEDIA"
        else -> "BAIXA"
    }

    private data class CellEval(
        val cellKey: String,
        val rpmBin: Int,
        val refPetrolMs: Double?,
        val gnvPetrolMs: Double?,
        val nGas: Long,
        val nGnv: Long,
        val pairCount: Long,
        val infoWeight: Double,
        val factor: Double?,
        val trimRatio: Double?,
        val rawDeltaPct: Double?,
        val stepPct: Double?,
        val remainingPct: Double?,
        val confidencePct: Int,
        val confidence: String,
        val qProximity: Double,
        val qRegime: Double,
        val qStability: Double,
        val qO2Agree: Double,
        val qFreshness: Double,
        val o2Confirmation: String,
        val sufficient: Boolean,
    )

    private fun evaluateRegimeCellsLocked(regimeId: String): List<CellEval> {
        val gnvMap = gnvByRegime[regimeId].orEmpty()
        val out = ArrayList<CellEval>()
        for ((key, nc) in gnvMap) {
            val rpmBin = key.substringBefore("|").toIntOrNull() ?: 0
            val mapBinBar = (key.substringAfter("|").toIntOrNull() ?: 0) / 100.0
            val nGnv = nc.petrolMs.rawCount
            val o2Conf = confirmO2Text(nc)

            // Caso 1: já tem pares casados 1:1 calculados ao vivo
            if (nc.pairCount > 0L && nc.pairDeltaPct.wSum > 0.0) {
                val gc = gasCells[key] ?: findBestGasReferenceLocked(
                    if (nc.rpm.rawCount > 0L) nc.rpm.mean else rpmBin.toDouble(),
                    if (nc.mapBar.rawCount > 0L) nc.mapBar.mean else mapBinBar,
                )?.gasCell
                val nGas = gc?.petrolMs?.rawCount ?: nc.pairCount
                val rawDeltaPct = nc.pairDeltaPct.mean
                val factor = 1.0 + rawDeltaPct / 100.0
                val trimRatio = if (factor > 0.1) 1.0 / factor else null
                val stepPct = rawDeltaPct.coerceIn(-MAX_STEP_PCT, MAX_STEP_PCT)
                val remainingPct = (((1.0 + rawDeltaPct / 100.0) / (1.0 + stepPct / 100.0)) - 1.0) * 100.0
                val confPct = (nc.pairQuality.mean * 100.0).roundToInt().coerceIn(5, 100)
                out.add(
                    CellEval(
                        cellKey = key,
                        rpmBin = rpmBin,
                        refPetrolMs = gc?.petrolMs?.mean ?: (nc.petrolMs.mean / factor.coerceAtLeast(0.1)),
                        gnvPetrolMs = nc.petrolMs.mean,
                        nGas = nGas,
                        nGnv = nGnv,
                        pairCount = nc.pairCount,
                        infoWeight = nc.infoWeightSum.coerceAtLeast(1.0),
                        factor = factor,
                        trimRatio = trimRatio,
                        rawDeltaPct = rawDeltaPct,
                        stepPct = stepPct,
                        remainingPct = remainingPct,
                        confidencePct = confPct,
                        confidence = confidenceLabel(confPct),
                        qProximity = nc.qProximity.mean,
                        qRegime = nc.qRegime.mean,
                        qStability = nc.qStability.mean,
                        qO2Agree = nc.qO2Agree.mean,
                        qFreshness = nc.qFreshness.mean,
                        o2Confirmation = o2Conf,
                        sufficient = true,
                    ),
                )
                continue
            }

            // Caso 2: GNV rodou antes da gasolina e gasolina chegou depois na mesma célula ou vizinha
            val gnvRpm = if (nc.rpm.rawCount > 0L) nc.rpm.mean else rpmBin.toDouble()
            val gnvMapBar = if (nc.mapBar.rawCount > 0L) nc.mapBar.mean else mapBinBar
            val matched = findBestGasReferenceLocked(gnvRpm, gnvMapBar)
            if (matched != null && nGnv > 0L && nc.petrolMs.mean > 0.2) {
                val gasKey = matched.gasKey
                val gc = matched.gasCell
                val refMean = matched.refPetrolMs
                val gnvMean = nc.petrolMs.mean
                val factor = gnvMean / refMean
                val trimRatio = refMean / gnvMean
                val rawDeltaPct = (factor - 1.0) * 100.0
                val stepPct = rawDeltaPct.coerceIn(-MAX_STEP_PCT, MAX_STEP_PCT)
                val remainingPct = (((1.0 + rawDeltaPct / 100.0) / (1.0 + stepPct / 100.0)) - 1.0) * 100.0
                val q = scorePairQuality(
                    rpm = gnvRpm,
                    mapBar = gnvMapBar,
                    rpmPerCycle = 0,
                    gnvWallMs = nc.lastWallMs,
                    gnvPetrolMs = gnvMean,
                    gasCell = gc,
                    gasKey = gasKey,
                    gnvCell = nc,
                    rawDeltaPct = rawDeltaPct,
                    o2RealV = nc.realO2V.mean.takeIf { nc.realO2V.rawCount > 0L },
                    stftPct = nc.realStft.mean.takeIf { nc.realStft.rawCount > 0L },
                    virtualObd = nc.virtualO2V.mean.takeIf { nc.virtualO2V.rawCount > 0L }?.let {
                        VirtualObdEstimate(o2EstV = it, confidence = nc.virtualO2Conf.mean.takeIf { c -> nc.virtualO2Conf.rawCount > 0L })
                    },
                    inStrictEnvelope = matched.inStrictEnvelope,
                )
                val confPct = (q.overall * 100.0).roundToInt().coerceIn(5, 100)
                out.add(
                    CellEval(
                        cellKey = key,
                        rpmBin = rpmBin,
                        refPetrolMs = refMean,
                        gnvPetrolMs = gnvMean,
                        nGas = gc.petrolMs.rawCount,
                        nGnv = nGnv,
                        pairCount = minOf(gc.petrolMs.rawCount, nGnv).coerceAtLeast(1L),
                        infoWeight = minOf(gc.petrolMs.wSum, nc.infoWeightSum).coerceAtLeast(0.5),
                        factor = factor,
                        trimRatio = trimRatio,
                        rawDeltaPct = rawDeltaPct,
                        stepPct = stepPct,
                        remainingPct = remainingPct,
                        confidencePct = confPct,
                        confidence = confidenceLabel(confPct),
                        qProximity = q.proximity,
                        qRegime = q.regime,
                        qStability = q.stability,
                        qO2Agree = q.o2Agreement,
                        qFreshness = q.freshness,
                        o2Confirmation = o2Conf,
                        sufficient = true,
                    ),
                )
                continue
            }

            // Sem referência de gasolina ainda nessa região (não inventa fator)
            out.add(
                CellEval(
                    cellKey = key,
                    rpmBin = rpmBin,
                    refPetrolMs = null,
                    gnvPetrolMs = nc.petrolMs.mean.takeIf { nGnv > 0L },
                    nGas = 0L,
                    nGnv = nGnv,
                    pairCount = 0L,
                    infoWeight = nc.infoWeightSum,
                    factor = null,
                    trimRatio = null,
                    rawDeltaPct = null,
                    stepPct = null,
                    remainingPct = null,
                    confidencePct = 0,
                    confidence = "SEM_PAR_GAS",
                    qProximity = 0.0,
                    qRegime = 0.0,
                    qStability = 0.0,
                    qO2Agree = 0.0,
                    qFreshness = 0.0,
                    o2Confirmation = o2Conf,
                    sufficient = false,
                ),
            )
        }
        return out
    }

    private fun confirmO2Text(nc: GnvCell): String {
        if (nc.o2Total >= 1L) {
            val poorPct = nc.o2Poor * 100.0 / nc.o2Total
            val richPct = nc.o2Rich * 100.0 / nc.o2Total
            val stftTxt = if (nc.realStft.rawCount >= 1L) String.format(Locale.US, ", STFT %+.1f%%", nc.realStft.mean) else ""
            return String.format(Locale.US, "OBD O2 %.2f V (pobre %.0f%%, rica %.0f%%%s)", nc.realO2V.mean, poorPct, richPct, stftTxt)
        }
        if (nc.virtualO2V.rawCount >= 1L) {
            val conf = if (nc.virtualO2Conf.rawCount > 0L) nc.virtualO2Conf.mean * 100.0 else 0.0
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
                "aguardando par na gasolina nesta condição rpm×MAP"
            } else {
                String.format(
                    Locale.US,
                    "passo %+.1f%% (erro %+.1f%%, restante %+.1f%%) · conf. %d%% (%s)",
                    agg.stepPct,
                    agg.rawDeltaPct,
                    agg.remainingPct,
                    agg.confidencePct,
                    agg.confidence,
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
                    .put("nEffective", agg.pairCount)
                    .put("pairCount", agg.pairCount)
                    .put("infoWeight", agg.infoWeight)
                    .put("confidencePct", agg.confidencePct)
                    .put("confidence", agg.confidence)
                    .put("confidenceFactors", agg.factorsJson)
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
                "aguardando par na gasolina nesta faixa de ms"
            } else {
                String.format(
                    Locale.US,
                    "passo %+.1f%% (erro %+.1f%%, restante %+.1f%%) · conf. %d%% (%s)",
                    agg.stepPct,
                    agg.rawDeltaPct,
                    agg.remainingPct,
                    agg.confidencePct,
                    agg.confidence,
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
                    .put("nEffective", agg.pairCount)
                    .put("pairCount", agg.pairCount)
                    .put("infoWeight", agg.infoWeight)
                    .put("confidencePct", agg.confidencePct)
                    .put("confidence", agg.confidence)
                    .put("confidenceFactors", agg.factorsJson)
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
            .put("noMinimumGate", true)
            .put("envelopeMapTolBar", ENVELOPE_MAP_TOL_BAR)
            .put("envelopeRpmTol", ENVELOPE_RPM_TOL)
            .put("regimeId", targetRegime)
            .put("maxStepPct", MAX_STEP_PCT)
            .put("targetRemainingPct", 0.0)
            .put("meanAbsErrorPct", meanAbsRawError ?: JSONObject.NULL)
            .put("meanAbsRemainingPct", meanAbsRemaining ?: JSONObject.NULL)
            .put("trendStatus", trendStatus)
            .put("regimeTrend", trendArr)
            .put("lastMatchedPair", lastLivePairJson ?: JSONObject.NULL)
            .put("mapCells", mapCellsArr)
            .put("curvePoints", curvePointsArr)
    }

    private data class BucketAgg(
        val nGas: Long,
        val nGnv: Long,
        val pairCount: Long,
        val infoWeight: Double,
        val rawDeltaPct: Double?,
        val stepPct: Double?,
        val remainingPct: Double?,
        val confidencePct: Int,
        val confidence: String,
        val factorsJson: JSONObject,
        val o2Conf: String,
        val sufficient: Boolean,
    )

    private fun aggregateBucket(list: List<CellEval>): BucketAgg {
        val totalGas = list.sumOf { it.nGas }
        val totalGnv = list.sumOf { it.nGnv }
        val totalPairs = list.sumOf { it.pairCount }
        val totalInfoW = list.sumOf { it.infoWeight }
        val valid = list.filter { it.sufficient && it.rawDeltaPct != null && it.pairCount > 0L }
        if (valid.isEmpty()) {
            return BucketAgg(
                nGas = totalGas,
                nGnv = totalGnv,
                pairCount = 0L,
                infoWeight = totalInfoW,
                rawDeltaPct = null,
                stepPct = null,
                remainingPct = null,
                confidencePct = 0,
                confidence = "SEM_PAR_GAS",
                factorsJson = JSONObject(),
                o2Conf = list.firstOrNull()?.o2Confirmation ?: "Só MP48 (sem O2)",
                sufficient = false,
            )
        }
        // Pondera por qualidade × peso de informação desduplicado (nunca por contagem bruta estacionária)
        val weights = valid.map { (it.infoWeight * (it.confidencePct / 100.0).coerceAtLeast(0.1)).coerceAtLeast(0.05) }
        val wSum = weights.sum()
        val rawMean = valid.indices.sumOf { valid[it].rawDeltaPct!! * weights[it] } / wSum
        val prox = valid.indices.sumOf { valid[it].qProximity * weights[it] } / wSum
        val reg = valid.indices.sumOf { valid[it].qRegime * weights[it] } / wSum
        val stab = valid.indices.sumOf { valid[it].qStability * weights[it] } / wSum
        val o2a = valid.indices.sumOf { valid[it].qO2Agree * weights[it] } / wSum
        val fresh = valid.indices.sumOf { valid[it].qFreshness * weights[it] } / wSum
        val confPct = ((0.28 * prox + 0.22 * reg + 0.20 * stab + 0.18 * o2a + 0.12 * fresh) * 100.0)
            .roundToInt().coerceIn(5, 100)

        val step = rawMean.coerceIn(-MAX_STEP_PCT, MAX_STEP_PCT)
        val rem = (((1.0 + rawMean / 100.0) / (1.0 + step / 100.0)) - 1.0) * 100.0
        val o2Best = list.firstOrNull { it.o2Confirmation.startsWith("OBD O2") }?.o2Confirmation
            ?: list.firstOrNull()?.o2Confirmation ?: "Só MP48 (sem O2)"

        val factorsJson = JSONObject()
            .put("proximityPct", (prox * 100.0).roundToInt())
            .put("regimePct", (reg * 100.0).roundToInt())
            .put("stabilityPct", (stab * 100.0).roundToInt())
            .put("o2AgreementPct", (o2a * 100.0).roundToInt())
            .put("freshnessPct", (fresh * 100.0).roundToInt())

        return BucketAgg(
            nGas = totalGas,
            nGnv = totalGnv,
            pairCount = totalPairs,
            infoWeight = totalInfoW,
            rawDeltaPct = rawMean,
            stepPct = step,
            remainingPct = rem,
            confidencePct = confPct,
            confidence = confidenceLabel(confPct),
            factorsJson = factorsJson,
            o2Conf = o2Best,
            sufficient = true,
        )
    }

    fun renderPatchMarkdown(report: JSONObject): String {
        val sb = StringBuilder()
        sb.append("# Patch de Equivalência (Pares Casados Sem Mínimos — Somente Sugestão)\n\n")
        sb.append("- Regime: `${report.optString("regimeId")}`\n")
        sb.append("- Limite por passo: ±${report.optDouble("maxStepPct", 5.0)}%\n")
        val rem = if (report.has("meanAbsRemainingPct") && !report.isNull("meanAbsRemainingPct")) {
            String.format(Locale.US, "%.2f%%", report.getDouble("meanAbsRemainingPct"))
        } else "—"
        sb.append("- Correção restante média (meta 0%): **$rem** · Tendência: **${report.optString("trendStatus")}**\n\n")

        fun appendTable(title: String, arr: JSONArray?, isMap: Boolean) {
            sb.append("## $title\n\n")
            if (arr == null || arr.length() == 0) {
                sb.append("Sem pares casados ainda.\n\n")
                return
            }
            sb.append("| Parâmetro | Atual | Sugerido | Passo | Restante | Pares (peso) | Confiança | Confirmação O2 |\n")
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
                val pairs = o.optLong("pairCount", o.optLong("nEffective", 0L))
                val iw = o.optDouble("infoWeight", pairs.toDouble())
                val confPct = o.optInt("confidencePct", 0)
                val confLbl = o.optString("confidence")
                val confTxt = if (confPct > 0) "$confPct% ($confLbl)" else confLbl
                val o2 = o.optString("o2Confirmation")
                sb.append(String.format(Locale.US, "| %s | %s | %s | %s | %s | %d (%.1f) | %s | %s |\n", param, cur, sug, step, rest, pairs, iw, confTxt, o2))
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
