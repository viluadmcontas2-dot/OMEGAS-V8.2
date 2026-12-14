package com.omegas.prohub.diagnostico

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class DiagnosticoWelfordAndChangelogTest {

    @Test
    fun welfordMatchesExactMeanStdDevAndPersistsAcrossReload() {
        val values = listOf(2.8, 3.0, 3.2, 3.1, 2.9, 3.4, 2.7, 3.1)
        val w = WelfordStat()
        values.forEach { w.add(it) }
        val expectedMean = values.average()
        val expectedVar = values.sumOf { (it - expectedMean) * (it - expectedMean) } / (values.size - 1)
        assertEquals(expectedMean, w.mean, 1e-9)
        assertEquals(expectedVar, w.variance(), 1e-9)

        val tmpFile = Files.createTempFile("baseline", ".json").toFile()
        try {
            val store = GasolineBaselineStore(tmpFile)
            values.forEachIndexed { idx, p ->
                store.observe(
                    DiagnosticoFrame(
                        wallMs = 1_000L + idx * 200L,
                        elapsedMs = 1_000L + idx * 200L,
                        hasMp48 = true,
                        rpm = 1800,
                        rpmPerCycle = -5,
                        mapBar = 0.42,
                        petrolMs = p,
                        waterC = 85,
                        fuelState = "GASOLINA",
                        obdConnected = true,
                        obdO2B1S1V = 0.45,
                    ),
                )
            }
            store.save()

            val reloaded = GasolineBaselineStore(tmpFile)
            val cmp = reloaded.compare(rpm = 1800.0, mapBar = 0.42, petrolMs = 3.8)
            assertNotNull(cmp)
            assertEquals(expectedMean, cmp!!.getDouble("gasolinePetrolMsMean"), 1e-6)
            assertEquals(8L, cmp.getLong("gasolineSamples"))
        } finally {
            tmpFile.delete()
        }
    }

    @Test
    fun changelogTracksParameterChangesAndComputesComparableRpmMapVerdict() {
        val dir = Files.createTempDirectory("mudancas").toFile()
        try {
            val tracker = ParameterChangelogTracker(dir, minSamplesPerSide = 10L)
            // Leitura inicial
            val ch0 = tracker.onParametersRead(mapOf("RIF_PRESS_DIFF[0]" to "1.05"), wallMs = 1_000L)
            assertTrue(ch0.isEmpty())

            val cfg = VehicleConfig()
            // 12 amostras antes em célula 2000 rpm / 0.50 bar + 1 volta automática à gasolina
            var t = 1_000L
            repeat(12) {
                val f = DiagnosticoFrame(
                    wallMs = t, elapsedMs = t, hasMp48 = true,
                    rpm = 2050, mapBar = 0.52, petrolMs = 4.0, gasMs = 4.4,
                    fuelState = "GNV", obdConnected = true, obdO2B1S1V = 0.14, obdStftPct = 8.0,
                )
                tracker.observeFrame(f, DiagnosticoMetrics.compute(f, cfg, 0.0, listOf(0.14), null))
                t += 1_000L
            }
            tracker.observeEvent(
                DiagnosticoEvent(
                    id = "v1", type = DiagnosticoEventType.VOLTA_AUTOMATICA_GASOLINA,
                    wallMs = t, elapsedMs = t, windowStartWallMs = 0L, windowEndWallMs = t,
                    fuel = "GASOLINA", rpmStart = 2050.0, rpmMin = 2000.0, dRpmDt = 0.0,
                    mapBar = 0.52, petrolMs = 4.0, gasMs = null, gasPetrolRatio = null,
                    kCellRow = null, kCellCol = null, kCellValue = null,
                    antiStalloEnteredBeforeMin = false, gasPressureAbsBar = 1.4,
                    pressureDiffBar = 0.90, waterC = 82.0, gasC = 35.0, levelRaw = 100,
                    voltageV = 13.8, obdO2V = 0.14, obdPedalPct = 20.0, obdTpsPct = 20.0,
                    obdSpeedKmh = 50.0, obdTimingDeg = 20.0, obdStftPct = 8.0, obdLtftPct = 1.0,
                    obdLoadPct = 40.0, obdTorqueKgfm = 3.8,
                    voltaGasolinaTrigger = VoltaGasolinaTrigger.PRESSAO_ABAIXO_DO_LIMIAR,
                    causeCode = "PRESSAO_ABAIXO_DO_LIMIAR", causeText = "pressão baixa",
                ),
            )

            // Mudança 1: RIF_PRESS_DIFF[0] 1.05 -> 0.70
            val ch1 = tracker.onParametersRead(mapOf("RIF_PRESS_DIFF[0]" to "0.70"), wallMs = t + 1_000L)
            assertEquals(1, ch1.size)

            // Sem amostras suficientes depois -> dados insuficientes
            val insufficient = tracker.computeEffects().first()
            assertFalse(insufficient.sufficientData)
            assertTrue(insufficient.verdict.contains("dados insuficientes"))

            // 12 amostras depois na MESMA célula rpm×MAP
            t += 2_000L
            repeat(12) {
                val f = DiagnosticoFrame(
                    wallMs = t, elapsedMs = t, hasMp48 = true,
                    rpm = 2050, mapBar = 0.52, petrolMs = 4.0, gasMs = 4.5,
                    fuelState = "GNV", obdConnected = true, obdO2B1S1V = 0.55, obdStftPct = 1.0,
                )
                tracker.observeFrame(f, DiagnosticoMetrics.compute(f, cfg, 0.0, listOf(0.55), null))
                t += 1_000L
            }
            val sufficient = tracker.computeEffects().first()
            assertTrue(sufficient.sufficientData)
            assertTrue(sufficient.verdict.contains("RIF_PRESS_DIFF[0] 1.05→0.70"))
            assertTrue(sufficient.verdict.contains("volta à gasolina"))
            assertTrue(java.io.File(dir, "changelog.jsonl").isFile)
        } finally {
            dir.deleteRecursively()
        }
    }
}
