package com.omegas.prohub.diagnostico

import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Motor de sugestões (ESTRITAMENTE SOMENTE LEITURA — nunca grava nada na central).
 *
 * Etapa 3b — Pares casados sem mínimos:
 * - Não exige N mínimo de amostras nem tempo mínimo acumulado para sugerir.
 * - Prioriza pares casados 1:1 do [EquivalenceCorrectionGenerator] (Mapa K e Curva K, passo ≤ ±5%).
 * - Sem par na gasolina ainda, emite imediatamente a partir do 1º tick com O2 clara (pobre/rica),
 *   com desduplicação estacionária (peso por informação) e confiança (0–100%) baseada exclusivamente
 *   na qualidade do sinal/par (regime, concordância O2/STFT, estabilidade e frescor).
 * - Anti-apagão e volta por pressão baixa também emitem a partir da 1ª evidência observada.
 */
class DiagnosticoSuggestionEngine {
    companion object {
        const val MAX_K_STEP_PCT = 5.0
        private val DEFAULT_RPM_BINS = intArrayOf(850, 1350, 1850, 2500, 3000, 3500, 4000, 4500, 5000, 5500, 6000, 6500)
        private val DEFAULT_PETROL_BINS = doubleArrayOf(2.0, 2.5, 3.0, 3.5, 4.5, 6.0, 8.0, 10.0, 12.0, 14.0, 16.0, 18.0)
    }

    private class CellO2Acc {
        var rawCount: Int = 0
        var infoWeightSum: Double = 0.0
        var poorWeight: Double = 0.0
        var richWeight: Double = 0.0
        val o2Stat = EquivalenceCorrectionGenerator.WeightedStat()
        val stftStat = EquivalenceCorrectionGenerator.WeightedStat()
        val ltftStat = EquivalenceCorrectionGenerator.WeightedStat()
        val regimeStat = EquivalenceCorrectionGenerator.WeightedStat()
        var lastWallMs: Long = 0L
    }

    private data class LastO2Tick(
        val row: Int,
        val col: Int,
        val o2V: Double,
        val wallMs: Long,
        val streak: Int,
    )

    private val lock = Any()
    private val cellEvidence = HashMap<Pair<Int, Int>, CellO2Acc>()
    private var lastTick: LastO2Tick? = null
    private val stallStarts = ArrayList<Pair<Double, Boolean>>() // rpmStart to antiStallEnteredBeforeMin
    private var voltaLowPressCount = 0
    private var voltaMinDiffBar = Double.MAX_VALUE

    fun observeFrame(frame: DiagnosticoFrame, ecuParams: EcuReadOnlyParams) {
        if (!frame.hasMp48 || frame.fuelState != "GNV") return
        val rpm = frame.effectiveRpm ?: return
        if (rpm < 650.0 || frame.petrolMs <= 0.4) return
        val o2 = frame.obdO2B1S1V ?: return
        if (!o2.isFinite()) return

        val rpmBins = ecuParams.rpmBins ?: DEFAULT_RPM_BINS
        val petrolBins = ecuParams.petrolBins ?: DEFAULT_PETROL_BINS
        val row = petrolBins.indices.minByOrNull { abs(petrolBins[it] - frame.petrolMs) } ?: return
        val col = rpmBins.indices.minByOrNull { abs(rpmBins[it] - rpm) } ?: return

        val steadyTol = maxOf(25.0, 0.02 * rpm)
        val absDrop = abs(frame.rpmPerCycle.toDouble())
        val isSteady = absDrop <= steadyTol
        val regimeQuality = if (isSteady) {
            1.0
        } else {
            val maxDrop = maxOf(150.0, 0.10 * rpm)
            (1.0 - 0.75 * ((absDrop - steadyTol) / (maxDrop - steadyTol).coerceAtLeast(1.0))).coerceIn(0.25, 1.0)
        }

        synchronized(lock) {
            val prev = lastTick
            val sameStationary = prev != null &&
                isSteady &&
                prev.row == row &&
                prev.col == col &&
                abs(o2 - prev.o2V) <= 0.06 &&
                (frame.wallMs <= 0L || prev.wallMs <= 0L || abs(frame.wallMs - prev.wallMs) < 5_000L)
            val streak = if (sameStationary) (prev!!.streak + 1).coerceAtMost(12) else 0
            lastTick = LastO2Tick(row, col, o2, frame.wallMs, streak)

            val baseWeight = if (streak == 0) 1.0 else maxOf(0.05, 0.5.pow(streak.coerceAtMost(8)))
            val weight = if (isSteady) baseWeight else (baseWeight * 0.4).coerceAtLeast(0.05)

            val acc = cellEvidence.getOrPut(row to col) { CellO2Acc() }
            acc.rawCount++
            acc.infoWeightSum += weight
            acc.o2Stat.add(o2, weight)
            acc.regimeStat.add(regimeQuality, weight)
            if (o2 < 0.20) acc.poorWeight += weight
            else if (o2 > 0.75) acc.richWeight += weight
            frame.obdStftPct?.let { acc.stftStat.add(it, weight) }
            frame.obdLtftPct?.let { acc.ltftStat.add(it, weight) }
            if (frame.wallMs > 0L) acc.lastWallMs = maxOf(acc.lastWallMs, frame.wallMs)
        }
    }

    fun observeEvent(event: DiagnosticoEvent) {
        synchronized(lock) {
            if ((event.type == DiagnosticoEventType.APAGOU || event.type == DiagnosticoEventType.QUASE_APAGOU) &&
                event.fuel == "GNV"
            ) {
                stallStarts.add(event.rpmStart to event.antiStalloEnteredBeforeMin)
                if (stallStarts.size > 200) stallStarts.removeAt(0)
            }
            if (event.type == DiagnosticoEventType.VOLTA_AUTOMATICA_GASOLINA &&
                event.voltaGasolinaTrigger == VoltaGasolinaTrigger.PRESSAO_ABAIXO_DO_LIMIAR
            ) {
                voltaLowPressCount++
                event.pressureDiffBar?.let { if (it < voltaMinDiffBar) voltaMinDiffBar = it }
            }
        }
    }

    private fun confidenceLabel(pct: Int): String = when {
        pct >= 75 -> "ALTA"
        pct >= 50 -> "MEDIA"
        else -> "BAIXA"
    }

    fun suggestions(ecuParams: EcuReadOnlyParams): List<DiagnosticoSuggestion> =
        suggestions(ecuParams, equivalenceReport = null, realtimeIntelligence = null)

    fun suggestions(
        ecuParams: EcuReadOnlyParams,
        equivalenceReport: JSONObject?,
    ): List<DiagnosticoSuggestion> = suggestions(ecuParams, equivalenceReport, realtimeIntelligence = null)

    fun suggestions(
        ecuParams: EcuReadOnlyParams,
        equivalenceReport: JSONObject?,
        realtimeIntelligence: JSONObject?,
    ): List<DiagnosticoSuggestion> = synchronized(lock) {
        val out = ArrayList<DiagnosticoSuggestion>()
        val coveredMapCoords = HashSet<Pair<Int, Int>>()
        val rpmBins = ecuParams.rpmBins ?: DEFAULT_RPM_BINS
        val petrolBins = ecuParams.petrolBins ?: DEFAULT_PETROL_BINS
        val physicalAlerts = realtimeIntelligence?.optJSONObject("physicalAlerts")
        val doNotRaiseK = physicalAlerts?.optBoolean("doNotRaiseK", false) == true

        // 0. Alertas físicos reais (Pdiff / saturação tg) — prioridade máxima
        physicalAlerts?.optJSONArray("activeAlerts")?.let { arr ->
            for (i in 0 until arr.length()) {
                val a = arr.optJSONObject(i) ?: continue
                val code = a.optString("code", "ALERTA_FISICO")
                val limitNote = if (a.optBoolean("doNotRaiseK", false)) {
                    "Limite físico (redutor/bico) — NÃO se resolve subindo K."
                } else {
                    a.optString("title")
                }
                out.add(
                    DiagnosticoSuggestion(
                        id = "phys_$code",
                        targetType = "ALERTA_FISICO",
                        parameter = a.optString("title", code),
                        currentValue = String.format(Locale.US, "%.2f %s", a.optDouble("value", 0.0), a.optString("unit")),
                        suggestedValue = if (a.optBoolean("doNotRaiseK", false)) "NÃO subir K" else "Revisar redutor",
                        deltaPct = null,
                        evidenceCount = a.optLong("count", 1L).toInt().coerceAtLeast(1),
                        infoWeight = 1.0,
                        confidencePct = if (a.optString("severity") == "CRITICO") 95 else 75,
                        confidenceLabel = if (a.optString("severity") == "CRITICO") "ALTA" else "MEDIA",
                        evidenceSummary = limitNote,
                        reason = a.optString("message"),
                        readOnly = true,
                    ),
                )
            }
        }

        // 1. Pares casados 1:1 imediatos (Mapa K e Curva K, sem mínimo de contagem)
        if (equivalenceReport != null) {
            val mapCells = equivalenceReport.optJSONArray("mapCells")
            if (mapCells != null) {
                val candidates = ArrayList<JSONObject>()
                for (i in 0 until mapCells.length()) {
                    val c = mapCells.optJSONObject(i) ?: continue
                    if (!c.optBoolean("sufficient", false)) continue
                    val step = if (!c.isNull("stepPct")) c.optDouble("stepPct", 0.0) else 0.0
                    if (abs(step) >= 0.8) candidates += c
                }
                candidates.sortByDescending { it.optInt("confidencePct", 0) * 100.0 + abs(it.optDouble("stepPct", 0.0)) }
                for (c in candidates.take(6)) {
                    val row = c.optInt("row", -1)
                    val col = c.optInt("col", -1)
                    if (row >= 0 && col >= 0) coveredMapCoords += (row to col)
                    val step = c.optDouble("stepPct", 0.0).coerceIn(-MAX_K_STEP_PCT, MAX_K_STEP_PCT)
                    val rawDelta = c.optDouble("rawDeltaPct", step)
                    val curK = if (!c.isNull("currentK")) c.optInt("currentK").toString() else "—"
                    val sugK = if (!c.isNull("suggestedK")) c.optInt("suggestedK").toString()
                    else String.format(Locale.US, "%+.1f%%", step)
                    val pairs = c.optLong("pairCount", 1L).toInt()
                    val iw = c.optDouble("infoWeight", pairs.toDouble())
                    val confPct = c.optInt("confidencePct", 55).coerceIn(5, 100)
                    val confLbl = c.optString("confidence", confidenceLabel(confPct))
                    val dir = if (step > 0) "pobre (subir K)" else "rica (baixar K)"
                    val reasonText = if (doNotRaiseK && step > 0) {
                        String.format(
                            Locale.US,
                            "ATENÇÃO: há limite físico ativo (redutor/bico) — NÃO se resolve subindo K. Par indica %s (%+.1f%%); somente leitura.",
                            dir,
                            step,
                        )
                    } else {
                        String.format(
                            Locale.US,
                            "Par casado imediato indica mistura %s. Passo limitado a ±5%% (%+.1f%%); somente leitura.",
                            dir,
                            step,
                        )
                    }

                    out.add(
                        DiagnosticoSuggestion(
                            id = "pair_k_${row}_${col}",
                            targetType = "MAPA_K",
                            parameter = c.optString("parameter"),
                            currentValue = curK,
                            suggestedValue = if (doNotRaiseK && step > 0) "Aguardar revisão física" else sugK,
                            deltaPct = step,
                            evidenceCount = pairs,
                            infoWeight = iw,
                            confidencePct = confPct,
                            confidenceLabel = confLbl,
                            evidenceSummary = String.format(
                                Locale.US,
                                "%d par(es) casados (peso %.1f) · erro bruto %+.1f%% · %s",
                                pairs,
                                iw,
                                rawDelta,
                                c.optString("o2Confirmation"),
                            ),
                            reason = reasonText,
                            readOnly = true,
                        ),
                    )
                }
            }

            val curvePts = equivalenceReport.optJSONArray("curvePoints")
            if (curvePts != null) {
                val cands = ArrayList<JSONObject>()
                for (i in 0 until curvePts.length()) {
                    val p = curvePts.optJSONObject(i) ?: continue
                    if (!p.optBoolean("sufficient", false)) continue
                    val step = if (!p.isNull("stepPct")) p.optDouble("stepPct", 0.0) else 0.0
                    if (abs(step) >= 0.8) cands += p
                }
                cands.sortByDescending { it.optInt("confidencePct", 0) * 100.0 + abs(it.optDouble("stepPct", 0.0)) }
                for (p in cands.take(4)) {
                    val idx = p.optInt("pointIndex", 0)
                    val step = p.optDouble("stepPct", 0.0).coerceIn(-MAX_K_STEP_PCT, MAX_K_STEP_PCT)
                    val rawDelta = p.optDouble("rawDeltaPct", step)
                    val curF = if (!p.isNull("currentFactor")) String.format(Locale.US, "%.3f", p.optDouble("currentFactor")) else "—"
                    val sugF = if (!p.isNull("suggestedFactor")) String.format(Locale.US, "%.3f", p.optDouble("suggestedFactor"))
                    else String.format(Locale.US, "%+.1f%%", step)
                    val pairs = p.optLong("pairCount", 1L).toInt()
                    val iw = p.optDouble("infoWeight", pairs.toDouble())
                    val confPct = p.optInt("confidencePct", 55).coerceIn(5, 100)
                    val confLbl = p.optString("confidence", confidenceLabel(confPct))

                    out.add(
                        DiagnosticoSuggestion(
                            id = "pair_curve_$idx",
                            targetType = "CURVA_K",
                            parameter = p.optString("parameter"),
                            currentValue = curF,
                            suggestedValue = sugF,
                            deltaPct = step,
                            evidenceCount = pairs,
                            infoWeight = iw,
                            confidencePct = confPct,
                            confidenceLabel = confLbl,
                            evidenceSummary = String.format(
                                Locale.US,
                                "%d par(es) casados (peso %.1f) · erro bruto %+.1f%% · %s",
                                pairs,
                                iw,
                                rawDelta,
                                p.optString("o2Confirmation"),
                            ),
                            reason = String.format(
                                Locale.US,
                                "Equivalência imediata por tempo de injeção. Passo limitado a ±5%% (%+.1f%%); somente leitura.",
                                step,
                            ),
                            readOnly = true,
                        ),
                    )
                }
            }
        }

        // 2. Fallback imediato por O2 quando a célula ainda não teve par casado na gasolina (SEM mínimo N=30!)
        val o2Candidates = cellEvidence.entries
            .filter { (coord, acc) -> coord !in coveredMapCoords && acc.infoWeightSum > 0.0 }
            .sortedByDescending { it.value.infoWeightSum }

        for ((coord, acc) in o2Candidates) {
            val (row, col) = coord
            val wTot = acc.infoWeightSum.coerceAtLeast(0.05)
            val poorShare = acc.poorWeight / wTot
            val richShare = acc.richWeight / wTot
            val meanO2 = acc.o2Stat.mean
            val meanStft = if (acc.stftStat.rawCount > 0) acc.stftStat.mean else null
            val meanLtft = if (acc.ltftStat.rawCount > 0) acc.ltftStat.mean else null

            val rawDeltaPct = when {
                poorShare >= 0.50 || (meanO2 < 0.20 && (meanStft == null || meanStft > 2.0)) ->
                    (2.5 + 2.5 * ((0.35 - meanO2) / 0.35).coerceIn(0.0, 1.0)).coerceIn(1.0, MAX_K_STEP_PCT)
                richShare >= 0.50 || (meanO2 > 0.75 && (meanStft == null || meanStft < -2.0)) ->
                    -(2.5 + 2.5 * ((meanO2 - 0.65) / 0.35).coerceIn(0.0, 1.0)).coerceIn(1.0, MAX_K_STEP_PCT)
                else -> 0.0
            }
            if (abs(rawDeltaPct) < 1.0) continue

            // Confiança pela qualidade do sinal O2/STFT e regime (nunca pela contagem!)
            val regimeQ = acc.regimeStat.mean.coerceIn(0.25, 1.0)
            val o2StrengthQ = when {
                rawDeltaPct > 0 -> ((0.35 - meanO2) / 0.30).coerceIn(0.35, 1.0)
                else -> ((meanO2 - 0.65) / 0.30).coerceIn(0.35, 1.0)
            }
            val stftAgreeQ = when {
                meanStft == null -> 0.58
                (rawDeltaPct > 0 && meanStft > 2.0) || (rawDeltaPct < 0 && meanStft < -2.0) -> 0.96
                (rawDeltaPct > 0 && meanStft < -3.0) || (rawDeltaPct < 0 && meanStft > 3.0) -> 0.20
                else -> 0.68
            }
            val stabQ = if (acc.o2Stat.rawCount <= 1L) 0.70 else (1.0 - (acc.o2Stat.stdDev() / 0.30)).coerceIn(0.30, 1.0)
            // Peso menor porque falta o par de gasolina ainda (só O2)
            val rawConf = (0.30 * regimeQ + 0.30 * o2StrengthQ + 0.25 * stftAgreeQ + 0.15 * stabQ) * 0.88
            val confPct = (rawConf * 100.0).roundToInt().coerceIn(25, 92)
            val confLbl = confidenceLabel(confPct)

            val currentK = ecuParams.kMapGrid?.getOrNull(row)?.getOrNull(col)
            val suggestedK = currentK?.let { cur ->
                val rawTarget = (cur * (1.0 + rawDeltaPct / 100.0)).roundToInt()
                val clamped = if (rawDeltaPct > 0) maxOf(cur + 1, rawTarget) else minOf(cur - 1, rawTarget)
                clamped.coerceIn(50, 250)
            }
            val rpmLabel = rpmBins.getOrNull(col) ?: col
            val msLabel = petrolBins.getOrNull(row) ?: row.toDouble()
            val direction = if (rawDeltaPct > 0) "pobre" else "rica"
            val pctFmt = String.format(Locale.US, "%+.1f%%", rawDeltaPct)

            out.add(
                DiagnosticoSuggestion(
                    id = "k_${row}_${col}",
                    targetType = "MAPA_K",
                    parameter = String.format(Locale.US, "Mapa K [%d,%d] (%d rpm · %.1f ms)", row + 1, col + 1, rpmLabel, msLabel),
                    currentValue = currentK?.toString() ?: "—",
                    suggestedValue = suggestedK?.toString() ?: pctFmt,
                    deltaPct = rawDeltaPct,
                    evidenceCount = acc.rawCount,
                    infoWeight = acc.infoWeightSum,
                    confidencePct = confPct,
                    confidenceLabel = confLbl,
                    evidenceSummary = String.format(
                        Locale.US,
                        "%d leitura(s) no GNV (peso %.1f · O2 %.2f V%s%s)",
                        acc.rawCount,
                        acc.infoWeightSum,
                        meanO2,
                        meanStft?.let { String.format(Locale.US, ", STFT1 %+.1f%%", it) } ?: "",
                        meanLtft?.let { String.format(Locale.US, ", LTFT1 %+.1f%%", it) } ?: "",
                    ),
                    reason = if (doNotRaiseK && rawDeltaPct > 0) {
                        "ATENÇÃO: limite físico ativo (redutor/bico) — NÃO se resolve subindo K. Sonda O2 primária indica mistura $direction ($pctFmt); somente leitura."
                    } else {
                        "Sonda O2 primária imediata indica mistura $direction nesta célula (sem par de gasolina ainda). Passo ±5% ($pctFmt); somente leitura."
                    },
                    readOnly = true,
                ),
            )
            if (out.size >= 10) break
        }

        // 3. Sugestão de Anti-apagão [0] a partir da 1ª queda acima do limite (sem mínimo de 3!)
        val anti0 = ecuParams.antiStallo?.getOrNull(0)
        if (stallStarts.isNotEmpty() && anti0 != null && anti0 > 0) {
            val aboveList = stallStarts.filter { it.first > anti0 }
            val pctAbove = (aboveList.size * 100.0) / stallStarts.size
            if (aboveList.isNotEmpty() && pctAbove >= 50.0) {
                val sorted = stallStarts.map { it.first }.sorted()
                val p90 = sorted[((sorted.size - 1) * 0.90).roundToInt()]
                val targetRpm = (((p90 + 99.0) / 100.0).toInt() * 100).coerceIn(anti0 + 100, 2000)
                val maxExcess = aboveList.maxOf { it.first - anti0 }
                val lateRatio = aboveList.count { !it.second }.toDouble() / aboveList.size
                val confPct = ((0.55 + 0.25 * (maxExcess / 400.0).coerceIn(0.0, 1.0) + 0.20 * lateRatio) * 100.0)
                    .roundToInt().coerceIn(50, 96)
                out.add(
                    DiagnosticoSuggestion(
                        id = "anti_stallo_0",
                        targetType = "ANTI_APAGAO",
                        parameter = "ANTI_STALLO[0] (rotação máxima do anti-apagão)",
                        currentValue = "$anti0 rpm",
                        suggestedValue = "$targetRpm rpm",
                        deltaPct = null,
                        evidenceCount = stallStarts.size,
                        infoWeight = stallStarts.size.toDouble(),
                        confidencePct = confPct,
                        confidenceLabel = confidenceLabel(confPct),
                        evidenceSummary = String.format(
                            Locale.US,
                            "%d de %d quedas (%.0f%%) começaram acima de %d rpm",
                            aboveList.size,
                            stallStarts.size,
                            pctAbove,
                            anti0,
                        ),
                        reason = "A proteção anti-apagão está entrando tarde porque o limite atual ($anti0 rpm) está abaixo do início das quedas.",
                        readOnly = true,
                    ),
                )
            }
        }

        // 4. Sugestão informativa para volta automática à gasolina por pressão baixa (a partir da 1ª)
        if (voltaLowPressCount >= 1 && ecuParams.rifPressDiff0Mbar != null) {
            val curBar = ecuParams.rifPressDiff0Mbar / 1000.0
            val minObs = if (voltaMinDiffBar < 10.0) voltaMinDiffBar else curBar
            val dropFrac = ((curBar - minObs) / curBar.coerceAtLeast(0.5)).coerceIn(0.0, 1.0)
            val confPct = ((0.70 + 0.25 * dropFrac) * 100.0).roundToInt().coerceIn(65, 95)
            out.add(
                DiagnosticoSuggestion(
                    id = "volta_gasolina_pressao",
                    targetType = "VOLTA_GASOLINA",
                    parameter = "RIF_PRESS_DIFF[0] (pressão para voltar à gasolina)",
                    currentValue = String.format(Locale.US, "%.2f bar", curBar),
                    suggestedValue = "Revisar redutor / limiar",
                    deltaPct = null,
                    evidenceCount = voltaLowPressCount,
                    infoWeight = voltaLowPressCount.toDouble(),
                    confidencePct = confPct,
                    confidenceLabel = confidenceLabel(confPct),
                    evidenceSummary = String.format(
                        Locale.US,
                        "%d volta(s) automática(s) à gasolina com pressão diferencial mínima de %.2f bar (< %.2f bar)",
                        voltaLowPressCount,
                        minObs,
                        curBar,
                    ),
                    reason = "Verifique pressão do redutor/filtro antes de baixar o limiar de troca para gasolina.",
                    readOnly = true,
                ),
            )
        }

        // 5. Avisos de guarda anti-dupla-correção (Mapa K local × Curva K global MUL_ACT 0x0161)
        realtimeIntelligence?.optJSONObject("layerSeparation")?.optJSONArray("warnings")?.let { arr ->
            for (i in 0 until minOf(arr.length(), 4)) {
                val w = arr.optJSONObject(i) ?: continue
                out.add(
                    DiagnosticoSuggestion(
                        id = "anti_double_${i}_${w.optString("sourceLayer")}",
                        targetType = "ANTI_DUPLA_CORRECAO",
                        parameter = "Anti-dupla-correção (${w.optString("bandLabel")})",
                        currentValue = w.optString("sourceLayer"),
                        suggestedValue = "Não repetir em ${w.optString("blockedLayer")}",
                        deltaPct = null,
                        evidenceCount = 1,
                        infoWeight = 1.0,
                        confidencePct = 85,
                        confidenceLabel = "ALTA",
                        evidenceSummary = "Separação Mapa K local × Curva K global (MUL_ACT 0x0161)",
                        reason = w.optString("message"),
                        readOnly = true,
                    ),
                )
            }
        }

        // 6. Degraus bruscos no Mapa K (|K[c+1] - K[c]| > 8) com rampa suavizada
        realtimeIntelligence?.optJSONObject("kMapSteps")?.optJSONArray("steps")?.let { arr ->
            for (i in 0 until minOf(arr.length(), 4)) {
                val st = arr.optJSONObject(i) ?: continue
                out.add(
                    DiagnosticoSuggestion(
                        id = "k_step_${st.optInt("row")}_${st.optInt("colLeft")}",
                        targetType = "MAPA_K_DEGRAU",
                        parameter = String.format(
                            Locale.US,
                            "Degrau Mapa K (%.1f ms · %d→%d rpm)",
                            st.optDouble("petrolMs", 0.0),
                            st.optInt("rpmLeft", 0),
                            st.optInt("rpmRight", 0),
                        ),
                        currentValue = "${st.optInt("kLeft")} → ${st.optInt("kRight")}",
                        suggestedValue = "Rampa suavizada (≤ 8 pts)",
                        deltaPct = null,
                        evidenceCount = 1,
                        infoWeight = 1.0,
                        confidencePct = if (st.optString("severity") == "ALTO") 90 else 80,
                        confidenceLabel = "ALTA",
                        evidenceSummary = "Salto de ${st.optInt("absJump")} pts entre colunas adjacentes de RPM",
                        reason = st.optString("plainSummary"),
                        readOnly = true,
                    ),
                )
            }
        }

        out
    }
}
