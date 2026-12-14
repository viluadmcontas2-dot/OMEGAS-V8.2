package com.omegas.prohub.diagnostico

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Motor de sugestões (ESTRITAMENTE SOMENTE LEITURA — nunca grava nada na central).
 *
 * Regras:
 * - Célula K: passo limitado a ±5%, mínimo N = 30 amostras com evidência da sonda O2.
 * - Anti-apagão: sugere ajuste (ex.: posição 0 de 1250 -> 1600 rpm) quando há evidência suficiente de quedas começando acima.
 * - Cada sugestão traz contagem de evidências e explicação em português simples.
 */
class DiagnosticoSuggestionEngine {
    companion object {
        const val MIN_CELL_SAMPLES = 30
        const val MAX_K_STEP_PCT = 5.0
        const val MIN_STALL_EVENTS = 3
        private val DEFAULT_RPM_BINS = intArrayOf(850, 1350, 1850, 2500, 3000, 3500, 4000, 4500, 5000, 5500, 6000, 6500)
        private val DEFAULT_PETROL_BINS = doubleArrayOf(2.0, 2.5, 3.0, 3.5, 4.5, 6.0, 8.0, 10.0, 12.0, 14.0, 16.0, 18.0)
    }

    private class CellO2Acc(
        var n: Int = 0,
        var poorCount: Int = 0,
        var richCount: Int = 0,
        var o2Sum: Double = 0.0,
        var stftSum: Double = 0.0,
        var stftN: Int = 0,
    )

    private val lock = Any()
    private val cellEvidence = HashMap<Pair<Int, Int>, CellO2Acc>()
    private val stallStarts = ArrayList<Double>()
    private var voltaLowPressCount = 0
    private var voltaMinDiffBar = Double.MAX_VALUE

    fun observeFrame(frame: DiagnosticoFrame, ecuParams: EcuReadOnlyParams) {
        if (!frame.hasMp48 || frame.fuelState != "GNV") return
        val rpm = frame.effectiveRpm ?: return
        if (rpm < 650.0 || frame.petrolMs <= 0.5) return
        val o2 = frame.obdO2B1S1V ?: return
        val rpmBins = ecuParams.rpmBins ?: DEFAULT_RPM_BINS
        val petrolBins = ecuParams.petrolBins ?: DEFAULT_PETROL_BINS
        val row = petrolBins.indices.minByOrNull { abs(petrolBins[it] - frame.petrolMs) } ?: return
        val col = rpmBins.indices.minByOrNull { abs(rpmBins[it] - rpm) } ?: return

        synchronized(lock) {
            val acc = cellEvidence.getOrPut(row to col) { CellO2Acc() }
            acc.n++
            acc.o2Sum += o2
            if (o2 < 0.20) acc.poorCount++
            else if (o2 > 0.80) acc.richCount++
            frame.obdStftPct?.let {
                acc.stftSum += it
                acc.stftN++
            }
        }
    }

    fun observeEvent(event: DiagnosticoEvent) {
        synchronized(lock) {
            if ((event.type == DiagnosticoEventType.APAGOU || event.type == DiagnosticoEventType.QUASE_APAGOU) &&
                event.fuel == "GNV"
            ) {
                stallStarts.add(event.rpmStart)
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

    fun suggestions(ecuParams: EcuReadOnlyParams): List<DiagnosticoSuggestion> = synchronized(lock) {
        val out = ArrayList<DiagnosticoSuggestion>()
        val rpmBins = ecuParams.rpmBins ?: DEFAULT_RPM_BINS
        val petrolBins = ecuParams.petrolBins ?: DEFAULT_PETROL_BINS

        // 1. Sugestões de células K (N >= 30 e evidência de O2, passo <= ±5%)
        val cellCandidates = cellEvidence.entries
            .filter { it.value.n >= MIN_CELL_SAMPLES }
            .sortedByDescending { it.value.n }

        for ((coord, acc) in cellCandidates) {
            val (row, col) = coord
            val poorShare = acc.poorCount.toDouble() / acc.n
            val richShare = acc.richCount.toDouble() / acc.n
            val meanO2 = acc.o2Sum / acc.n
            val meanStft = if (acc.stftN > 0) acc.stftSum / acc.stftN else null

            val rawDeltaPct = when {
                poorShare >= 0.45 || (meanO2 < 0.28 && (meanStft == null || meanStft > 4.0)) ->
                    (2.0 + poorShare * 4.0).coerceAtMost(MAX_K_STEP_PCT)
                richShare >= 0.45 || (meanO2 > 0.72 && (meanStft == null || meanStft < -4.0)) ->
                    -(2.0 + richShare * 4.0).coerceAtMost(MAX_K_STEP_PCT)
                else -> 0.0
            }
            if (abs(rawDeltaPct) < 1.0) continue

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
                    evidenceCount = acc.n,
                    evidenceSummary = String.format(
                        Locale.US,
                        "N=%d leituras no GNV (O2 médio %.2f V, pobre %.0f%%, rica %.0f%%%s)",
                        acc.n,
                        meanO2,
                        poorShare * 100.0,
                        richShare * 100.0,
                        meanStft?.let { String.format(Locale.US, ", STFT %+.1f%%", it) } ?: "",
                    ),
                    reason = "Sonda O2 indica mistura $direction nesta célula. Passo limitado a ±5% ($pctFmt); sugestão somente leitura.",
                    readOnly = true,
                ),
            )
            if (out.size >= 8) break
        }

        // 2. Sugestão de Anti-apagão [0]
        val anti0 = ecuParams.antiStallo?.getOrNull(0)
        if (stallStarts.size >= MIN_STALL_EVENTS && anti0 != null && anti0 > 0) {
            val above = stallStarts.count { it > anti0 }
            val pctAbove = (above * 100.0) / stallStarts.size
            if (pctAbove >= 50.0) {
                val sorted = stallStarts.sorted()
                val p90 = sorted[((sorted.size - 1) * 0.90).roundToInt()]
                val targetRpm = (((p90 + 99.0) / 100.0).toInt() * 100).coerceIn(anti0 + 100, 2000)
                out.add(
                    DiagnosticoSuggestion(
                        id = "anti_stallo_0",
                        targetType = "ANTI_APAGAO",
                        parameter = "ANTI_STALLO[0] (rotação máxima do anti-apagão)",
                        currentValue = "$anti0 rpm",
                        suggestedValue = "$targetRpm rpm",
                        deltaPct = null,
                        evidenceCount = stallStarts.size,
                        evidenceSummary = String.format(
                            Locale.US,
                            "%d de %d quedas (%.0f%%) começaram acima de %d rpm",
                            above,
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

        // 3. Sugestão informativa para volta automática à gasolina por pressão baixa
        if (voltaLowPressCount >= 2 && ecuParams.rifPressDiff0Mbar != null) {
            val curBar = ecuParams.rifPressDiff0Mbar / 1000.0
            val minObs = if (voltaMinDiffBar < 10.0) voltaMinDiffBar else curBar
            out.add(
                DiagnosticoSuggestion(
                    id = "volta_gasolina_pressao",
                    targetType = "VOLTA_GASOLINA",
                    parameter = "RIF_PRESS_DIFF[0] (pressão para voltar à gasolina)",
                    currentValue = String.format(Locale.US, "%.2f bar", curBar),
                    suggestedValue = "Revisar redutor / limiar",
                    deltaPct = null,
                    evidenceCount = voltaLowPressCount,
                    evidenceSummary = String.format(
                        Locale.US,
                        "%d voltas automáticas à gasolina com pressão diferencial mínima de %.2f bar (< %.2f bar)",
                        voltaLowPressCount,
                        minObs,
                        curBar,
                    ),
                    reason = "Verifique pressão do redutor/filtro antes de baixar o limiar de troca para gasolina.",
                    readOnly = true,
                ),
            )
        }

        out
    }
}
