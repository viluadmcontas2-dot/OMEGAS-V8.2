package com.omegas.prohub.diagnostico

import com.omegas.prohub.calibration.KMapPhysicalAxes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import kotlin.math.roundToInt

class DiagnosticoEquivalenceGeneratorTest {

    private fun frame(
        rpm: Int,
        mapBar: Double,
        petrolMs: Double,
        fuel: String,
        gasMs: Double? = null,
        o2V: Double? = null,
        stft: Double? = null,
    ) = DiagnosticoFrame(
        wallMs = 1_700_000_000_000L,
        elapsedMs = 10_000L,
        hasMp48 = true,
        rpm = rpm,
        rpmPerCycle = 0,
        mapBar = mapBar,
        petrolMs = petrolMs,
        gasMs = gasMs,
        waterC = 85,
        fuelState = fuel,
        obdConnected = o2V != null,
        obdO2B1S1V = o2V,
        obdStftPct = stft,
    )

    @Test
    fun synthetic8PctErrorSuggestsPlus5ThenPlus3AndTracksRemainingToZero() {
        val gen = EquivalenceCorrectionGenerator(minSamples = 20L)
        val grid = Array(12) { IntArray(12) { 120 } }
        val rpmBins = intArrayOf(800, 1200, 1600, 2000, 2500, 3000, 3500, 4000, 4500, 5000, 5500, 6000)
        val petrolBins = KMapPhysicalAxes.petrolBins()
        val curveAxis = DoubleArray(30) { 1.5 + it * 0.5 }
        val curveFactors = DoubleArray(30) { 1.00 }

        val ecuParams = EcuReadOnlyParams(
            kMapGrid = grid,
            rpmBins = rpmBins,
            petrolBins = petrolBins,
            kCurveFactors = curveFactors,
            kCurvePetrolAxis = curveAxis,
        )

        // 1. Gasolina conhecida: 2000 rpm, MAP 0.50 bar -> petrol_ref_ms = 4.00 ms (só MP48, sem OBD!)
        repeat(25) { idx ->
            val p = 4.00 + if (idx % 2 == 0) 0.02 else -0.02
            gen.observeFrame(frame(2000, 0.50, p, "GASOLINA"), virtualObd = null, regimeId = "reg_1")
        }

        // Menos de 20 amostras no GNV -> deve marcar insuficiente
        repeat(10) {
            gen.observeFrame(frame(2000, 0.50, 4.32, "GNV", gasMs = 4.70), virtualObd = null, regimeId = "reg_1")
        }
        val reportInsuf = gen.generateReportJson(ecuParams, "reg_1")
        val firstInsuf = reportInsuf.getJSONArray("mapCells").getJSONObject(0)
        assertFalse(firstInsuf.getBoolean("sufficient"))
        assertTrue(firstInsuf.getString("message").contains("insuficiente"))

        // Completa 25 amostras no GNV com K errado 8% (pobre: ECU pede 4.32 ms = +8% sobre 4.00 ms)
        repeat(15) {
            gen.observeFrame(frame(2000, 0.50, 4.32, "GNV", gasMs = 4.70), virtualObd = null, regimeId = "reg_1")
        }

        val rep1 = gen.generateReportJson(ecuParams, "reg_1")
        val map1 = rep1.getJSONArray("mapCells").getJSONObject(0)
        assertTrue(map1.getBoolean("sufficient"))
        assertEquals(2000, map1.getInt("rpmBin"))
        assertEquals(5.0, map1.getDouble("stepPct"), 0.05) // limitado a +5%
        assertEquals(126, map1.getInt("suggestedK")) // 120 * 1.05 = 126
        val rem1 = map1.getDouble("remainingPct")
        assertEquals(3, rem1.roundToInt()) // restante ~ +2.86% -> ~+3%

        val cur1 = rep1.getJSONArray("curvePoints").getJSONObject(0)
        assertTrue(cur1.getBoolean("sufficient"))
        assertEquals(5.0, cur1.getDouble("stepPct"), 0.05)
        assertEquals(1.05, cur1.getDouble("suggestedFactor"), 0.002)
        assertEquals(3, cur1.getDouble("remainingPct").roundToInt())

        // 2. Regime 2 após aplicar +5% (K = 126, fator = 1.05): sobra +2.86% (~+3%) -> petrol_ms_gnv = 4.114 ms
        val grid2 = Array(12) { IntArray(12) { 126 } }
        val curve2 = DoubleArray(30) { 1.05 }
        val ecuParams2 = ecuParams.copy(kMapGrid = grid2, kCurveFactors = curve2)
        repeat(25) {
            gen.observeFrame(
                frame(2000, 0.50, 4.1143, "GNV", gasMs = 4.70),
                virtualObd = VirtualObdEstimate(o2EstV = 0.22, confidence = 0.85),
                regimeId = "reg_2",
            )
        }

        val rep2 = gen.generateReportJson(ecuParams2, "reg_2")
        val map2 = rep2.getJSONArray("mapCells").getJSONObject(0)
        assertEquals(3, map2.getDouble("stepPct").roundToInt()) // sugere +2.86% (~+3%)
        assertEquals(130, map2.getInt("suggestedK")) // 126 * 1.02857 = 129.6 -> 130
        assertEquals(0.0, map2.getDouble("remainingPct"), 0.05) // meta 0% atingida!
        assertTrue(map2.getString("o2Confirmation").contains("O2 virtual"))

        assertEquals("MELHORANDO", rep2.getString("trendStatus"))

        // Markdown e persistência ida-e-volta
        val md = gen.renderPatchMarkdown(rep2)
        assertTrue(md.contains("Mapa K"))
        assertTrue(md.contains("Curva K Global"))
        assertTrue(md.contains("MELHORANDO"))

        val tmp = Files.createTempFile("eq_gen", ".json").toFile()
        try {
            gen.save(tmp)
            val reloaded = EquivalenceCorrectionGenerator(tmp, minSamples = 20L)
            val repReloaded = reloaded.generateReportJson(ecuParams2, "reg_2")
            assertEquals(rep2.getString("trendStatus"), repReloaded.getString("trendStatus"))
            assertEquals(
                rep2.getJSONArray("mapCells").getJSONObject(0).getInt("suggestedK"),
                repReloaded.getJSONArray("mapCells").getJSONObject(0).getInt("suggestedK"),
            )
        } finally {
            tmp.delete()
        }
    }
}
