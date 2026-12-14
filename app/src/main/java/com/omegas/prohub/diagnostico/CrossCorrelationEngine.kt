package com.omegas.prohub.diagnostico

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sqrt

/**
 * Motor de Correlação Cruzada Configuração × Desempenho (Adendo 2 — SOMENTE LEITURA):
 *
 * - Segmenta o tempo em REGIMES (`regime_id` = hash determinístico dos parâmetros vigentes).
 * - Mede desfechos de estabilidade, qualidade da saída (0→10, 0→20 km/h, queda na embreagem),
 *   retomada em baixa (torque N·m e ganho rpm/s por marcha), potência, consumo e delta GNV×gasolina.
 * - Testa fatores candidatos DENTRO de cada condição comparável (`combustível | marcha | célula rpm×MAP`),
 *   ranqueando pelo tamanho de efeito MEDIDO (com vs sem o fator), nunca por regras fixas.
 * - Compara regimes adjacentes (ex.: troca de `RIF_PRESS_DIFF[0]`) com n, média±desvio e efeito.
 */
class CrossCorrelationEngine(
    private val file: File? = null,
    private val minSamplesPerGroup: Long = 10L,
) {
    enum class OutcomeKind(val labelPt: String, val unit: String, val higherIsBetter: Boolean) {
        ESTABILIDADE_LENTA_RPM_STD("Estabilidade na lenta (desvio RPM)", "rpm", false),
        ESTABILIDADE_CRUZEIRO_RPM_STD("Estabilidade em cruzeiro (desvio RPM)", "rpm", false),
        SAIDA_0_10_S("Saída 0→10 km/h", "s", false),
        SAIDA_0_20_S("Saída 0→20 km/h", "s", false),
        SAIDA_QUEDA_RPM("Queda de RPM ao soltar embreagem", "rpm", false),
        RETOMADA_BAIXA_TORQUE_NM("Retomada em baixa (torque)", "N·m", true),
        RETOMADA_BAIXA_GANHO_RPM_S("Retomada em baixa (ganho giro)", "rpm/s", true),
        POTENCIA_KW("Potência em carga", "kW", true),
        CONSUMO_100KM("Consumo por 100 km", "/100km", false),
        DELTA_GNV_GASOLINA_PCT("Desvio GNV × gasolina", "%", false),
    }

    enum class FactorKind(val labelPt: String) {
        PRESSAO_GAS_BAIXA_1_1("pressão do gás < 1,1 bar"),
        PRESSAO_GAS_BAIXA_1_4("pressão do gás < 1,4 bar"),
        PRESSAO_CAINDO_LIMIAR("pressão caindo rumo ao limiar"),
        MISTURA_POBRE_O2("mistura pobre (O2 < 0,20 V)"),
        MISTURA_RICA_O2("mistura rica (O2 > 0,80 V)"),
        POS_SAIDA_CORTE_10S("nos 10 s após saída do corte"),
        POS_ANTI_APAGAO_10S("nos 10 s após anti-apagão"),
        POS_VOLTA_GASOLINA_10S("nos 10 s após volta à gasolina"),
        POS_TROCA_COMBUSTIVEL_10S("nos 10 s após troca de combustível"),
        REDUTOR_MORNO_FRIO("redutor abaixo de 65 °C"),
        TENSAO_FORA_FAIXA("tensão fora da faixa (<12 ou >14,1 V)"),
        ANTI_STALLO_ABAIXO_RPM("ANTI_STALLO[0] abaixo do RPM atual"),
    }

    class ConditionAccumulator(
        val outcomes: MutableMap<OutcomeKind, WelfordStat> = LinkedHashMap(),
    ) {
        fun observe(kind: OutcomeKind, value: Double) {
            if (!value.isFinite()) return
            outcomes.getOrPut(kind) { WelfordStat() }.add(value)
        }

        fun merge(other: ConditionAccumulator): ConditionAccumulator {
            val out = ConditionAccumulator()
            val keys = outcomes.keys + other.outcomes.keys
            for (k in keys) {
                val a = outcomes[k]
                val b = other.outcomes[k]
                out.outcomes[k] = when {
                    a != null && b != null -> a.merge(b)
                    a != null -> a.copy()
                    else -> b!!.copy()
                }
            }
            return out
        }

        fun toJson(): JSONObject {
            val o = JSONObject()
            for ((k, w) in outcomes) o.put(k.name, w.toJson())
            return o
        }

        companion object {
            fun fromJson(o: JSONObject?): ConditionAccumulator {
                val acc = ConditionAccumulator()
                if (o == null) return acc
                for (kName in o.keys()) {
                    val kind = runCatching { OutcomeKind.valueOf(kName) }.getOrNull() ?: continue
                    acc.outcomes[kind] = WelfordStat.fromJson(o.optJSONObject(kName))
                }
                return acc
            }
        }
    }

    class FactorStats(
        val withFactor: WelfordStat = WelfordStat(),
        val withoutFactor: WelfordStat = WelfordStat(),
    ) {
        fun merge(other: FactorStats): FactorStats = FactorStats(
            withFactor = withFactor.merge(other.withFactor),
            withoutFactor = withoutFactor.merge(other.withoutFactor),
        )

        fun toJson(): JSONObject = JSONObject()
            .put("withFactor", withFactor.toJson())
            .put("withoutFactor", withoutFactor.toJson())

        companion object {
            fun fromJson(o: JSONObject?): FactorStats {
                if (o == null) return FactorStats()
                return FactorStats(
                    withFactor = WelfordStat.fromJson(o.optJSONObject("withFactor")),
                    withoutFactor = WelfordStat.fromJson(o.optJSONObject("withoutFactor")),
                )
            }
        }
    }

    class RegimeState(
        val regimeId: String,
        val params: LinkedHashMap<String, String> = LinkedHashMap(),
        var firstSeenWallMs: Long = 0L,
        var lastSeenWallMs: Long = 0L,
        var activeDurationSec: Double = 0.0,
        var sampleCount: Long = 0L,
        val conditions: LinkedHashMap<String, ConditionAccumulator> = LinkedHashMap(),
        val eventCounts: LinkedHashMap<String, Long> = LinkedHashMap(),
    ) {
        fun merge(other: RegimeState): RegimeState {
            val out = RegimeState(
                regimeId = regimeId,
                params = LinkedHashMap(params.ifEmpty { other.params }),
                firstSeenWallMs = listOf(firstSeenWallMs, other.firstSeenWallMs).filter { it > 0L }.minOrNull() ?: 0L,
                lastSeenWallMs = maxOf(lastSeenWallMs, other.lastSeenWallMs),
                activeDurationSec = activeDurationSec + other.activeDurationSec,
                sampleCount = sampleCount + other.sampleCount,
            )
            val allConds = conditions.keys + other.conditions.keys
            for (c in allConds) {
                val a = conditions[c]
                val b = other.conditions[c]
                out.conditions[c] = when {
                    a != null && b != null -> a.merge(b)
                    a != null -> a.merge(ConditionAccumulator())
                    else -> b!!.merge(ConditionAccumulator())
                }
            }
            val allEv = eventCounts.keys + other.eventCounts.keys
            for (e in allEv) {
                out.eventCounts[e] = (eventCounts[e] ?: 0L) + (other.eventCounts[e] ?: 0L)
            }
            return out
        }

        fun toJson(): JSONObject {
            val pObj = JSONObject()
            for ((k, v) in params) pObj.put(k, v)
            val cObj = JSONObject()
            for ((k, v) in conditions) cObj.put(k, v.toJson())
            val eObj = JSONObject()
            for ((k, v) in eventCounts) eObj.put(k, v)
            return JSONObject()
                .put("regimeId", regimeId)
                .put("params", pObj)
                .put("firstSeenWallMs", firstSeenWallMs)
                .put("lastSeenWallMs", lastSeenWallMs)
                .put("activeDurationSec", activeDurationSec)
                .put("sampleCount", sampleCount)
                .put("conditions", cObj)
                .put("eventCounts", eObj)
        }

        companion object {
            fun fromJson(o: JSONObject?): RegimeState? {
                if (o == null) return null
                val id = o.optString("regimeId").ifBlank { return null }
                val st = RegimeState(
                    regimeId = id,
                    firstSeenWallMs = o.optLong("firstSeenWallMs", 0L),
                    lastSeenWallMs = o.optLong("lastSeenWallMs", 0L),
                    activeDurationSec = o.optDouble("activeDurationSec", 0.0),
                    sampleCount = o.optLong("sampleCount", 0L),
                )
                o.optJSONObject("params")?.let { p ->
                    for (k in p.keys()) st.params[k] = p.optString(k)
                }
                o.optJSONObject("conditions")?.let { c ->
                    for (k in c.keys()) st.conditions[k] = ConditionAccumulator.fromJson(c.optJSONObject(k))
                }
                o.optJSONObject("eventCounts")?.let { e ->
                    for (k in e.keys()) st.eventCounts[k] = e.optLong(k, 0L)
                }
                return st
            }
        }
    }

    private val lock = Any()
    private val regimes = LinkedHashMap<String, RegimeState>()
    private val regimeTimeline = ArrayList<String>() // ordem de transição entre regimes
    // chave: "<OutcomeKind>|<conditionGroup>|<FactorKind>"
    private val factorStats = LinkedHashMap<String, FactorStats>()

    var activeRegimeId: String = DEFAULT_REGIME_ID
        private set

    // Buffers transitórios para desfechos de janela / saída
    private var lastFrameElapsedMs: Long? = null
    private var lastRpmSample: Pair<Long, Double>? = null
    private val idleRpmBuffer = ArrayDeque<Pair<Long, Double>>()
    private val cruiseRpmBuffer = ArrayDeque<Pair<Long, Double>>()
    private val pressureHistory = ArrayDeque<Pair<Long, Double>>()
    private val lastEventAtByType = HashMap<DiagnosticoEventType, Long>()

    private var launchStartElapsedMs: Long? = null
    private var launchPeakRpm: Double = 0.0
    private var launchMinRpm: Double = Double.MAX_VALUE
    private var launch010Recorded = false
    private var launchStartCondition: String = "—"

    init {
        load()
        if (!regimes.containsKey(activeRegimeId)) {
            regimes[activeRegimeId] = RegimeState(activeRegimeId)
        }
    }

    fun computeRegimeId(params: Map<String, String>): String {
        if (params.isEmpty()) return DEFAULT_REGIME_ID
        val canonical = params.entries.sortedBy { it.key }
            .joinToString(";") { "${it.key}=${it.value}" }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { "%02x".format(it) }.take(10)
        return "reg_$hex"
    }

    fun onParametersSnapshot(params: Map<String, String>, wallMs: Long): String {
        val nextId = computeRegimeId(params)
        synchronized(lock) {
            if (nextId != activeRegimeId || !regimes.containsKey(nextId)) {
                regimes[activeRegimeId]?.let { if (it.lastSeenWallMs == 0L) it.lastSeenWallMs = wallMs }
                val st = regimes.getOrPut(nextId) {
                    RegimeState(nextId, LinkedHashMap(params), firstSeenWallMs = wallMs, lastSeenWallMs = wallMs)
                }
                if (st.params.isEmpty() && params.isNotEmpty()) st.params.putAll(params)
                if (st.firstSeenWallMs == 0L) st.firstSeenWallMs = wallMs
                st.lastSeenWallMs = wallMs
                activeRegimeId = nextId
                if (regimeTimeline.lastOrNull() != nextId) regimeTimeline.add(nextId)
            } else {
                regimes[activeRegimeId]?.lastSeenWallMs = wallMs
            }
        }
        return nextId
    }

    fun observeEvent(event: DiagnosticoEvent) {
        synchronized(lock) {
            lastEventAtByType[event.type] = event.elapsedMs
            val reg = regimes.getOrPut(activeRegimeId) { RegimeState(activeRegimeId, firstSeenWallMs = event.wallMs) }
            val key = event.type.name
            reg.eventCounts[key] = (reg.eventCounts[key] ?: 0L) + 1L
        }
    }

    fun observeFrame(
        frame: DiagnosticoFrame,
        metrics: DerivedMetrics,
        ecuParams: EcuReadOnlyParams,
        gasolineRef: GasolineLineReference?,
        torqueEstNm: Double? = null,
    ) {
        val rpm = frame.effectiveRpm ?: return
        val mapBar = frame.effectiveMapBar ?: return
        if (rpm < 400.0) {
            synchronized(lock) {
                lastFrameElapsedMs = frame.elapsedMs
                lastRpmSample = null
                launchStartElapsedMs = null
            }
            return
        }

        val torqueNm = metrics.torqueDynNm ?: metrics.torqueLoadNm ?: torqueEstNm
        val speed = frame.effectiveSpeedKmh
        val gearLabel = metrics.gear?.let { "${it}ª" } ?: "sem_marcha"
        val rpmBand = if (rpm < 1500.0) "<1500" else if (rpm < 3000.0) "1500-3000" else ">3000"
        val mapBand = "${(floor(mapBar / 0.15).toInt().coerceAtLeast(0)) * 15}"
        val condKey = "${frame.fuelState}|$gearLabel|$rpmBand|map${mapBand}"

        synchronized(lock) {
            val dtSec = lastFrameElapsedMs?.let { prev ->
                if (frame.elapsedMs > prev) ((frame.elapsedMs - prev) / 1000.0).coerceAtMost(2.5) else 0.0
            } ?: 0.0
            lastFrameElapsedMs = frame.elapsedMs

            val reg = regimes.getOrPut(activeRegimeId) {
                RegimeState(activeRegimeId, firstSeenWallMs = frame.wallMs, lastSeenWallMs = frame.wallMs)
            }
            if (reg.firstSeenWallMs == 0L) reg.firstSeenWallMs = frame.wallMs
            reg.lastSeenWallMs = frame.wallMs
            reg.sampleCount++
            if (dtSec > 0.0) reg.activeDurationSec += dtSec

            // Histórico de pressão diferencial (últimos 3,5 s)
            if (frame.hasMp48) {
                pressureHistory.addLast(frame.elapsedMs to frame.pressureDiffBar)
                while (pressureHistory.isNotEmpty() && frame.elapsedMs - pressureHistory.first().first > 3_500L) {
                    pressureHistory.removeFirst()
                }
            }

            // Fatores ativos neste tick
            val activeFactors = computeActiveFactorsLocked(frame, ecuParams)

            fun recordOutcome(kind: OutcomeKind, value: Double, cond: String = condKey) {
                if (!value.isFinite()) return
                reg.conditions.getOrPut(cond) { ConditionAccumulator() }.observe(kind, value)
                val group = "${kind.name}|$cond"
                for (f in FactorKind.entries) {
                    val fKey = "$group|${f.name}"
                    val fs = factorStats.getOrPut(fKey) { FactorStats() }
                    if (f in activeFactors) fs.withFactor.add(value) else fs.withoutFactor.add(value)
                }
            }

            // 1. Estabilidade em marcha lenta (rpm 600..1150, parado)
            if (rpm in 550.0..1150.0 && (speed == null || speed < 2.0)) {
                idleRpmBuffer.addLast(frame.elapsedMs to rpm)
                while (idleRpmBuffer.isNotEmpty() && frame.elapsedMs - idleRpmBuffer.first().first > 4_000L) {
                    idleRpmBuffer.removeFirst()
                }
                if (idleRpmBuffer.size >= 4) {
                    val sd = stdDevOf(idleRpmBuffer.map { it.second })
                    recordOutcome(OutcomeKind.ESTABILIDADE_LENTA_RPM_STD, sd, "${frame.fuelState}|lenta")
                }
            } else {
                idleRpmBuffer.clear()
            }

            // 2. Estabilidade em cruzeiro lento (15..55 km/h)
            if (speed != null && speed in 15.0..55.0 && abs(metrics.accelMs2 ?: 0.0) < 0.35) {
                cruiseRpmBuffer.addLast(frame.elapsedMs to rpm)
                while (cruiseRpmBuffer.isNotEmpty() && frame.elapsedMs - cruiseRpmBuffer.first().first > 4_000L) {
                    cruiseRpmBuffer.removeFirst()
                }
                if (cruiseRpmBuffer.size >= 4) {
                    val sd = stdDevOf(cruiseRpmBuffer.map { it.second })
                    recordOutcome(OutcomeKind.ESTABILIDADE_CRUZEIRO_RPM_STD, sd, "${frame.fuelState}|$gearLabel|cruzeiro")
                }
            } else {
                cruiseRpmBuffer.clear()
            }

            // 3. Qualidade da saída (0->10, 0->20 km/h, queda de rpm na embreagem)
            if (speed != null) {
                if (speed <= 1.2) {
                    launchStartElapsedMs = frame.elapsedMs
                    launchPeakRpm = rpm
                    launchMinRpm = rpm
                    launch010Recorded = false
                    launchStartCondition = "${frame.fuelState}|saida"
                } else if (launchStartElapsedMs != null) {
                    if (rpm > launchPeakRpm) launchPeakRpm = rpm
                    if (rpm < launchMinRpm) launchMinRpm = rpm
                    val dtLaunch = (frame.elapsedMs - launchStartElapsedMs!!) / 1000.0
                    if (dtLaunch > 15.0) {
                        launchStartElapsedMs = null
                    } else {
                        if (!launch010Recorded && speed >= 10.0) {
                            launch010Recorded = true
                            recordOutcome(OutcomeKind.SAIDA_0_10_S, dtLaunch, launchStartCondition)
                        }
                        if (speed >= 20.0) {
                            recordOutcome(OutcomeKind.SAIDA_0_20_S, dtLaunch, launchStartCondition)
                            val drop = (launchPeakRpm - launchMinRpm).coerceAtLeast(0.0)
                            recordOutcome(OutcomeKind.SAIDA_QUEDA_RPM, drop, launchStartCondition)
                            launchStartElapsedMs = null
                        }
                    }
                }
            }

            // 4. Retomada em baixa (< 1500 rpm sob carga MAP >= 0,45 bar, por marcha)
            val prevRpm = lastRpmSample
            lastRpmSample = frame.elapsedMs to rpm
            if (rpm < 1500.0 && mapBar >= 0.45) {
                val lowCond = "${frame.fuelState}|$gearLabel|<1500rpm"
                if (torqueNm != null && torqueNm > 0.0) {
                    recordOutcome(OutcomeKind.RETOMADA_BAIXA_TORQUE_NM, torqueNm, lowCond)
                }
                if (prevRpm != null && frame.elapsedMs > prevRpm.first) {
                    val dtR = (frame.elapsedMs - prevRpm.first) / 1000.0
                    if (dtR in 0.05..2.0) {
                        val gain = (rpm - prevRpm.second) / dtR
                        recordOutcome(OutcomeKind.RETOMADA_BAIXA_GANHO_RPM_S, gain, lowCond)
                    }
                }
            }

            // 5. Potência em carga
            val pKw = metrics.powerDynKw ?: metrics.powerLoadKw
            if (pKw != null && pKw > 0.5 && mapBar >= 0.50) {
                recordOutcome(OutcomeKind.POTENCIA_KW, pKw, condKey)
            }

            // 6. Consumo
            val cons = if (frame.fuelState == "GNV") metrics.gnvM3Per100km else metrics.gasolineLPer100km
            if (cons != null && cons in 0.5..45.0) {
                recordOutcome(OutcomeKind.CONSUMO_100KM, cons, "${frame.fuelState}|$gearLabel|$rpmBand")
            }

            // 7. Delta GNV x gasolina na mesma célula rpm x MAP
            if (gasolineRef != null && gasolineRef.kDeviationPct != null) {
                recordOutcome(
                    OutcomeKind.DELTA_GNV_GASOLINA_PCT,
                    abs(gasolineRef.kDeviationPct),
                    "GNV|$gearLabel|$rpmBand",
                )
            }
        }
    }

    private fun computeActiveFactorsLocked(frame: DiagnosticoFrame, ecuParams: EcuReadOnlyParams): Set<FactorKind> {
        val set = HashSet<FactorKind>()
        val now = frame.elapsedMs
        if (frame.hasMp48) {
            if (frame.pressureDiffBar < 1.10) set.add(FactorKind.PRESSAO_GAS_BAIXA_1_1)
            if (frame.pressureDiffBar < 1.40) set.add(FactorKind.PRESSAO_GAS_BAIXA_1_4)
            val maxHist = pressureHistory.maxOfOrNull { it.second }
            val rif0Bar = ecuParams.rifPressDiff0Mbar?.div(1000.0)
            if (maxHist != null && maxHist - frame.pressureDiffBar >= 0.20 &&
                (rif0Bar == null || frame.pressureDiffBar - rif0Bar <= 0.35)
            ) {
                set.add(FactorKind.PRESSAO_CAINDO_LIMIAR)
            }
        }
        frame.obdO2B1S1V?.let { o2 ->
            if (o2 < 0.20) set.add(FactorKind.MISTURA_POBRE_O2)
            else if (o2 > 0.80) set.add(FactorKind.MISTURA_RICA_O2)
        }
        fun recentEv(type: DiagnosticoEventType) =
            lastEventAtByType[type]?.let { (now - it) in 0L..10_000L } == true

        if (recentEv(DiagnosticoEventType.SAIDA_CORTE)) set.add(FactorKind.POS_SAIDA_CORTE_10S)
        if (recentEv(DiagnosticoEventType.ACAO_ANTI_APAGAO)) set.add(FactorKind.POS_ANTI_APAGAO_10S)
        if (recentEv(DiagnosticoEventType.VOLTA_AUTOMATICA_GASOLINA)) set.add(FactorKind.POS_VOLTA_GASOLINA_10S)
        if (recentEv(DiagnosticoEventType.TROCA_COMBUSTIVEL)) set.add(FactorKind.POS_TROCA_COMBUSTIVEL_10S)

        frame.effectiveWaterC?.let { w -> if (w < 65.0) set.add(FactorKind.REDUTOR_MORNO_FRIO) }
        frame.effectiveVoltageV?.let { v -> if (v < 12.0 || v > 14.1) set.add(FactorKind.TENSAO_FORA_FAIXA) }
        val anti0 = ecuParams.antiStallo?.getOrNull(0)
        val rpm = frame.effectiveRpm
        if (anti0 != null && anti0 > 0 && rpm != null && rpm > anti0 && frame.hasMp48 && frame.rpmPerCycle < -20) {
            set.add(FactorKind.ANTI_STALLO_ABAIXO_RPM)
        }
        return set
    }

    /**
     * Ranqueia os fatores por desfecho e condição comparável pelo tamanho de efeito MEDIDO.
     * Também inclui efeitos de mudança entre regimes quando houver ≥ 2 regimes.
     */
    fun rankDrivers(minN: Long = minSamplesPerGroup): JSONArray = synchronized(lock) {
        val out = JSONArray()
        val candidates = ArrayList<Triple<Double, JSONObject, Boolean>>()

        for ((key, fs) in factorStats) {
            val parts = key.split("|")
            if (parts.size < 3) continue
            val outcome = runCatching { OutcomeKind.valueOf(parts[0]) }.getOrNull() ?: continue
            val factor = runCatching { FactorKind.valueOf(parts.last()) }.getOrNull() ?: continue
            val condition = parts.subList(1, parts.size - 1).joinToString("|")

            val nW = fs.withFactor.n
            val nWo = fs.withoutFactor.n
            if (nW == 0L || nWo == 0L) continue

            val mW = fs.withFactor.mean
            val mWo = fs.withoutFactor.mean
            val delta = mW - mWo
            val pct = if (abs(mWo) > 1e-6) (delta / abs(mWo)) * 100.0 else 0.0
            val pooledVar = if (nW + nWo > 2L) {
                ((nW - 1) * fs.withFactor.variance() + (nWo - 1) * fs.withoutFactor.variance()) / (nW + nWo - 2).toDouble()
            } else 0.0
            val cohenD = if (pooledVar > 1e-9) delta / sqrt(pooledVar) else 0.0
            val sufficient = nW >= minN && nWo >= minN
            val worsens = if (outcome.higherIsBetter) delta < 0.0 else delta > 0.0

            val summary = if (!sufficient) {
                "${outcome.labelPt} ($condition) vs ${factor.labelPt}: insuficiente (n=$nW com / $nWo sem, precisa ≥$minN)"
            } else {
                String.format(
                    Locale.US,
                    "%s (%s): %.1f→%.1f %s (%+.0f%%) quando %s (n=%d com / %d sem, d=%.2f)",
                    outcome.labelPt,
                    condition,
                    mWo,
                    mW,
                    outcome.unit,
                    pct,
                    factor.labelPt,
                    nW,
                    nWo,
                    cohenD,
                )
            }

            val obj = JSONObject()
                .put("outcome", outcome.name)
                .put("outcomeLabel", outcome.labelPt)
                .put("unit", outcome.unit)
                .put("condition", condition)
                .put("factor", factor.name)
                .put("factorLabel", factor.labelPt)
                .put("meanWithout", mWo)
                .put("stdWithout", fs.withoutFactor.stdDev())
                .put("nWithout", nWo)
                .put("meanWith", mW)
                .put("stdWith", fs.withFactor.stdDev())
                .put("nWith", nW)
                .put("effectDelta", delta)
                .put("effectPct", pct)
                .put("cohenD", cohenD)
                .put("worsensOutcome", worsens)
                .put("sufficient", sufficient)
                .put("summary", summary)

            val score = if (sufficient) abs(cohenD) * 10.0 + abs(pct) * 0.2 + (if (worsens) 5.0 else 0.0) else -1.0
            candidates.add(Triple(score, obj, sufficient))
        }

        // Anexa comparações entre regimes consecutivos (se houver >= 2 regimes)
        for (i in 0 until regimeTimeline.size - 1) {
            val cmp = compareRegimesLocked(regimeTimeline[i], regimeTimeline[i + 1], minN)
            val effects = cmp.optJSONArray("effects") ?: continue
            for (j in 0 until effects.length()) {
                val eff = effects.optJSONObject(j) ?: continue
                val suf = eff.optBoolean("sufficient", false)
                val score = if (suf) abs(eff.optDouble("cohenD", 0.0)) * 10.0 + abs(eff.optDouble("effectPct", 0.0)) * 0.25 else -0.5
                candidates.add(Triple(score, eff, suf))
            }
        }

        candidates.sortWith(compareByDescending<Triple<Double, JSONObject, Boolean>> { it.third }.thenByDescending { it.first })
        for ((_, obj, _) in candidates.take(25)) {
            out.put(obj)
        }
        out
    }

    fun compareRegimes(regimeAId: String, regimeBId: String, minN: Long = minSamplesPerGroup): JSONObject =
        synchronized(lock) { compareRegimesLocked(regimeAId, regimeBId, minN) }

    private fun compareRegimesLocked(regimeAId: String, regimeBId: String, minN: Long): JSONObject {
        val regA = regimes[regimeAId]
        val regB = regimes[regimeBId]
        if (regA == null || regB == null) {
            return JSONObject().put("ok", false).put("error", "Regime não encontrado")
        }

        val diffs = JSONArray()
        val allParamKeys = regA.params.keys + regB.params.keys
        for (k in allParamKeys) {
            val va = regA.params[k]
            val vb = regB.params[k]
            if (va != null && vb != null && va != vb) {
                diffs.put(JSONObject().put("parameter", k).put("before", va).put("after", vb))
            }
        }
        val diffLabel = if (diffs.length() > 0) {
            (0 until diffs.length()).joinToString(", ") { i ->
                val d = diffs.getJSONObject(i)
                "${d.getString("parameter")} ${d.getString("before")}→${d.getString("after")}"
            }
        } else "$regimeAId→$regimeBId"

        val effects = JSONArray()
        val commonConds = regA.conditions.keys.intersect(regB.conditions.keys)
        for (cond in commonConds) {
            val accA = regA.conditions[cond]!!
            val accB = regB.conditions[cond]!!
            for (outcome in accA.outcomes.keys.intersect(accB.outcomes.keys)) {
                val wA = accA.outcomes[outcome]!!
                val wB = accB.outcomes[outcome]!!
                val suf = wA.n >= minN && wB.n >= minN
                val delta = wB.mean - wA.mean
                val pct = if (abs(wA.mean) > 1e-6) (delta / abs(wA.mean)) * 100.0 else 0.0
                val pooled = if (wA.n + wB.n > 2L) {
                    ((wA.n - 1) * wA.variance() + (wB.n - 1) * wB.variance()) / (wA.n + wB.n - 2).toDouble()
                } else 0.0
                val d = if (pooled > 1e-9) delta / sqrt(pooled) else 0.0
                val summary = if (!suf) {
                    "$diffLabel ($cond · ${outcome.labelPt}): insuficiente (n=${wA.n} antes / ${wB.n} depois, precisa ≥$minN)"
                } else {
                    String.format(
                        Locale.US,
                        "Regime %s · %s (%s): %.1f→%.1f %s (%+.0f%%, n=%d→%d, d=%.2f)",
                        diffLabel,
                        outcome.labelPt,
                        cond,
                        wA.mean,
                        wB.mean,
                        outcome.unit,
                        pct,
                        wA.n,
                        wB.n,
                        d,
                    )
                }
                effects.put(
                    JSONObject()
                        .put("kind", "REGIME_COMPARISON")
                        .put("regimeA", regimeAId)
                        .put("regimeB", regimeBId)
                        .put("paramDiff", diffLabel)
                        .put("outcome", outcome.name)
                        .put("outcomeLabel", outcome.labelPt)
                        .put("unit", outcome.unit)
                        .put("condition", cond)
                        .put("meanBefore", wA.mean)
                        .put("stdBefore", wA.stdDev())
                        .put("nBefore", wA.n)
                        .put("meanAfter", wB.mean)
                        .put("stdAfter", wB.stdDev())
                        .put("nAfter", wB.n)
                        .put("effectDelta", delta)
                        .put("effectPct", pct)
                        .put("cohenD", d)
                        .put("sufficient", suf)
                        .put("summary", summary),
                )
            }
        }

        // Taxas por hora de eventos entre os dois regimes
        val eventRates = JSONObject()
        val hA = regA.activeDurationSec / 3600.0
        val hB = regB.activeDurationSec / 3600.0
        for (evType in listOf(
            DiagnosticoEventType.VOLTA_AUTOMATICA_GASOLINA,
            DiagnosticoEventType.ACAO_ANTI_APAGAO,
            DiagnosticoEventType.QUASE_APAGOU,
            DiagnosticoEventType.APAGOU,
        )) {
            val cA = regA.eventCounts[evType.name] ?: 0L
            val cB = regB.eventCounts[evType.name] ?: 0L
            val rA = if (hA > 1e-4) cA / hA else null
            val rB = if (hB > 1e-4) cB / hB else null
            eventRates.put(
                evType.name,
                JSONObject()
                    .put("countBefore", cA)
                    .put("countAfter", cB)
                    .put("ratePerHourBefore", rA ?: JSONObject.NULL)
                    .put("ratePerHourAfter", rB ?: JSONObject.NULL),
            )
        }

        return JSONObject()
            .put("ok", true)
            .put("regimeA", regimeAId)
            .put("regimeB", regimeBId)
            .put("paramDiffs", diffs)
            .put("eventRates", eventRates)
            .put("effects", effects)
    }

    fun regimesJson(): JSONObject = synchronized(lock) {
        val arr = JSONArray()
        for (r in regimes.values) arr.put(r.toJson())
        val comparisons = JSONArray()
        for (i in 0 until regimeTimeline.size - 1) {
            comparisons.put(compareRegimesLocked(regimeTimeline[i], regimeTimeline[i + 1], minSamplesPerGroup))
        }
        JSONObject()
            .put("schema", SCHEMA)
            .put("activeRegimeId", activeRegimeId)
            .put("timeline", JSONArray(regimeTimeline))
            .put("regimes", arr)
            .put("comparisons", comparisons)
    }

    fun driversJson(): JSONObject = JSONObject()
        .put("schema", "omegas-drivers-v1")
        .put("activeRegimeId", activeRegimeId)
        .put("minSamplesPerGroup", minSamplesPerGroup)
        .put("drivers", rankDrivers(minSamplesPerGroup))

    fun merge(other: CrossCorrelationEngine) {
        val otherRoot = other.toFullJson()
        synchronized(lock) {
            otherRoot.optJSONArray("regimes")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val parsed = RegimeState.fromJson(arr.optJSONObject(i)) ?: continue
                    val existing = regimes[parsed.regimeId]
                    regimes[parsed.regimeId] = existing?.merge(parsed) ?: parsed
                }
            }
            otherRoot.optJSONObject("factorStats")?.let { fsObj ->
                for (k in fsObj.keys()) {
                    val parsed = FactorStats.fromJson(fsObj.optJSONObject(k))
                    val existing = factorStats[k]
                    factorStats[k] = existing?.merge(parsed) ?: parsed
                }
            }
        }
    }

    fun toFullJson(): JSONObject = synchronized(lock) {
        val regArr = JSONArray()
        for (r in regimes.values) regArr.put(r.toJson())
        val fsObj = JSONObject()
        for ((k, v) in factorStats) fsObj.put(k, v.toJson())
        JSONObject()
            .put("schema", SCHEMA)
            .put("activeRegimeId", activeRegimeId)
            .put("timeline", JSONArray(regimeTimeline))
            .put("regimes", regArr)
            .put("factorStats", fsObj)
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
                regimes.clear()
                regimeTimeline.clear()
                factorStats.clear()
                activeRegimeId = root.optString("activeRegimeId", DEFAULT_REGIME_ID)
                root.optJSONArray("timeline")?.let { t ->
                    for (i in 0 until t.length()) regimeTimeline.add(t.optString(i))
                }
                root.optJSONArray("regimes")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val st = RegimeState.fromJson(arr.optJSONObject(i)) ?: continue
                        regimes[st.regimeId] = st
                    }
                }
                root.optJSONObject("factorStats")?.let { fsObj ->
                    for (k in fsObj.keys()) {
                        factorStats[k] = FactorStats.fromJson(fsObj.optJSONObject(k))
                    }
                }
            }
        }
    }

    private fun stdDevOf(vals: List<Double>): Double {
        if (vals.size < 2) return 0.0
        val w = WelfordStat()
        vals.forEach { w.add(it) }
        return w.stdDev()
    }

    companion object {
        const val SCHEMA = "omegas-regimes-v1"
        const val DEFAULT_REGIME_ID = "reg_sem_leitura"
    }
}
