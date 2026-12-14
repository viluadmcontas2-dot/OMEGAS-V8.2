package com.omegas.prohub.diagnostico

import org.json.JSONObject
import java.util.Locale

/**
 * Classificação causal baseada estritamente em dados medidos e parâmetros lidos (somente leitura).
 * Nunca inventa números; quando falta dado, diz exatamente o que faltou.
 */
object DiagnosticoCauseAnalyzer {

    fun classifyVoltaGasolina(
        preWindow: List<DiagnosticoFrame>,
        @Suppress("UNUSED_PARAMETER") postWindow: List<DiagnosticoFrame>,
        triggerFrame: DiagnosticoFrame,
        ecuParams: EcuReadOnlyParams,
    ): Pair<VoltaGasolinaTrigger, String> {
        val nearPre = preWindow.filter { triggerFrame.elapsedMs - it.elapsedMs <= 3_500L }
            .ifEmpty { listOf(triggerFrame) }

        val minDiffBar = nearPre.filter { it.hasMp48 }.minOfOrNull { it.pressureDiffBar }
        val minGasAbsBar = nearPre.filter { it.hasMp48 }.minOfOrNull { it.gasPressureAbsBar }
        val maxGasAbsBar = nearPre.filter { it.hasMp48 }.maxOfOrNull { it.gasPressureAbsBar }
        val pressureDropBar = if (minGasAbsBar != null && maxGasAbsBar != null) maxGasAbsBar - minGasAbsBar else null
        val minWaterC = nearPre.mapNotNull { it.effectiveWaterC }.minOrNull()
        val maxLevelRaw = nearPre.mapNotNull { it.levelRaw }.maxOrNull()
        val minRpmPerCycle = nearPre.filter { it.hasMp48 }.minOfOrNull { it.rpmPerCycle }
        val voltages = nearPre.mapNotNull { it.effectiveVoltageV }
        val minV = voltages.minOrNull()
        val maxV = voltages.maxOrNull()
        val hasDtc = nearPre.any { it.obdDtcCodes.isNotEmpty() } || triggerFrame.obdDtcCodes.isNotEmpty()

        // 1. Pressão abaixo do limiar RIF_PRESS_DIFF[0] por >= TEMPO_RITORNO_BENZINA s
        val rif0Mbar = ecuParams.rifPressDiff0Mbar
        val tempoS = ecuParams.tempoRitornoBenzinaS
        if (rif0Mbar != null && minDiffBar != null && tempoS != 255) {
            val rif0Bar = rif0Mbar / 1000.0
            val belowFrames = nearPre.filter { it.hasMp48 && it.pressureDiffBar < rif0Bar }
            val durationBelowS = if (belowFrames.size >= 2) {
                (belowFrames.last().elapsedMs - belowFrames.first().elapsedMs) / 1000.0
            } else if (belowFrames.size == 1) 0.1 else 0.0
            val requiredS = (tempoS ?: 0).toDouble()
            if (minDiffBar < rif0Bar && (durationBelowS >= requiredS || (requiredS == 0.0 && belowFrames.isNotEmpty()))) {
                return VoltaGasolinaTrigger.PRESSAO_ABAIXO_DO_LIMIAR to
                    String.format(
                        Locale.US,
                        "Pressão diferencial do gás caiu a %.2f bar (< limiar lido %.2f bar de RIF_PRESS_DIFF[0]) por %.1f s (espera configurada: %s s).",
                        minDiffBar,
                        rif0Bar,
                        durationBelowS,
                        tempoS?.toString() ?: "—",
                    )
            }
        }

        // 2. Tanque baixo / reserva / pressão do cilindro caindo
        if ((maxLevelRaw != null && maxLevelRaw >= 252) ||
            (minGasAbsBar != null && minGasAbsBar < 1.30 && pressureDropBar != null && pressureDropBar >= 0.30)
        ) {
            val levelTxt = maxLevelRaw?.let { if (it >= 252) "nível em reserva ($it/255)" else "nível=$it" } ?: "nível —"
            val pressTxt = minGasAbsBar?.let { String.format(Locale.US, "pressão abs %.2f bar", it) } ?: "pressão —"
            return VoltaGasolinaTrigger.TANQUE_BAIXO to
                "Cilindro vazio ou pressão caindo ($levelTxt, $pressTxt)."
        }

        // 3. Redutor frio
        val tempLimC = ecuParams.tempRidCambioC
        val refTempC = tempLimC ?: 35
        if (minWaterC != null && minWaterC < refTempC) {
            val origemLim = if (tempLimC != null) "limiar lido TEMP_RID_CAMBIO=${tempLimC}°C" else "referência 35°C (TEMP_RID_CAMBIO não lido)"
            return VoltaGasolinaTrigger.REDUTOR_FRIO to
                String.format(Locale.US, "Temperatura do redutor/água em %.0f°C (< %s).", minWaterC, origemLim)
        }

        // 4. Anti-apagão com gas_raw=0 e queda de rpm
        val antiStallWindow = nearPre.filter { triggerFrame.elapsedMs - it.elapsedMs <= 1_500L }
        val hadAntiStallZero = antiStallWindow.any { it.hasMp48 && it.fuelState == "GNV" && it.gasRaw == 0 && it.petrolRaw > 0 }
        if (hadAntiStallZero && (minRpmPerCycle != null && minRpmPerCycle <= -30)) {
            return VoltaGasolinaTrigger.ANTI_APAGAO to
                "Proteção anti-apagão cortou o gás (gas_raw=0) durante queda brusca (${minRpmPerCycle} rpm/ciclo)."
        }

        // 5. Falha/erro da central ou tensão fora da faixa
        if ((minV != null && minV < 11.5) || (maxV != null && maxV > 15.2) || hasDtc || !triggerFrame.plausible) {
            val parts = buildList {
                if (minV != null && minV < 11.5) add(String.format(Locale.US, "tensão baixa %.1f V", minV))
                if (maxV != null && maxV > 15.2) add(String.format(Locale.US, "tensão alta %.1f V", maxV))
                if (hasDtc) add("códigos OBD: ${triggerFrame.obdDtcCodes.joinToString(",")}")
                if (!triggerFrame.plausible) add("quadro da central fora da faixa")
            }
            return VoltaGasolinaTrigger.FALHA_CENTRAL to
                "Falha elétrica ou erro da central (${parts.joinToString("; ")})."
        }

        // 6. INDETERMINADO com números que faltaram
        val missing = buildList {
            if (rif0Mbar == null) add("RIF_PRESS_DIFF[0]")
            if (tempoS == null) add("TEMPO_RITORNO_BENZINA")
            if (minDiffBar == null) add("pressão diferencial")
            if (minWaterC == null) add("temperatura do redutor")
            if (maxLevelRaw == null) add("nível do tanque")
        }
        val measured = String.format(
            Locale.US,
            "Press.dif. mín=%s bar, água=%s°C, nível=%s, rpm/ciclo=%s",
            minDiffBar?.let { String.format(Locale.US, "%.2f", it) } ?: "—",
            minWaterC?.let { String.format(Locale.US, "%.0f", it) } ?: "—",
            maxLevelRaw?.toString() ?: "—",
            minRpmPerCycle?.toString() ?: "—",
        )
        val missingTxt = if (missing.isEmpty()) "nenhuma condição cruzou o limiar lido" else "faltaram: ${missing.joinToString(", ")}"
        return VoltaGasolinaTrigger.INDETERMINADO to "Causa indeterminada ($measured; $missingTxt)."
    }

    fun analyzeCause(
        eventType: DiagnosticoEventType,
        preWindow: List<DiagnosticoFrame>,
        postWindow: List<DiagnosticoFrame>,
        triggerFrame: DiagnosticoFrame,
        rpmStart: Double,
        rpmMin: Double,
        dRpmDt: Double,
        antiStalloEnteredBeforeMin: Boolean,
        ecuParams: EcuReadOnlyParams,
        baselineComparison: JSONObject?,
    ): Pair<String, String> {
        if (eventType == DiagnosticoEventType.VOLTA_AUTOMATICA_GASOLINA) {
            val (trigger, text) = classifyVoltaGasolina(preWindow, postWindow, triggerFrame, ecuParams)
            return trigger.name to text
        }

        val nearFrames = (preWindow.takeLast(12) + triggerFrame + postWindow.take(6))
        val voltages = nearFrames.mapNotNull { it.effectiveVoltageV }
        val minV = voltages.minOrNull()
        val maxV = voltages.maxOrNull()
        if ((minV != null && minV < 12.0) || (maxV != null && maxV > 15.2)) {
            val vVal = if (minV != null && minV < 12.0) minV else maxV!!
            val estado = if (vVal < 12.0) "baixa (<12,0 V)" else "alta (>15,2 V — acima de 14,1 V a central pode desligar o GNV)"
            return "ANOMALIA_TENSAO" to String.format(Locale.US, "Tensão elétrica %s: %.1f V.", estado, vVal)
        }

        val minDiffBar = nearFrames.filter { it.hasMp48 }.minOfOrNull { it.pressureDiffBar }
        if (triggerFrame.fuelState == "GNV" && minDiffBar != null && minDiffBar < 1.40) {
            return "PRESSAO_GAS_BAIXA" to String.format(
                Locale.US,
                "Pressão do gás baixa durante o evento: diferencial de %.2f bar (< 1,40 bar).",
                minDiffBar,
            )
        }

        val anti0 = ecuParams.antiStallo?.getOrNull(0)
        if ((eventType == DiagnosticoEventType.APAGOU || eventType == DiagnosticoEventType.QUASE_APAGOU) &&
            triggerFrame.fuelState == "GNV" &&
            anti0 != null &&
            anti0 > 0 &&
            rpmStart > anti0 &&
            !antiStalloEnteredBeforeMin
        ) {
            return "ANTI_APAGAO_TARDE" to String.format(
                Locale.US,
                "Anti-apagão configurado em %d rpm, mas a queda começou em %.0f rpm; a proteção não entrou antes do mínimo (%.0f rpm).",
                anti0,
                rpmStart,
                rpmMin,
            )
        }

        val o2List = nearFrames.mapNotNull { it.obdO2B1S1V }
        val avgO2 = if (o2List.isNotEmpty()) o2List.average() else null
        val minO2 = o2List.minOrNull()
        if (minO2 != null && minO2 < 0.20) {
            val petrol = triggerFrame.petrolMs
            val kHint = if (petrol in 8.0..11.0) " (T.inj entre 8–11 ms indica K baixo nesta região)" else ""
            return "REGIAO_POBRE" to String.format(
                Locale.US,
                "Mistura pobre: sonda O2 caiu a %.2f V (< 0,20 V) com T.inj %.2f ms%s.",
                minO2,
                petrol,
                kHint,
            )
        }

        if (avgO2 != null && avgO2 > 0.80 && rpmStart < 1500.0) {
            return "RICA_EM_BAIXA_ESTAVEL" to String.format(
                Locale.US,
                "Mistura rica em baixa rotação: sonda O2 em %.2f V (> 0,80 V) a %.0f rpm.",
                avgO2,
                rpmStart,
            )
        }

        val hadRecentCutoff = preWindow.any {
            triggerFrame.elapsedMs - it.elapsedMs <= 2_500L &&
                (it.fuelState == "CUTOFF" || (it.hasMp48 && it.petrolMs <= 0.3 && it.rpm >= 1100))
        }
        if (eventType == DiagnosticoEventType.SAIDA_CORTE ||
            ((eventType == DiagnosticoEventType.APAGOU || eventType == DiagnosticoEventType.QUASE_APAGOU) && hadRecentCutoff)
        ) {
            return "FRAQUEZA_SAIDA_CORTE" to String.format(
                Locale.US,
                "Fraqueza ao voltar do corte de injeção: rotação caiu a %.0f rpm (%.0f rpm/s) logo após T.inj zerar.",
                rpmMin,
                dRpmDt,
            )
        }

        if (baselineComparison != null) {
            val nBase = baselineComparison.optLong("gasolineSamples", 0L)
            val pDelta = baselineComparison.optDouble("petrolMsDelta", Double.NaN)
            val pZ = baselineComparison.optDouble("petrolMsZ", Double.NaN)
            if (nBase >= 10L && pZ.isFinite() && kotlin.math.abs(pZ) >= 2.0) {
                return "DESVIO_BASELINE_GASOLINA" to String.format(
                    Locale.US,
                    "Injeção divergiu %.2f ms da linha de base na gasolina (z=%.1f, n=%d amostras).",
                    pDelta,
                    pZ,
                    nBase,
                )
            }
        }

        if (eventType == DiagnosticoEventType.ACAO_ANTI_APAGAO) {
            return "PROTECAO_ANTI_APAGAO" to String.format(
                Locale.US,
                "Central cortou o gás (gas_raw=0) em %.0f rpm (dRPM/dt=%.0f rpm/s) para segurar o motor na gasolina.",
                rpmStart,
                dRpmDt,
            )
        }

        if (eventType == DiagnosticoEventType.TROCA_COMBUSTIVEL) {
            return "TROCA_COMBUSTIVEL" to String.format(
                Locale.US,
                "Comutação para %s em %.0f rpm, MAP %.2f bar.",
                triggerFrame.fuelState,
                rpmStart,
                triggerFrame.effectiveMapBar ?: 0.0,
            )
        }

        return "INDETERMINADO" to String.format(
            Locale.US,
            "Observado em %s: rpm %.0f→%.0f (%.0f rpm/s), MAP %.2f bar, T.inj %.2f ms, O2 %s V.",
            triggerFrame.fuelState,
            rpmStart,
            rpmMin,
            dRpmDt,
            triggerFrame.effectiveMapBar ?: 0.0,
            triggerFrame.petrolMs,
            avgO2?.let { String.format(Locale.US, "%.2f", it) } ?: "—",
        )
    }
}
