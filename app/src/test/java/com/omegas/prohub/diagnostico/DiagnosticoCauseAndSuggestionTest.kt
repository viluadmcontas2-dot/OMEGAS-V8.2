package com.omegas.prohub.diagnostico

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticoCauseAndSuggestionTest {

    private fun baseFrame(
        rpm: Int = 1400,
        petrolMs: Double = 9.0,
        diffBar: Double = 1.60,
        volt: Double = 13.8,
        o2V: Double? = null,
        stft: Double? = null,
        fuel: String = "GNV",
    ) = DiagnosticoFrame(
        wallMs = 1_700_000_000_000L,
        elapsedMs = 10_000L,
        hasMp48 = true,
        rpm = rpm,
        mapBar = 0.65,
        petrolMs = petrolMs,
        gasMs = petrolMs * 1.1,
        pressureDiffBar = diffBar,
        ecuVoltageV = volt,
        fuelState = fuel,
        obdConnected = o2V != null,
        obdO2B1S1V = o2V,
        obdStftPct = stft,
    )

    @Test
    fun causeRulesIdentifyAllSpecificPhysicalRootCauses() {
        // 1. Anti-apagão tarde (1250 < 1400 e não entrou antes do mínimo)
        val (c1, m1) = DiagnosticoCauseAnalyzer.analyzeCause(
            eventType = DiagnosticoEventType.QUASE_APAGOU,
            preWindow = listOf(baseFrame(rpm = 1450)),
            postWindow = emptyList(),
            triggerFrame = baseFrame(rpm = 520),
            rpmStart = 1450.0,
            rpmMin = 520.0,
            dRpmDt = -600.0,
            antiStalloEnteredBeforeMin = false,
            ecuParams = EcuReadOnlyParams(antiStallo = intArrayOf(1250, 100, 1500, 2, 20)),
            baselineComparison = null,
        )
        assertEquals("ANTI_APAGAO_TARDE", c1)
        assertTrue(m1.contains("1250"))

        // 2. Região pobre (O2 < 0,2 V com petrol_ms 8-11)
        val (c2, m2) = DiagnosticoCauseAnalyzer.analyzeCause(
            eventType = DiagnosticoEventType.RETOMADA_BAIXA,
            preWindow = listOf(baseFrame(rpm = 1100, petrolMs = 9.4, o2V = 0.14)),
            postWindow = emptyList(),
            triggerFrame = baseFrame(rpm = 1100, petrolMs = 9.4, o2V = 0.12),
            rpmStart = 1100.0,
            rpmMin = 1050.0,
            dRpmDt = -50.0,
            antiStalloEnteredBeforeMin = false,
            ecuParams = EcuReadOnlyParams(),
            baselineComparison = null,
        )
        assertEquals("REGIAO_POBRE", c2)
        assertTrue(m2.contains("K baixo"))

        // 3. Rica em baixa estável (O2 > 0,8 V)
        val (c3, _) = DiagnosticoCauseAnalyzer.analyzeCause(
            eventType = DiagnosticoEventType.RETOMADA_BAIXA,
            preWindow = listOf(baseFrame(rpm = 1100, o2V = 0.86)),
            postWindow = emptyList(),
            triggerFrame = baseFrame(rpm = 1100, o2V = 0.88),
            rpmStart = 1100.0,
            rpmMin = 1080.0,
            dRpmDt = 0.0,
            antiStalloEnteredBeforeMin = false,
            ecuParams = EcuReadOnlyParams(),
            baselineComparison = null,
        )
        assertEquals("RICA_EM_BAIXA_ESTAVEL", c3)

        // 4. Pressão de gás baixa (< 1,4 bar)
        val (c4, _) = DiagnosticoCauseAnalyzer.analyzeCause(
            eventType = DiagnosticoEventType.QUASE_APAGOU,
            preWindow = listOf(baseFrame(diffBar = 1.25)),
            postWindow = emptyList(),
            triggerFrame = baseFrame(diffBar = 1.22),
            rpmStart = 1100.0,
            rpmMin = 540.0,
            dRpmDt = -400.0,
            antiStalloEnteredBeforeMin = false,
            ecuParams = EcuReadOnlyParams(),
            baselineComparison = null,
        )
        assertEquals("PRESSAO_GAS_BAIXA", c4)

        // 5. Anomalia de tensão (<12 ou >15,2 V)
        val (c5, _) = DiagnosticoCauseAnalyzer.analyzeCause(
            eventType = DiagnosticoEventType.APAGOU,
            preWindow = listOf(baseFrame(volt = 11.4)),
            postWindow = emptyList(),
            triggerFrame = baseFrame(volt = 11.2),
            rpmStart = 1100.0,
            rpmMin = 0.0,
            dRpmDt = -700.0,
            antiStalloEnteredBeforeMin = false,
            ecuParams = EcuReadOnlyParams(),
            baselineComparison = null,
        )
        assertEquals("ANOMALIA_TENSAO", c5)
    }

    @Test
    fun suggestionEngineRequiresMinimum30SamplesWithO2ClampsStepTo5PctAndSuggestsAntiStallo() {
        val engine = DiagnosticoSuggestionEngine()
        val grid = Array(12) { IntArray(12) { 120 } }
        val params = EcuReadOnlyParams(
            antiStallo = intArrayOf(1250, 100, 1500, 2, 20),
            kMapGrid = grid,
            rpmBins = intArrayOf(850, 1350, 1850, 2500, 3000, 3500, 4000, 4500, 5000, 5500, 6000, 6500),
            petrolBins = doubleArrayOf(2.0, 2.5, 3.0, 3.5, 4.5, 6.0, 8.0, 10.0, 12.0, 14.0, 16.0, 18.0),
        )

        // 29 amostras não pode gerar sugestão
        repeat(29) {
            engine.observeFrame(baseFrame(rpm = 1850, petrolMs = 8.0, o2V = 0.12, stft = 10.0), params)
        }
        assertTrue(engine.suggestions(params).none { it.targetType == "MAPA_K" })

        // 30ª amostra libera sugestão com passo <= ±5% (120 -> <= 126)
        engine.observeFrame(baseFrame(rpm = 1850, petrolMs = 8.0, o2V = 0.12, stft = 10.0), params)
        val kSug = engine.suggestions(params).first { it.targetType == "MAPA_K" }
        assertTrue(kSug.readOnly)
        assertEquals(30, kSug.evidenceCount)
        assertTrue(kSug.deltaPct!! in -5.0..5.0)
        val suggestedInt = kSug.suggestedValue.toInt()
        assertTrue("Passo excedeu 5%: 120 -> $suggestedInt", suggestedInt in 121..126)

        // Quedas começando acima de 1250 rpm -> sugere subir ANTI_STALLO[0]
        repeat(4) { idx ->
            engine.observeEvent(
                DiagnosticoEvent(
                    id = "s$idx", type = DiagnosticoEventType.QUASE_APAGOU,
                    wallMs = 1000L + idx, elapsedMs = 1000L + idx,
                    windowStartWallMs = 0L, windowEndWallMs = 5000L,
                    fuel = "GNV", rpmStart = 1520.0, rpmMin = 510.0, dRpmDt = -500.0,
                    mapBar = 0.35, petrolMs = 2.5, gasMs = 3.0, gasPetrolRatio = 1.2,
                    kCellRow = 1, kCellCol = 1, kCellValue = 120,
                    antiStalloEnteredBeforeMin = false,
                    gasPressureAbsBar = 2.0, pressureDiffBar = 1.65,
                    waterC = 82.0, gasC = 35.0, levelRaw = 100, voltageV = 13.8,
                    obdO2V = 0.15, obdPedalPct = 0.0, obdTpsPct = 4.0, obdSpeedKmh = 15.0,
                    obdTimingDeg = 12.0, obdStftPct = 5.0, obdLtftPct = 2.0, obdLoadPct = 25.0,
                    obdTorqueKgfm = 2.4, voltaGasolinaTrigger = null,
                    causeCode = "ANTI_APAGAO_TARDE", causeText = "tarde",
                ),
            )
        }
        val antiSug = engine.suggestions(params).first { it.targetType == "ANTI_APAGAO" }
        assertEquals("1250 rpm", antiSug.currentValue)
        assertEquals("1600 rpm", antiSug.suggestedValue)
        assertEquals(4, antiSug.evidenceCount)
    }
}
