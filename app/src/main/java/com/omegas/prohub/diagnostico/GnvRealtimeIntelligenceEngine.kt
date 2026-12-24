package com.omegas.prohub.diagnostico

import com.omegas.prohub.calibration.KMapPhysicalAxes
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Motor de inteligência GNV em tempo real — SOMENTE LEITURA.
 *
 * Regras embarcadas (Bloco 1 — 8.3.2):
 * 1. Pareamento 1:1 instantâneo GNV × gasolina no mesmo envelope (MAP ±0,03 bar, RPM ±150 rpm),
 *    com ou sem OBD e ZERO gates artificiais de tempo mínimo ou contagem mínima.
 * 2. Separação clara + guarda anti-dupla-correção entre Mapa K local (rpm × MAP) e
 *    Curva K global (MUL_ACT 0x0161 por T.inj ms).
 * 3. Detecção automática de degrau brusco no Mapa K (|K[c+1] - K[c]| > 8) com proposta de
 *    rampa suavizada célula por célula (somente sugestão).
 * 4. Alertas reais de pressão diferencial (Pdiff) e saturação física do tempo de gás (tg):
 *    - Pdiff > 2,50 bar em marcha lenta (nominal Landi Renzo 2,0 bar ± 3%; falha > 2,5 bar por 5 s).
 *    - Pdiff < 1,30 bar em carga (queda de pressão do redutor).
 *    - tg >= 22–24 ms (saturação física do bico/redutor — NÃO se resolve subindo K).
 * 5. Integração OBD com sonda lambda (O2) como sinal primário (ciclo 0,1–0,8 V; travada
 *    pobre < 0,20 V ou rica > 0,75 V) e STFT1/LTFT1 como sinal secundário.
 */
class GnvRealtimeIntelligenceEngine {

    companion object {
        const val SCHEMA = "omegas-gnv-intelligence-832-v1"

        // Requisito 1: envelope estrito 1:1 sem gates mínimos
        const val ENVELOPE_MAP_TOL_BAR = 0.03
        const val ENVELOPE_RPM_TOL = 150.0
        const val MIN_SAMPLES_GATE = 0
        const val MIN_TIME_GATE_MS = 0L
        const val MAX_STEP_PCT = 5.0

        private const val FINE_RPM_STEP = 50
        private const val FINE_MAP_STEP_BAR = 0.01
        private const val MAX_FINE_GAS_BUCKETS = 600
        private const val MAX_FINE_GNV_BUCKETS = 300
        private const val MAX_ACTIVE_PAIRS = 120

        // Requisito 2: separação Mapa K local vs Curva K global (MUL_ACT 0x0161)
        const val MAP_K_BASE_REF = 160.0
        const val LOCAL_OFFSET_WARN_PCT = 4.5
        const val LOCAL_OFFSET_WARN_PTS = 8.0
        const val GLOBAL_CURVE_OFFSET_WARN = 0.04
        private const val RECENT_MAP_EDIT_PTS = 3
        private const val RECENT_CURVE_EDIT_DELTA = 0.02
        private const val MAX_RECENT_EDITS = 40

        // Requisito 3: degrau brusco no Mapa K
        const val K_STEP_THRESHOLD = 8
        private const val K_MIN_VAL = 50
        private const val K_MAX_VAL = 250
        private const val MAX_SMOOTH_ITERATIONS = 60

        // Requisito 4: pressão diferencial (Pdiff) e saturação física (tg)
        const val PDIFF_NOMINAL_BAR = 2.00
        const val PDIFF_NOMINAL_TOL_PCT = 3.0
        const val PDIFF_HIGH_IDLE_BAR = 2.50
        const val PDIFF_HIGH_CONFIRM_MS = 5_000L
        const val PDIFF_LOW_LOAD_BAR = 1.30
        const val GAS_SATURATION_WARN_MS = 22.0
        const val GAS_SATURATION_CRIT_MS = 24.0

        // Requisito 5: OBD (O2 primário, STFT1/LTFT1 secundário)
        const val O2_CYCLE_MIN_V = 0.10
        const val O2_CYCLE_MAX_V = 0.80
        const val O2_POOR_STUCK_V = 0.20
        const val O2_RICH_STUCK_V = 0.75
        private const val O2_WINDOW_MS = 3_000L
    }

    private data class FineSample(
        val rpm: Double,
        val mapBar: Double,
        val petrolMs: Double,
        val gasMs: Double?,
        val pressureDiffBar: Double,
        val rpmPerCycle: Int,
        val o2V: Double?,
        val stftPct: Double?,
        val ltftPct: Double?,
        val tsMs: Long,
        val wallMs: Long,
    )

    private data class MatchedPairRecord(
        val pairKey: String,
        val wallMs: Long,
        val rpm: Int,
        val mapBar: Double,
        val gasRefRpm: Int,
        val gasRefMapBar: Double,
        val deltaRpm: Double,
        val deltaMapBar: Double,
        val gnvPetrolMs: Double,
        val gasRefPetrolMs: Double,
        val rawDeltaPct: Double,
        val stepPct: Double,
        val confidencePct: Int,
        val confidenceLabel: String,
        val proximityPct: Int,
        val regimePct: Int,
        val obdAgreePct: Int,
        val freshnessPct: Int,
        val pressureCleanPct: Int,
        val obdUsed: Boolean,
        val obdSummary: String,
        val blockedByPhysicalLimit: Boolean,
        val physicalLimitNote: String?,
        val matchedOrder: String,
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("pairKey", pairKey)
            .put("wallMs", wallMs)
            .put("rpm", rpm)
            .put("mapBar", mapBar)
            .put("gasRefRpm", gasRefRpm)
            .put("gasRefMapBar", gasRefMapBar)
            .put("deltaRpm", deltaRpm)
            .put("deltaMapBar", deltaMapBar)
            .put("gnvPetrolMs", gnvPetrolMs)
            .put("gasRefPetrolMs", gasRefPetrolMs)
            .put("rawDeltaPct", rawDeltaPct)
            .put("stepPct", stepPct)
            .put("confidencePct", confidencePct)
            .put("confidence", confidenceLabel)
            .put("obdUsed", obdUsed)
            .put("obdSummary", obdSummary)
            .put("matchedOrder", matchedOrder)
            .put("blockedByPhysicalLimit", blockedByPhysicalLimit)
            .put("physicalLimitNote", physicalLimitNote ?: JSONObject.NULL)
            .put("zeroGates", true)
            .put(
                "confidenceFactors",
                JSONObject()
                    .put("proximityPct", proximityPct)
                    .put("regimePct", regimePct)
                    .put("obdAgreementPct", obdAgreePct)
                    .put("freshnessPct", freshnessPct)
                    .put("pressureCleanPct", pressureCleanPct),
            )
            .put("readOnly", true)
    }

    private data class RecentMapEdit(
        val row: Int,
        val col: Int,
        val rpmBin: Int,
        val oldK: Int,
        val newK: Int,
        val wallMs: Long,
    )

    private data class RecentCurveEdit(
        val pointIndex: Int,
        val petrolMs: Double,
        val oldFactor: Double,
        val newFactor: Double,
        val wallMs: Long,
    )

    private data class PhysicalAlertRecord(
        val code: String,
        val severity: String,
        val title: String,
        val message: String,
        val value: Double,
        val threshold: Double,
        val unit: String,
        val durationMs: Long,
        val confirmed5s: Boolean,
        val physicalLimit: Boolean,
        val doNotRaiseK: Boolean,
        val activeNow: Boolean,
        var count: Long = 1L,
        var peakValue: Double = value,
        val firstWallMs: Long,
        var lastWallMs: Long = firstWallMs,
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("code", code)
            .put("severity", severity)
            .put("title", title)
            .put("message", message)
            .put("value", value)
            .put("peakValue", peakValue)
            .put("threshold", threshold)
            .put("unit", unit)
            .put("durationMs", durationMs)
            .put("confirmed5s", confirmed5s)
            .put("physicalLimit", physicalLimit)
            .put("doNotRaiseK", doNotRaiseK)
            .put("activeNow", activeNow)
            .put("count", count)
            .put("firstWallMs", firstWallMs)
            .put("lastWallMs", lastWallMs)
            .put("readOnly", true)
    }

    private data class ObdMixtureAssessment(
        val connected: Boolean,
        val source: String,
        val o2PrimaryState: String,
        val o2PrimaryLabel: String,
        val o2LatestV: Double?,
        val o2MinV: Double?,
        val o2MaxV: Double?,
        val o2WindowCount: Int,
        val stft1Pct: Double?,
        val ltft1Pct: Double?,
        val trimSumPct: Double?,
        val trimSecondaryState: String,
        val trimSecondaryLabel: String,
        val agreementStatus: String,
        val summary: String,
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("connected", connected)
            .put("source", source)
            .put("primarySignal", "O2_B1S1")
            .put("secondarySignal", "STFT1_LTFT1")
            .put("o2PrimaryState", o2PrimaryState)
            .put("o2PrimaryLabel", o2PrimaryLabel)
            .put("o2LatestV", o2LatestV ?: JSONObject.NULL)
            .put("o2MinV", o2MinV ?: JSONObject.NULL)
            .put("o2MaxV", o2MaxV ?: JSONObject.NULL)
            .put("o2WindowCount", o2WindowCount)
            .put("o2CycleRangeV", JSONArray().put(O2_CYCLE_MIN_V).put(O2_CYCLE_MAX_V))
            .put("o2PoorThresholdV", O2_POOR_STUCK_V)
            .put("o2RichThresholdV", O2_RICH_STUCK_V)
            .put("stft1Pct", stft1Pct ?: JSONObject.NULL)
            .put("ltft1Pct", ltft1Pct ?: JSONObject.NULL)
            .put("trimSumPct", trimSumPct ?: JSONObject.NULL)
            .put("trimSecondaryState", trimSecondaryState)
            .put("trimSecondaryLabel", trimSecondaryLabel)
            .put("agreementStatus", agreementStatus)
            .put("summary", summary)
            .put("readOnly", true)
    }

    private val lock = Any()

    // Requisito 1: caches finos para pareamento instantâneo (independente da ordem combustível)
    private val gasBuckets = LinkedHashMap<String, FineSample>()
    private val gnvBuckets = LinkedHashMap<String, FineSample>()
    private val activePairs = LinkedHashMap<String, MatchedPairRecord>()
    private var lastMatchedPair: MatchedPairRecord? = null
    private var totalMatchedPairs: Long = 0L

    // Requisito 2: histórico de leituras para detectar ajustes recentes em cada camada
    private var prevKMapGrid: Array<IntArray>? = null
    private var prevKCurveFactors: DoubleArray? = null
    private val recentMapEdits = ArrayDeque<RecentMapEdit>()
    private val recentCurveEdits = ArrayDeque<RecentCurveEdit>()

    // Requisito 4: estado de alertas físicos e temporizador de alta pressão na lenta (5 s)
    private var highIdleStartTsMs: Long? = null
    private var lastHighIdleDurationMs: Long = 0L
    private val activeAlerts = LinkedHashMap<String, PhysicalAlertRecord>()
    private val recentAlerts = LinkedHashMap<String, PhysicalAlertRecord>()
    private var lastPressureDiffBar: Double? = null
    private var lastGasMs: Double? = null
    private var lastFrameFuelState: String = "DESCONHECIDO"

    // Requisito 5: janela móvel de 3 s da sonda lambda e último assessment OBD
    private val o2Window = ArrayDeque<Pair<Long, Double>>()
    private var lastObdAssessment = ObdMixtureAssessment(
        connected = false,
        source = "MP48_ONLY",
        o2PrimaryState = "INDISPONIVEL",
        o2PrimaryLabel = "Sem leitura OBD",
        o2LatestV = null,
        o2MinV = null,
        o2MaxV = null,
        o2WindowCount = 0,
        stft1Pct = null,
        ltft1Pct = null,
        trimSumPct = null,
        trimSecondaryState = "INDISPONIVEL",
        trimSecondaryLabel = "Trims indisponíveis",
        agreementStatus = "SEM_OBD",
        summary = "Funcionando só com a central MP48 (OBD desconectado).",
    )

    private fun fineKey(rpm: Double, mapBar: Double): String {
        val r = (rpm / FINE_RPM_STEP).toInt().coerceAtLeast(0)
        val m = floor(mapBar / FINE_MAP_STEP_BAR).toInt().coerceAtLeast(0)
        return "$r|$m"
    }

    private fun putBounded(map: LinkedHashMap<String, FineSample>, key: String, sample: FineSample, maxSize: Int) {
        map.remove(key)
        map[key] = sample
        while (map.size > maxSize) {
            val firstKey = map.entries.firstOrNull()?.key ?: break
            map.remove(firstKey)
        }
    }

    fun onKMapUpdated(grid: Array<IntArray>, rpmBins: IntArray, wallMs: Long = System.currentTimeMillis()) {
        val copy = Array(grid.size) { r -> grid[r].copyOf() }
        synchronized(lock) {
            val prev = prevKMapGrid
            if (prev != null && prev.size == copy.size) {
                for (r in copy.indices) {
                    val prevRow = prev[r]
                    val curRow = copy[r]
                    if (prevRow.size != curRow.size) continue
                    for (c in curRow.indices) {
                        val delta = curRow[c] - prevRow[c]
                        if (abs(delta) >= RECENT_MAP_EDIT_PTS) {
                            val rpmBin = rpmBins.getOrNull(c) ?: (500 + c * 400)
                            recentMapEdits.addLast(RecentMapEdit(r, c, rpmBin, prevRow[c], curRow[c], wallMs))
                            while (recentMapEdits.size > MAX_RECENT_EDITS) recentMapEdits.removeFirst()
                        }
                    }
                }
            }
            prevKMapGrid = copy
        }
    }

    fun onKCurveUpdated(factors: DoubleArray, petrolAxis: DoubleArray, wallMs: Long = System.currentTimeMillis()) {
        val copy = factors.copyOf()
        synchronized(lock) {
            val prev = prevKCurveFactors
            if (prev != null && prev.size == copy.size) {
                for (i in copy.indices) {
                    if (abs(copy[i] - prev[i]) >= RECENT_CURVE_EDIT_DELTA) {
                        val ms = petrolAxis.getOrNull(i) ?: (1.5 + i * 0.5)
                        recentCurveEdits.addLast(RecentCurveEdit(i, ms, prev[i], copy[i], wallMs))
                        while (recentCurveEdits.size > MAX_RECENT_EDITS) recentCurveEdits.removeFirst()
                    }
                }
            }
            prevKCurveFactors = copy
        }
    }

    fun observeFrame(frame: DiagnosticoFrame, ecuParams: EcuReadOnlyParams = EcuReadOnlyParams()) {
        val tsMs = frame.elapsedMs.takeIf { it > 0L } ?: frame.wallMs
        synchronized(lock) {
            // Requisito 5: atualiza avaliação OBD mesmo se frame vier só do OBD
            updateObdLocked(frame, tsMs)

            if (!frame.hasMp48) return
            lastFrameFuelState = frame.fuelState
            lastPressureDiffBar = frame.pressureDiffBar.takeIf { it > 0.0 }
            lastGasMs = frame.gasMs?.takeIf { it > 0.0 }

            // Requisito 4: verifica alertas de Pdiff e saturação de tg ANTES do pareamento
            evaluatePhysicalAlertsLocked(frame, tsMs)

            // Requisito 1: valida quadro limpo e faz pareamento 1:1 instantâneo
            val rpm = frame.rpm.toDouble()
            if (rpm < 500.0 || frame.mapBar <= 0.12 || frame.petrolMs < 0.4) return
            val water = frame.effectiveWaterC
            if (water != null && water < 60.0) return
            val transMax = maxOf(150.0, 0.10 * rpm)
            if (abs(frame.rpmPerCycle.toDouble()) > transMax) return

            val sample = FineSample(
                rpm = rpm,
                mapBar = frame.mapBar,
                petrolMs = frame.petrolMs,
                gasMs = frame.gasMs,
                pressureDiffBar = frame.pressureDiffBar,
                rpmPerCycle = frame.rpmPerCycle,
                o2V = frame.obdO2B1S1V,
                stftPct = frame.obdStftPct,
                ltftPct = frame.obdLtftPct,
                tsMs = tsMs,
                wallMs = frame.wallMs,
            )
            val key = fineKey(rpm, frame.mapBar)
            when (frame.fuelState) {
                "GASOLINA" -> {
                    putBounded(gasBuckets, key, sample, MAX_FINE_GAS_BUCKETS)
                    val gnvMatch = findClosestInEnvelopeLocked(sample, gnvBuckets)
                    if (gnvMatch != null) {
                        recordMatchedPairLocked(
                            gasSample = sample,
                            gnvSample = gnvMatch,
                            ecuParams = ecuParams,
                            matchedOrder = "GNV_DEPOIS_GASOLINA",
                            pairWallMs = frame.wallMs,
                        )
                    }
                }
                "GNV" -> {
                    putBounded(gnvBuckets, key, sample, MAX_FINE_GNV_BUCKETS)
                    val gasMatch = findClosestInEnvelopeLocked(sample, gasBuckets)
                    if (gasMatch != null) {
                        recordMatchedPairLocked(
                            gasSample = gasMatch,
                            gnvSample = sample,
                            ecuParams = ecuParams,
                            matchedOrder = "GASOLINA_DEPOIS_GNV",
                            pairWallMs = frame.wallMs,
                        )
                    }
                }
            }
        }
    }

    private fun updateObdLocked(frame: DiagnosticoFrame, tsMs: Long) {
        val o2 = frame.obdO2B1S1V?.takeIf { it.isFinite() }
        if (o2 != null) {
            o2Window.addLast(tsMs to o2)
        }
        while (o2Window.isNotEmpty() && tsMs - o2Window.first().first > O2_WINDOW_MS) {
            o2Window.removeFirst()
        }

        val stft = frame.obdStftPct?.takeIf { it.isFinite() }
        val ltft = frame.obdLtftPct?.takeIf { it.isFinite() }
        val trimSum = when {
            stft != null && ltft != null -> stft + ltft
            stft != null -> stft
            ltft != null -> ltft
            else -> null
        }

        val hasAnyObd = frame.obdConnected || o2 != null || stft != null || ltft != null
        if (!hasAnyObd) {
            lastObdAssessment = ObdMixtureAssessment(
                connected = false,
                source = "MP48_ONLY",
                o2PrimaryState = "INDISPONIVEL",
                o2PrimaryLabel = "Sem leitura OBD",
                o2LatestV = null,
                o2MinV = null,
                o2MaxV = null,
                o2WindowCount = 0,
                stft1Pct = null,
                ltft1Pct = null,
                trimSumPct = null,
                trimSecondaryState = "INDISPONIVEL",
                trimSecondaryLabel = "Trims indisponíveis",
                agreementStatus = "SEM_OBD",
                summary = "Funcionando só com a central MP48 (OBD desconectado).",
            )
            return
        }

        val values = o2Window.map { it.second }
        val o2Min = values.minOrNull()
        val o2Max = values.maxOrNull()
        val oscillating = values.size >= 3 && o2Min != null && o2Max != null &&
            o2Min <= 0.35 && o2Max >= 0.60
        val poorRatio = if (values.isNotEmpty()) values.count { it < O2_POOR_STUCK_V }.toDouble() / values.size else 0.0
        val richRatio = if (values.isNotEmpty()) values.count { it > O2_RICH_STUCK_V }.toDouble() / values.size else 0.0

        val (o2State, o2Label) = when {
            o2 == null && values.isEmpty() -> "INDISPONIVEL" to "Sem sonda O2"
            oscillating -> "CICLANDO_NORMAL" to "OK (ciclando 0,1–0,8 V)"
            (o2 != null && o2 < O2_POOR_STUCK_V) || (values.isNotEmpty() && poorRatio >= 0.80) ->
                "TRAVADA_POBRE" to "Travada pobre (< 0,20 V)"
            (o2 != null && o2 > O2_RICH_STUCK_V) || (values.isNotEmpty() && richRatio >= 0.80) ->
                "TRAVADA_RICA" to "Travada rica (> 0,75 V)"
            else -> "INTERMEDIARIA" to "Intermediária (0,20–0,75 V)"
        }

        val (trimState, trimLabel) = when {
            stft == null && ltft == null -> "INDISPONIVEL" to "Sem trims"
            (stft != null && stft > 5.0) || (trimSum != null && trimSum > 8.0) ->
                "COMPENSANDO_POBRE" to "Compensando pobre (+)"
            (stft != null && stft < -5.0) || (trimSum != null && trimSum < -8.0) ->
                "COMPENSANDO_RICA" to "Compensando rica (-)"
            else -> "TRIM_ESTAVEL" to "Trims estáveis"
        }

        val agreement = when {
            o2State == "INDISPONIVEL" -> if (trimState == "INDISPONIVEL") "SEM_SINAIS" else "SO_TRIMS_SECUNDARIO"
            trimState == "INDISPONIVEL" -> "SO_O2_PRIMARIO"
            o2State == "TRAVADA_POBRE" && trimState == "COMPENSANDO_POBRE" -> "CONFIRMADO_POBRE"
            o2State == "TRAVADA_RICA" && trimState == "COMPENSANDO_RICA" -> "CONFIRMADO_RICA"
            o2State == "TRAVADA_POBRE" && trimState == "COMPENSANDO_RICA" -> "DIVERGENTE"
            o2State == "TRAVADA_RICA" && trimState == "COMPENSANDO_POBRE" -> "DIVERGENTE"
            o2State == "CICLANDO_NORMAL" && trimState == "TRIM_ESTAVEL" -> "CONFIRMADO_OK"
            o2State == "CICLANDO_NORMAL" && trimState != "TRIM_ESTAVEL" -> "COMPENSANDO_EM_MALHA_FECHADA"
            else -> "PARCIAL"
        }

        val summary = buildString {
            append("O2 (primário): ").append(o2Label)
            o2?.let { append(String.format(Locale.US, " [%.2f V]", it)) }
            if (stft != null || ltft != null) {
                append(" · Trims (secundário): ")
                val parts = ArrayList<String>()
                stft?.let { parts.add(String.format(Locale.US, "STFT1 %+.1f%%", it)) }
                ltft?.let { parts.add(String.format(Locale.US, "LTFT1 %+.1f%%", it)) }
                append(parts.joinToString(", "))
                append(" (").append(trimLabel).append(')')
            }
        }

        lastObdAssessment = ObdMixtureAssessment(
            connected = true,
            source = "MP48_PLUS_OBD",
            o2PrimaryState = o2State,
            o2PrimaryLabel = o2Label,
            o2LatestV = o2 ?: values.lastOrNull(),
            o2MinV = o2Min,
            o2MaxV = o2Max,
            o2WindowCount = values.size,
            stft1Pct = stft,
            ltft1Pct = ltft,
            trimSumPct = trimSum,
            trimSecondaryState = trimState,
            trimSecondaryLabel = trimLabel,
            agreementStatus = agreement,
            summary = summary,
        )
    }

    private fun evaluatePhysicalAlertsLocked(frame: DiagnosticoFrame, tsMs: Long) {
        activeAlerts.clear()
        // Marca todos os recentes como inativos neste quadro antes de reavaliar
        for ((k, rec) in recentAlerts) {
            recentAlerts[k] = rec.copy(activeNow = false)
        }

        if (frame.fuelState != "GNV") {
            highIdleStartTsMs = null
            lastHighIdleDurationMs = 0L
            return
        }

        val pDiff = frame.pressureDiffBar
        val isIdle = frame.rpm in 450..1200 && frame.mapBar in 0.12..0.48
        val isUnderLoad = frame.mapBar >= 0.55 ||
            frame.rpm >= 1800 ||
            (frame.obdLoadPct != null && frame.obdLoadPct >= 50.0) ||
            frame.petrolMs >= 5.5

        // 4a. Pdiff > 2,50 bar em marcha lenta (referência Landi Renzo: nominal 2,0 bar ± 3%, erro > 2,5 bar por 5 s)
        if (isIdle && pDiff > PDIFF_HIGH_IDLE_BAR) {
            val started = highIdleStartTsMs ?: tsMs.also { highIdleStartTsMs = it }
            val durationMs = (tsMs - started).coerceAtLeast(0L)
            lastHighIdleDurationMs = durationMs
            val confirmed = durationMs >= PDIFF_HIGH_CONFIRM_MS
            val code = if (confirmed) "PDIFF_ALTA_MARCHA_LENTA" else "PDIFF_ALTA_MARCHA_LENTA_OBSERVANDO"
            val sev = if (confirmed) "CRITICO" else "AVISO"
            val title = if (confirmed) {
                "Pressão alta na marcha lenta (> 2,50 bar por 5 s)"
            } else {
                "Pressão acima do normal na lenta (observando até 5 s)"
            }
            val msg = String.format(
                Locale.US,
                "Pdiff em %.2f bar na lenta por %.1f s. Referência Landi Renzo: nominal %.2f bar ± %.0f%%; erro de alta pressão > %.2f bar por 5 s. Verifique regulador do redutor ou mangueira MAP antes de mexer no K.",
                pDiff,
                durationMs / 1000.0,
                PDIFF_NOMINAL_BAR,
                PDIFF_NOMINAL_TOL_PCT,
                PDIFF_HIGH_IDLE_BAR,
            )
            registerAlertLocked(
                PhysicalAlertRecord(
                    code = code,
                    severity = sev,
                    title = title,
                    message = msg,
                    value = pDiff,
                    threshold = PDIFF_HIGH_IDLE_BAR,
                    unit = "bar",
                    durationMs = durationMs,
                    confirmed5s = confirmed,
                    physicalLimit = true,
                    doNotRaiseK = false,
                    activeNow = true,
                    firstWallMs = frame.wallMs,
                ),
            )
        } else {
            highIdleStartTsMs = null
            lastHighIdleDurationMs = 0L
        }

        // 4b. Pdiff < 1,30 bar em carga (queda de pressão do redutor)
        if (isUnderLoad && pDiff > 0.05 && pDiff < PDIFF_LOW_LOAD_BAR) {
            val msg = String.format(
                Locale.US,
                "Pressão diferencial caiu para %.2f bar em carga (limite %.2f bar, nominal %.2f bar ± %.0f%%). Limite físico do redutor/filtro/cilindro — NÃO se resolve subindo K.",
                pDiff,
                PDIFF_LOW_LOAD_BAR,
                PDIFF_NOMINAL_BAR,
                PDIFF_NOMINAL_TOL_PCT,
            )
            registerAlertLocked(
                PhysicalAlertRecord(
                    code = "PDIFF_BAIXA_CARGA_REDUTOR",
                    severity = "CRITICO",
                    title = "Queda de pressão do redutor em carga",
                    message = msg,
                    value = pDiff,
                    threshold = PDIFF_LOW_LOAD_BAR,
                    unit = "bar",
                    durationMs = 0L,
                    confirmed5s = true,
                    physicalLimit = true,
                    doNotRaiseK = true,
                    activeNow = true,
                    firstWallMs = frame.wallMs,
                ),
            )
        }

        // 4c. Tempo de injeção de gás (tg) encostando em saturação (>= 22–24 ms)
        val tg = frame.gasMs
        if (tg != null && tg.isFinite() && tg >= GAS_SATURATION_WARN_MS) {
            val critical = tg >= GAS_SATURATION_CRIT_MS
            val thr = if (critical) GAS_SATURATION_CRIT_MS else GAS_SATURATION_WARN_MS
            val msg = String.format(
                Locale.US,
                "Tempo de gás (tg) em %.2f ms (faixa de saturação %.0f–%.0f ms). Limite físico do bico/redutor — NÃO se resolve subindo K; revise bicos, pressão do redutor ou diâmetro dos furos.",
                tg,
                GAS_SATURATION_WARN_MS,
                GAS_SATURATION_CRIT_MS,
            )
            registerAlertLocked(
                PhysicalAlertRecord(
                    code = "SATURACAO_TEMPO_GAS_BICO",
                    severity = if (critical) "CRITICO" else "ALTO",
                    title = if (critical) "Bicos GNV saturados (tg ≥ 24 ms)" else "Bicos GNV perto da saturação (tg ≥ 22 ms)",
                    message = msg,
                    value = tg,
                    threshold = thr,
                    unit = "ms",
                    durationMs = 0L,
                    confirmed5s = critical,
                    physicalLimit = true,
                    doNotRaiseK = true,
                    activeNow = true,
                    firstWallMs = frame.wallMs,
                ),
            )
        }
    }

    private fun registerAlertLocked(alert: PhysicalAlertRecord) {
        activeAlerts[alert.code] = alert
        val existing = recentAlerts[alert.code]
        if (existing == null) {
            recentAlerts[alert.code] = alert
        } else {
            val newPeak = when (alert.code) {
                "PDIFF_BAIXA_CARGA_REDUTOR" -> minOf(existing.peakValue, alert.value)
                else -> maxOf(existing.peakValue, alert.value)
            }
            recentAlerts[alert.code] = alert.copy(
                count = existing.count + 1L,
                peakValue = newPeak,
                durationMs = maxOf(existing.durationMs, alert.durationMs),
                confirmed5s = existing.confirmed5s || alert.confirmed5s,
                firstWallMs = existing.firstWallMs,
                lastWallMs = alert.firstWallMs,
                activeNow = true,
            )
        }
    }

    private fun findClosestInEnvelopeLocked(target: FineSample, pool: Map<String, FineSample>): FineSample? {
        val rIdx = (target.rpm / FINE_RPM_STEP).toInt().coerceAtLeast(0)
        val mIdx = floor(target.mapBar / FINE_MAP_STEP_BAR).toInt().coerceAtLeast(0)
        val rSpan = (ENVELOPE_RPM_TOL / FINE_RPM_STEP).toInt() + 1
        val mSpan = (ENVELOPE_MAP_TOL_BAR / FINE_MAP_STEP_BAR).toInt() + 1

        var best: FineSample? = null
        var bestDist = Double.MAX_VALUE
        for (dr in -rSpan..rSpan) {
            for (dm in -mSpan..mSpan) {
                val cand = pool["${rIdx + dr}|${mIdx + dm}"] ?: continue
                val dRpm = abs(target.rpm - cand.rpm)
                val dMap = abs(target.mapBar - cand.mapBar)
                if (dRpm > ENVELOPE_RPM_TOL + 1e-9 || dMap > ENVELOPE_MAP_TOL_BAR + 1e-9) continue
                val normDist = hypot(dRpm / ENVELOPE_RPM_TOL, dMap / ENVELOPE_MAP_TOL_BAR)
                if (normDist < bestDist) {
                    bestDist = normDist
                    best = cand
                }
            }
        }
        return best
    }

    private fun recordMatchedPairLocked(
        gasSample: FineSample,
        gnvSample: FineSample,
        ecuParams: EcuReadOnlyParams,
        matchedOrder: String,
        pairWallMs: Long,
    ) {
        if (gasSample.petrolMs <= 0.2 || gnvSample.petrolMs <= 0.2) return
        val deltaRpm = abs(gnvSample.rpm - gasSample.rpm)
        val deltaMapBar = abs(gnvSample.mapBar - gasSample.mapBar)
        val normDist = hypot(deltaRpm / ENVELOPE_RPM_TOL, deltaMapBar / ENVELOPE_MAP_TOL_BAR)
        val proximity = exp(-0.9 * normDist).coerceIn(0.25, 1.0)

        val steadyTol = maxOf(25.0, 0.02 * gnvSample.rpm)
        val transMax = maxOf(150.0, 0.10 * gnvSample.rpm)
        val maxAbsDrop = maxOf(abs(gnvSample.rpmPerCycle.toDouble()), abs(gasSample.rpmPerCycle.toDouble()))
        val regime = if (maxAbsDrop <= steadyTol) {
            1.0
        } else {
            val frac = ((maxAbsDrop - steadyTol) / (transMax - steadyTol).coerceAtLeast(1.0)).coerceIn(0.0, 1.0)
            (1.0 - 0.70 * frac).coerceIn(0.30, 1.0)
        }

        val rawDeltaPct = ((gnvSample.petrolMs / gasSample.petrolMs) - 1.0) * 100.0
        val stepPct = rawDeltaPct.coerceIn(-MAX_STEP_PCT, MAX_STEP_PCT)

        val o2 = gnvSample.o2V
        val stft = gnvSample.stftPct
        val ltft = gnvSample.ltftPct
        val obdUsed = o2 != null || stft != null || ltft != null
        val obdAgree = if (!obdUsed) {
            0.62 // Sem OBD: nunca bloqueia e não infla artificialmente
        } else {
            val primaryLean = o2 != null && o2 < O2_POOR_STUCK_V
            val primaryRich = o2 != null && o2 > O2_RICH_STUCK_V
            val secLean = (stft != null && stft > 3.0) || (ltft != null && ltft > 5.0)
            val secRich = (stft != null && stft < -3.0) || (ltft != null && ltft < -5.0)
            when {
                rawDeltaPct > 1.2 && primaryLean && secLean -> 1.00
                rawDeltaPct < -1.2 && primaryRich && secRich -> 1.00
                rawDeltaPct > 1.2 && primaryLean -> 0.90
                rawDeltaPct < -1.2 && primaryRich -> 0.90
                rawDeltaPct > 2.0 && primaryRich && (stft == null || stft < -2.0) -> 0.15
                rawDeltaPct < -2.0 && primaryLean && (stft == null || stft > 2.0) -> 0.15
                abs(rawDeltaPct) <= 1.2 && !primaryLean && !primaryRich -> 0.92
                o2 == null && rawDeltaPct > 1.2 && secLean -> 0.80
                o2 == null && rawDeltaPct < -1.2 && secRich -> 0.80
                else -> 0.68
            }
        }

        val dtHours = abs(gnvSample.tsMs - gasSample.tsMs).toDouble() / 3_600_000.0
        val freshness = (1.0 / (1.0 + dtHours / 24.0)).coerceIn(0.35, 1.0)

        val doNotRaiseNow = activeAlerts.values.any { it.doNotRaiseK }
        val pressureClean = if (activeAlerts.values.any { it.physicalLimit }) 0.35 else 1.0

        val overall = (0.30 * proximity + 0.22 * regime + 0.20 * obdAgree + 0.14 * freshness + 0.14 * pressureClean)
            .coerceIn(0.05, 1.0)
        val confPct = (overall * 100.0).roundToInt().coerceIn(5, 100)
        val confLabel = when {
            confPct >= 75 -> "ALTA"
            confPct >= 50 -> "MEDIA"
            else -> "BAIXA"
        }

        val blocked = doNotRaiseNow && stepPct > 0.0
        val limitNote = if (blocked) {
            "Limite físico (redutor/bico) — NÃO se resolve subindo K"
        } else null

        val rpmBins = ecuParams.rpmBins ?: KMapPhysicalAxes.rpmBins()
        val petrolBins = ecuParams.petrolBins ?: KMapPhysicalAxes.petrolBins()
        val col = rpmBins.indices.minByOrNull { abs(rpmBins[it] - gnvSample.rpm) } ?: 0
        val row = petrolBins.indices.minByOrNull { abs(petrolBins[it] - gasSample.petrolMs) } ?: 0
        val pairKey = "${rpmBins[col]}|${String.format(Locale.US, "%.1f", petrolBins[row])}"

        val rec = MatchedPairRecord(
            pairKey = pairKey,
            wallMs = pairWallMs,
            rpm = gnvSample.rpm.roundToInt(),
            mapBar = gnvSample.mapBar,
            gasRefRpm = gasSample.rpm.roundToInt(),
            gasRefMapBar = gasSample.mapBar,
            deltaRpm = deltaRpm,
            deltaMapBar = deltaMapBar,
            gnvPetrolMs = gnvSample.petrolMs,
            gasRefPetrolMs = gasSample.petrolMs,
            rawDeltaPct = rawDeltaPct,
            stepPct = stepPct,
            confidencePct = confPct,
            confidenceLabel = confLabel,
            proximityPct = (proximity * 100.0).roundToInt(),
            regimePct = (regime * 100.0).roundToInt(),
            obdAgreePct = (obdAgree * 100.0).roundToInt(),
            freshnessPct = (freshness * 100.0).roundToInt(),
            pressureCleanPct = (pressureClean * 100.0).roundToInt(),
            obdUsed = obdUsed,
            obdSummary = lastObdAssessment.summary,
            blockedByPhysicalLimit = blocked,
            physicalLimitNote = limitNote,
            matchedOrder = matchedOrder,
        )

        lastMatchedPair = rec
        totalMatchedPairs++
        activePairs.remove(pairKey)
        activePairs[pairKey] = rec
        while (activePairs.size > MAX_ACTIVE_PAIRS) {
            val firstKey = activePairs.entries.firstOrNull()?.key ?: break
            activePairs.remove(firstKey)
        }
    }

    /**
     * Requisito 2: detecta compensações já presentes no Mapa K local (rpm × MAP) e na
     * Curva K global (MUL_ACT 0x0161 por T.inj ms) e avisa para não aplicar o ganho em duplicidade.
     */
    fun evaluateAntiDoubleCorrection(ecuParams: EcuReadOnlyParams): JSONObject = synchronized(lock) {
        val warnings = JSONArray()
        val localBands = JSONArray()
        val globalBands = JSONArray()

        val grid = ecuParams.kMapGrid
        val rpmBins = ecuParams.rpmBins ?: KMapPhysicalAxes.rpmBins()
        val recentCols = recentMapEdits.map { it.col }.toSet()
        var hasLocalOffset = false
        var hasGlobalOffset = false

        if (grid != null && grid.isNotEmpty()) {
            val colCount = grid.maxOfOrNull { it.size } ?: 0
            val allVals = ArrayList<Int>()
            for (row in grid) for (v in row) if (v > 0) allVals.add(v)
            val sortedVals = allVals.sorted()
            val medianK = if (sortedVals.isNotEmpty()) sortedVals[sortedVals.size / 2].toDouble() else MAP_K_BASE_REF

            val colStats = (0 until colCount).map { c ->
                val vals = grid.mapNotNull { row -> row.getOrNull(c)?.takeIf { it > 0 } }
                val mean = if (vals.isNotEmpty()) vals.average() else MAP_K_BASE_REF
                val offBase = mean - MAP_K_BASE_REF
                val offMedian = mean - medianK
                val pctBase = (offBase / MAP_K_BASE_REF) * 100.0
                val edited = c in recentCols
                val flagged = abs(offBase) >= LOCAL_OFFSET_WARN_PTS ||
                    abs(pctBase) >= LOCAL_OFFSET_WARN_PCT ||
                    abs(offMedian) >= 7.0 ||
                    edited
                Triple(c, mean, flagged to edited)
            }

            var start = -1
            fun flushBand(s: Int, e: Int) {
                val rpmStart = rpmBins.getOrNull(s) ?: (500 + s * 400)
                val rpmEnd = rpmBins.getOrNull(e) ?: (500 + e * 400)
                val bandMean = (s..e).map { colStats[it].second }.average()
                val offsetPts = bandMean - MAP_K_BASE_REF
                val offsetPct = (offsetPts / MAP_K_BASE_REF) * 100.0
                val wasRecent = (s..e).any { colStats[it].third.second }
                val bandLabel = if (rpmStart == rpmEnd) "$rpmStart rpm" else "$rpmStart–$rpmEnd rpm"
                val reason = if (wasRecent && abs(offsetPts) < LOCAL_OFFSET_WARN_PTS) {
                    "ajuste recente aplicado no Mapa K"
                } else {
                    String.format(Locale.US, "média %.0f vs base %.0f (%+.1f%%)", bandMean, MAP_K_BASE_REF, offsetPct)
                }

                localBands.put(
                    JSONObject()
                        .put("rpmStart", rpmStart)
                        .put("rpmEnd", rpmEnd)
                        .put("colStart", s)
                        .put("colEnd", e)
                        .put("meanK", bandMean)
                        .put("baseRefK", MAP_K_BASE_REF)
                        .put("offsetPts", offsetPts)
                        .put("offsetPct", offsetPct)
                        .put("recentEdit", wasRecent),
                )
                warnings.put(
                    JSONObject()
                        .put("code", "ANTI_DUPLA_CORRECAO_LOCAL_PARA_GLOBAL")
                        .put("severity", "AVISO")
                        .put("sourceLayer", "MAPA_K")
                        .put("blockedLayer", "CURVA_K")
                        .put("bandLabel", bandLabel)
                        .put(
                            "message",
                            "Faixa $bandLabel já compensada no Mapa K local ($reason). NÃO aplique o mesmo ganho de novo na Curva K global (MUL_ACT 0x0161).",
                        )
                        .put("readOnly", true),
                )
                hasLocalOffset = true
            }

            for (idx in colStats.indices) {
                if (colStats[idx].third.first) {
                    if (start < 0) start = idx
                } else if (start >= 0) {
                    flushBand(start, idx - 1)
                    start = -1
                }
            }
            if (start >= 0) flushBand(start, colStats.lastIndex)
        }

        val factors = ecuParams.kCurveFactors
        val axis = ecuParams.kCurvePetrolAxis ?: DoubleArray(factors?.size ?: 0) { 1.5 + it * 0.5 }
        val recentCurveIdx = recentCurveEdits.map { it.pointIndex }.toSet()

        if (factors != null && factors.isNotEmpty()) {
            val flaggedPts = factors.indices.map { i ->
                val f = factors[i]
                val off = f - 1.0
                val edited = i in recentCurveIdx
                val flagged = abs(off) >= GLOBAL_CURVE_OFFSET_WARN || edited
                Triple(i, f, flagged to edited)
            }

            var start = -1
            fun flushCurveBand(s: Int, e: Int) {
                val msStart = axis.getOrNull(s) ?: (1.5 + s * 0.5)
                val msEnd = axis.getOrNull(e) ?: (1.5 + e * 0.5)
                val meanF = (s..e).map { flaggedPts[it].second }.average()
                val offsetPct = (meanF - 1.0) * 100.0
                val wasRecent = (s..e).any { flaggedPts[it].third.second }
                val bandLabel = if (s == e) {
                    String.format(Locale.US, "%.1f ms", msStart)
                } else {
                    String.format(Locale.US, "%.1f–%.1f ms", msStart, msEnd)
                }
                val reason = if (wasRecent && abs(meanF - 1.0) < GLOBAL_CURVE_OFFSET_WARN) {
                    "ajuste recente aplicado na Curva K"
                } else {
                    String.format(Locale.US, "fator médio %.3f (%+.1f%% vs 1,000)", meanF, offsetPct)
                }

                globalBands.put(
                    JSONObject()
                        .put("pointStart", s)
                        .put("pointEnd", e)
                        .put("petrolMsStart", msStart)
                        .put("petrolMsEnd", msEnd)
                        .put("meanFactor", meanF)
                        .put("offsetPct", offsetPct)
                        .put("recentEdit", wasRecent),
                )
                warnings.put(
                    JSONObject()
                        .put("code", "ANTI_DUPLA_CORRECAO_GLOBAL_PARA_LOCAL")
                        .put("severity", "AVISO")
                        .put("sourceLayer", "CURVA_K")
                        .put("blockedLayer", "MAPA_K")
                        .put("bandLabel", bandLabel)
                        .put(
                            "message",
                            "Faixa $bandLabel já compensada na Curva K global MUL_ACT 0x0161 ($reason). NÃO aplique o mesmo ganho de novo no Mapa K local (rpm × MAP).",
                        )
                        .put("readOnly", true),
                )
                hasGlobalOffset = true
            }

            for (idx in flaggedPts.indices) {
                if (flaggedPts[idx].third.first) {
                    if (start < 0) start = idx
                } else if (start >= 0) {
                    flushCurveBand(start, idx - 1)
                    start = -1
                }
            }
            if (start >= 0) flushCurveBand(start, flaggedPts.lastIndex)
        }

        val recommendedLayer = when {
            hasLocalOffset && hasGlobalOffset -> "NEUTRO_REVISAR_CAMADAS"
            hasGlobalOffset -> "MAPA_K"
            hasLocalOffset -> "MAPA_K"
            activePairs.size >= 2 && hasRpmDependentSpreadLocked() -> "MAPA_K"
            else -> "CURVA_K"
        }
        val recommendedReason = when (recommendedLayer) {
            "NEUTRO_REVISAR_CAMADAS" ->
                "Mapa K local e Curva K global (MUL_ACT 0x0161) já estão deslocados ao mesmo tempo. Revise/consolide antes de somar mais ganho."
            "MAPA_K" ->
                if (hasGlobalOffset || hasLocalOffset) {
                    "Já existe compensação ativa: mantenha ajustes pontuais por RPM × MAP no Mapa K local para evitar dobrar o ganho com a Curva K global."
                } else {
                    "O erro varia conforme a rotação (RPM): prefira ajustar no Mapa K local."
                }
            else ->
                "Mapa K próximo da base 160 e Curva K neutra: se o erro for uniforme entre rotações, a Curva K global (MUL_ACT 0x0161) resolve mais rápido."
        }

        JSONObject()
            .put("baseMapKRef", MAP_K_BASE_REF)
            .put("globalRegister", "MUL_ACT 0x0161")
            .put("hasLocalCompensation", hasLocalOffset)
            .put("hasGlobalCompensation", hasGlobalOffset)
            .put("doubleCorrectionRisk", hasLocalOffset || hasGlobalOffset)
            .put("recommendedLayer", recommendedLayer)
            .put("recommendedReason", recommendedReason)
            .put("localCompensatedBands", localBands)
            .put("globalCompensatedBands", globalBands)
            .put("warnings", warnings)
            .put("recentMapEditCount", recentMapEdits.size)
            .put("recentCurveEditCount", recentCurveEdits.size)
            .put("readOnly", true)
    }

    private fun hasRpmDependentSpreadLocked(): Boolean {
        if (activePairs.size < 2) return false
        val deltas = activePairs.values.map { it.rawDeltaPct }
        return (deltas.maxOrNull() ?: 0.0) - (deltas.minOrNull() ?: 0.0) >= 4.0
    }

    /**
     * Requisito 3: detecta degraus bruscos entre colunas adjacentes de RPM (|K[c+1] - K[c]| > 8)
     * e propõe rampa suavizada célula por célula (somente sugestão, sem gravar).
     */
    fun detectKMapSteps(ecuParams: EcuReadOnlyParams): JSONObject {
        val grid = ecuParams.kMapGrid
        val rpmBins = ecuParams.rpmBins ?: KMapPhysicalAxes.rpmBins()
        val petrolBins = ecuParams.petrolBins ?: KMapPhysicalAxes.petrolBins()

        val stepsArr = JSONArray()
        val rampArr = JSONArray()
        val affectedRowsArr = JSONArray()

        if (grid != null && grid.isNotEmpty()) {
            for (r in grid.indices) {
                val row = grid[r]
                if (row.size < 2) continue
                val pMs = petrolBins.getOrNull(r) ?: (r + 1).toDouble()
                var rowHasStep = false

                for (c in 0 until row.size - 1) {
                    val kLeft = row[c]
                    val kRight = row[c + 1]
                    val jump = kRight - kLeft
                    val absJump = abs(jump)
                    if (absJump > K_STEP_THRESHOLD) {
                        rowHasStep = true
                        val rpmLeft = rpmBins.getOrNull(c) ?: (500 + c * 400)
                        val rpmRight = rpmBins.getOrNull(c + 1) ?: (500 + (c + 1) * 400)
                        val severity = if (absJump >= 15) "ALTO" else "MEDIO"
                        val dirWord = if (jump > 0) "sobe" else "cai"
                        val plain = String.format(
                            Locale.US,
                            "Degrau brusco na linha %.1f ms: de %d para %d rpm o Mapa K %s %d pontos (%d → %d). Isso pode causar tranco ou mudança súbita de mistura ao passar por essa rotação.",
                            pMs,
                            rpmLeft,
                            rpmRight,
                            dirWord,
                            absJump,
                            kLeft,
                            kRight,
                        )
                        stepsArr.put(
                            JSONObject()
                                .put("row", r)
                                .put("petrolMs", pMs)
                                .put("colLeft", c)
                                .put("colRight", c + 1)
                                .put("rpmLeft", rpmLeft)
                                .put("rpmRight", rpmRight)
                                .put("kLeft", kLeft)
                                .put("kRight", kRight)
                                .put("jump", jump)
                                .put("absJump", absJump)
                                .put("severity", severity)
                                .put("plainSummary", plain)
                                .put("readOnly", true),
                        )
                    }
                }

                if (rowHasStep) {
                    val smoothed = smoothRowToMaxStep(row, K_STEP_THRESHOLD)
                    affectedRowsArr.put(
                        JSONObject()
                            .put("row", r)
                            .put("petrolMs", pMs)
                            .put("originalRow", JSONArray(row.toList()))
                            .put("smoothedRow", JSONArray(smoothed.toList())),
                    )
                    for (c in row.indices) {
                        val cur = row[c]
                        val prop = smoothed[c]
                        if (prop != cur) {
                            val rpm = rpmBins.getOrNull(c) ?: (500 + c * 400)
                            val delta = prop - cur
                            rampArr.put(
                                JSONObject()
                                    .put("row", r)
                                    .put("col", c)
                                    .put("rpmBin", rpm)
                                    .put("petrolMs", pMs)
                                    .put("currentK", cur)
                                    .put("proposedK", prop)
                                    .put("deltaK", delta)
                                    .put(
                                        "explanation",
                                        String.format(
                                            Locale.US,
                                            "Suaviza o degrau em %.1f ms · %d rpm (%d → %d, %+d pts).",
                                            pMs,
                                            rpm,
                                            cur,
                                            prop,
                                            delta,
                                        ),
                                    )
                                    .put("readOnly", true),
                            )
                        }
                    }
                }
            }
        }

        return JSONObject()
            .put("threshold", K_STEP_THRESHOLD)
            .put("stepCount", stepsArr.length())
            .put("steps", stepsArr)
            .put("affectedRows", affectedRowsArr)
            .put("rampProposals", rampArr)
            .put("readOnly", true)
    }

    private fun smoothRowToMaxStep(row: IntArray, maxStep: Int): IntArray {
        val work = DoubleArray(row.size) { row[it].toDouble() }
        repeat(MAX_SMOOTH_ITERATIONS) {
            var changed = false
            for (c in 0 until work.size - 1) {
                val diff = work[c + 1] - work[c]
                if (abs(diff) > maxStep.toDouble()) {
                    val excess = abs(diff) - maxStep.toDouble()
                    val half = excess / 2.0
                    if (diff > 0) {
                        work[c] += half
                        work[c + 1] -= half
                    } else {
                        work[c] -= half
                        work[c + 1] += half
                    }
                    changed = true
                }
            }
            if (!changed) return@repeat
        }

        val result = IntArray(row.size) { work[it].roundToInt().coerceIn(K_MIN_VAL, K_MAX_VAL) }
        // Limpeza inteira final para garantir estritamente |result[c+1] - result[c]| <= maxStep
        repeat(MAX_SMOOTH_ITERATIONS) {
            var changed = false
            for (c in 0 until result.size - 1) {
                val diff = result[c + 1] - result[c]
                if (abs(diff) > maxStep) {
                    val excess = abs(diff) - maxStep
                    val leftShift = (excess + 1) / 2
                    val rightShift = excess - leftShift
                    if (diff > 0) {
                        result[c] = (result[c] + leftShift).coerceIn(K_MIN_VAL, K_MAX_VAL)
                        result[c + 1] = (result[c + 1] - rightShift).coerceIn(K_MIN_VAL, K_MAX_VAL)
                    } else {
                        result[c] = (result[c] - leftShift).coerceIn(K_MIN_VAL, K_MAX_VAL)
                        result[c + 1] = (result[c + 1] + rightShift).coerceIn(K_MIN_VAL, K_MAX_VAL)
                    }
                    changed = true
                }
            }
            if (!changed) return@repeat
        }
        return result
    }

    fun snapshotJson(ecuParams: EcuReadOnlyParams = EcuReadOnlyParams()): JSONObject {
        val antiDouble = evaluateAntiDoubleCorrection(ecuParams)
        val stepDetector = detectKMapSteps(ecuParams)

        return synchronized(lock) {
            val activeArr = JSONArray()
            for (a in activeAlerts.values) activeArr.put(a.toJson())
            val recentArr = JSONArray()
            for (a in recentAlerts.values.sortedByDescending { it.activeNow }.sortedByDescending { it.lastWallMs }) {
                recentArr.put(a.toJson())
            }
            val doNotRaise = activeAlerts.values.any { it.doNotRaiseK }
            val anyPhysicalLimit = activeAlerts.values.any { it.physicalLimit }

            val pairsArr = JSONArray()
            for (p in activePairs.values.toList().asReversed().take(20)) {
                pairsArr.put(p.toJson())
            }

            JSONObject()
                .put("schema", SCHEMA)
                .put("readOnly", true)
                .put("automaticWrite", false)
                .put(
                    "pairing",
                    JSONObject()
                        .put("envelopeMapTolBar", ENVELOPE_MAP_TOL_BAR)
                        .put("envelopeRpmTol", ENVELOPE_RPM_TOL)
                        .put("minSamplesGate", MIN_SAMPLES_GATE)
                        .put("minTimeGateMs", MIN_TIME_GATE_MS)
                        .put("zeroGates", true)
                        .put("worksWithoutObd", true)
                        .put("totalMatchedPairs", totalMatchedPairs)
                        .put("activePairCount", activePairs.size)
                        .put("lastMatchedPair", lastMatchedPair?.toJson() ?: JSONObject.NULL)
                        .put("recentPairs", pairsArr),
                )
                .put("layerSeparation", antiDouble)
                .put("kMapSteps", stepDetector)
                .put(
                    "physicalAlerts",
                    JSONObject()
                        .put("nominalPdiffBar", PDIFF_NOMINAL_BAR)
                        .put("nominalTolPct", PDIFF_NOMINAL_TOL_PCT)
                        .put("highIdleThresholdBar", PDIFF_HIGH_IDLE_BAR)
                        .put("highIdleConfirmMs", PDIFF_HIGH_CONFIRM_MS)
                        .put("highIdleDurationMs", lastHighIdleDurationMs)
                        .put("lowLoadThresholdBar", PDIFF_LOW_LOAD_BAR)
                        .put("gasSaturationWarnMs", GAS_SATURATION_WARN_MS)
                        .put("gasSaturationCritMs", GAS_SATURATION_CRIT_MS)
                        .put("lastPressureDiffBar", lastPressureDiffBar ?: JSONObject.NULL)
                        .put("lastGasMs", lastGasMs ?: JSONObject.NULL)
                        .put("fuelState", lastFrameFuelState)
                        .put("hasActiveAlert", activeAlerts.isNotEmpty())
                        .put("physicalLimitActive", anyPhysicalLimit)
                        .put("doNotRaiseK", doNotRaise)
                        .put("activeAlerts", activeArr)
                        .put("recentAlerts", recentArr),
                )
                .put("obdMixture", lastObdAssessment.toJson())
        }
    }
}
