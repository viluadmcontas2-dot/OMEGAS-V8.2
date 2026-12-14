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
        rpmPerCycle: Int = 0,
        wallMs: Long = 1_700_000_000_000L,
    ) = DiagnosticoFrame(
        wallMs = wallMs,
        elapsedMs = 10_000L,
        hasMp48 = true,
        rpm = rpm,
        rpmPerCycle = rpmPerCycle,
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
    fun suggestionEngineEmitsImmediateSuggestionsWithoutMinimumCountAndScoresQuality() {
        val engine = DiagnosticoSuggestionEngine()
        val grid = Array(12) { IntArray(12) { 120 } }
        val rpmBins = intArrayOf(850, 1350, 1850, 2500, 3000, 3500, 4000, 4500, 5000, 5500, 6000, 6500)
        val petrolBins = doubleArrayOf(2.0, 2.5, 3.0, 3.5, 4.5, 6.0, 8.0, 10.0, 12.0, 14.0, 16.0, 18.0)
        val params = EcuReadOnlyParams(
            antiStallo = intArrayOf(1250, 100, 1500, 2, 20),
            kMapGrid = grid,
            rpmBins = rpmBins,
            petrolBins = petrolBins,
            kCurveFactors = DoubleArray(30) { 1.0 },
            kCurvePetrolAxis = DoubleArray(30) { 1.5 + it * 0.5 },
        )

        // 1º tick O2 pobre já gera sugestão imediata (sem esperar N=30!)
        engine.observeFrame(baseFrame(rpm = 1850, petrolMs = 8.0, o2V = 0.12, stft = 10.0), params)
        val firstSug = engine.suggestions(params).first { it.targetType == "MAPA_K" }
        assertTrue(firstSug.readOnly)
        assertEquals(1, firstSug.evidenceCount)
        assertTrue(firstSug.confidencePct in 25..95)
        assertTrue(firstSug.deltaPct!! in -5.0..5.0)
        val suggestedInt = firstSug.suggestedValue.toInt()
        assertTrue("Passo excedeu 5%: 120 -> $suggestedInt", suggestedInt in 121..126)

        // Desduplicação estacionária: 40 ticks idênticos devem ter infoWeight muito menor que 40
        repeat(40) { idx ->
            engine.observeFrame(
                baseFrame(rpm = 1850, petrolMs = 8.0, o2V = 0.12, stft = 10.0, wallMs = 1_700_000_001_000L + idx * 500L),
                params,
            )
        }
        val dedupSug = engine.suggestions(params).first { it.targetType == "MAPA_K" }
        assertTrue("Peso desduplicado deve ser < 5.0 (atual=${dedupSug.infoWeight})", dedupSug.infoWeight < 5.0)

        // Pares casados 1:1 (gasolina + GNV) têm prioridade e geram MAPA_K + CURVA_K imediatos
        val gen = EquivalenceCorrectionGenerator()
        gen.observeFrame(baseFrame(rpm = 2500, petrolMs = 4.5, fuel = "GASOLINA", o2V = 0.45), null, "r1")
        gen.observeFrame(baseFrame(rpm = 2500, petrolMs = 4.86, fuel = "GNV", o2V = 0.15, stft = 8.0), null, "r1")
        val eqReport = gen.generateReportJson(params, "r1")
        val combined = engine.suggestions(params, eqReport)
        assertTrue(combined.any { it.id.startsWith("pair_k_") && it.confidencePct >= 70 })
        assertTrue(combined.any { it.targetType == "CURVA_K" && it.deltaPct!! in -5.0..5.0 })

        // 1ª queda acima de 1250 rpm já sugere subir ANTI_STALLO[0] (sem mínimo de 3!)
        engine.observeEvent(
            DiagnosticoEvent(
                id = "s1", type = DiagnosticoEventType.QUASE_APAGOU,
                wallMs = 1000L, elapsedMs = 1000L,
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
        val antiSug = engine.suggestions(params, eqReport).first { it.targetType == "ANTI_APAGAO" }
        assertEquals("1250 rpm", antiSug.currentValue)
        assertEquals("1600 rpm", antiSug.suggestedValue)
        assertEquals(1, antiSug.evidenceCount)
        assertTrue(antiSug.confidencePct in 50..96)
    }
}
