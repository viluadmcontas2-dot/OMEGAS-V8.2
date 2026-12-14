package com.omegas.prohub.diagnostico

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class DiagnosticoOnlineLearningTest {

    @Test
    fun rlsConvergesAndMergesTwoDevicesAccurately() {
        val rlsA = OnlineRlsRegressor(dim = 3, lambda = 0.999, ridgeAlpha = 0.1)
        val rlsB = OnlineRlsRegressor(dim = 3, lambda = 0.999, ridgeAlpha = 0.1)

        // Verdade: y = 2.0 + 3.5*x1 - 1.2*x2
        for (i in 1..120) {
            val x1 = (i % 11) / 10.0
            val x2 = ((i * 3) % 7) / 6.0
            val y = 2.0 + 3.5 * x1 - 1.2 * x2
            val x = doubleArrayOf(1.0, x1, x2)
            if (i % 2 == 0) rlsA.update(x, y) else rlsB.update(x, y)
        }

        val testX = doubleArrayOf(1.0, 0.7, 0.4)
        val expectedY = 2.0 + 3.5 * 0.7 - 1.2 * 0.4
        assertEquals(expectedY, rlsA.predict(testX), 0.15)
        assertEquals(expectedY, rlsB.predict(testX), 0.15)

        val merged = rlsA.merge(rlsB)
        assertEquals(rlsA.n + rlsB.n, merged.n)
        assertEquals(expectedY, merged.predict(testX), 0.08)
    }

    @Test
    fun pageHinkleyDetectsSustainedDriftWithoutFalsePositives() {
        val ph = PageHinkleyDetector(delta = 0.02, threshold = 1.5, minSamples = 20L)
        repeat(40) {
            assertFalse("Não deveria disparar em erro pequeno", ph.update(0.03))
        }
        var triggered = false
        repeat(20) {
            if (ph.update(0.80)) triggered = true
        }
        assertTrue("Deveria detectar deriva após salto sustentado de resíduo", triggered)
    }

    @Test
    fun welfordMergeMatchesBatchAndPersistsRoundTrip() {
        val partA = listOf(2.1, 2.3, 2.0, 2.4, 2.2)
        val partB = listOf(2.8, 3.0, 2.9, 3.1, 2.7, 3.2)
        val all = partA + partB

        val wA = WelfordStat().apply { partA.forEach { add(it) } }
        val wB = WelfordStat().apply { partB.forEach { add(it) } }
        val wBatch = WelfordStat().apply { all.forEach { add(it) } }
        val wMerged = wA.merge(wB)

        assertEquals(wBatch.n, wMerged.n)
        assertEquals(wBatch.mean, wMerged.mean, 1e-12)
        assertEquals(wBatch.variance(), wMerged.variance(), 1e-12)

        // Persistência ida-e-volta de VirtualObdModel, GasolineBaselineStore e CrossCorrelationEngine
        val tmpDir = Files.createTempDirectory("modelos_rt").toFile()
        try {
            val vFile = java.io.File(tmpDir, "virtual_obd.json")
            val bFile = java.io.File(tmpDir, "baseline.json")
            val rFile = java.io.File(tmpDir, "regimes.json")

            val vModel = VirtualObdModel(vFile)
            val bStore = GasolineBaselineStore(bFile)
            val ccEngine = CrossCorrelationEngine(rFile, minSamplesPerGroup = 2L)
            ccEngine.onParametersSnapshot(mapOf("RIF_PRESS_DIFF[0]" to "1.05"), 1000L)

            val f = DiagnosticoFrame(
                wallMs = 2000L, elapsedMs = 2000L, hasMp48 = true,
                rpm = 1800, mapBar = 0.45, petrolMs = 3.5, gasMs = 3.9,
                waterC = 82, fuelState = "GASOLINA", obdConnected = true,
                obdO2B1S1V = 0.45, obdStftPct = 1.0, obdSpeedKmh = 40.0, obdLoadPct = 35.0,
            )
            repeat(15) { idx ->
                val fi = f.copy(wallMs = 2000L + idx * 200L, elapsedMs = 2000L + idx * 200L)
                vModel.observePaired(fi, 33.0, "reg_a")
                bStore.observe(fi, 33.0)
                ccEngine.observeFrame(fi, DiagnosticoMetrics.compute(fi, VehicleConfig(), 0.0, listOf(0.45), null), EcuReadOnlyParams(), null)
            }

            vModel.save()
            bStore.save()
            ccEngine.save()

            val vReloaded = VirtualObdModel(vFile)
            val bReloaded = GasolineBaselineStore(bFile)
            val ccReloaded = CrossCorrelationEngine(rFile, minSamplesPerGroup = 2L)

            assertEquals(vModel.holdoutSummaryJson().toString(), vReloaded.holdoutSummaryJson().toString())
            assertEquals(bStore.summaryJson().getLong("totalObservations"), bReloaded.summaryJson().getLong("totalObservations"))
            assertEquals(ccEngine.activeRegimeId, ccReloaded.activeRegimeId)
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
