package com.omegas.prohub.diagnostico

import com.omegas.prohub.calibration.KMapPhysicalAxes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
        rpmPerCycle: Int = 0,
        wallMs: Long = 1_700_000_000_000L,
    ) = DiagnosticoFrame(
        wallMs = wallMs,
        elapsedMs = 10_000L,
        hasMp48 = true,
        rpm = rpm,
        rpmPerCycle = rpmPerCycle,
        mapBar = mapBar,
        petrolMs = petrolMs,
        gasMs = gasMs,
        waterC = 85,
        fuelState = fuel,
        obdConnected = o2V != null || stft != null,
        obdO2B1S1V = o2V,
        obdStftPct = stft,
    )

    private fun defaultEcuParams(kVal: Int = 120, curveVal: Double = 1.00): EcuReadOnlyParams {
        val grid = Array(12) { IntArray(12) { kVal } }
        val rpmBins = intArrayOf(800, 1200, 1600, 2000, 2500, 3000, 3500, 4000, 4500, 5000, 5500, 6000)
        val petrolBins = KMapPhysicalAxes.petrolBins()
        val curveAxis = DoubleArray(30) { 1.5 + it * 0.5 }
        val curveFactors = DoubleArray(30) { curveVal }
        return EcuReadOnlyParams(
            kMapGrid = grid,
            rpmBins = rpmBins,
            petrolBins = petrolBins,
            kCurveFactors = curveFactors,
            kCurvePetrolAxis = curveAxis,
        )
    }

    @Test
    fun singleMatchedPairEmitsImmediateMapAndCurveSuggestionWithoutMinimum() {
        val gen = EquivalenceCorrectionGenerator()
        val ecuParams = defaultEcuParams(kVal = 120, curveVal = 1.00)

        // Apenas 1 tick na gasolina + 1 tick no GNV (+8% pobre) -> deve emitir sugestão NA HORA
        gen.observeFrame(
            frame(2000, 0.50, 4.00, "GASOLINA", o2V = 0.45, wallMs = 1_700_000_000_000L),
            virtualObd = null,
            regimeId = "reg_1",
        )
        gen.observeFrame(
            frame(2000, 0.50, 4.32, "GNV", gasMs = 4.70, o2V = 0.14, stft = 8.0, wallMs = 1_700_000_005_000L),
            virtualObd = null,
            regimeId = "reg_1",
        )

        val rep = gen.generateReportJson(ecuParams, "reg_1")
        assertTrue(rep.getBoolean("noMinimumGate"))
        assertFalse(rep.isNull("lastMatchedPair"))
        val livePair = rep.getJSONObject("lastMatchedPair")
        assertEquals(5.0, livePair.getDouble("stepPct"), 0.05)

        val mapCell = rep.getJSONArray("mapCells").getJSONObject(0)
        assertTrue(mapCell.getBoolean("sufficient"))
        assertEquals(1L, mapCell.getLong("pairCount"))
        assertEquals(5.0, mapCell.getDouble("stepPct"), 0.05)
        assertEquals(126, mapCell.getInt("suggestedK"))
        assertTrue(mapCell.getInt("confidencePct") in 5..100)
        assertFalse(mapCell.getString("confidence").contains("INSUFICIENTE"))

        val curvePt = rep.getJSONArray("curvePoints").getJSONObject(0)
        assertTrue(curvePt.getBoolean("sufficient"))
        assertEquals(5.0, curvePt.getDouble("stepPct"), 0.05)
        assertEquals(1.05, curvePt.getDouble("suggestedFactor"), 0.002)
        assertTrue(curvePt.getInt("confidencePct") in 5..100)
    }

    @Test
    fun confidenceComesFromPairQualityNotSampleCount() {
        val ecuParams = defaultEcuParams()

        // Par de ALTA qualidade: 1 único par exato, estável, O2+STFT concordantes, fresco
        val genHigh = EquivalenceCorrectionGenerator()
        genHigh.observeFrame(frame(2000, 0.50, 4.00, "GASOLINA", wallMs = 1_700_000_000_000L), null, "r1")
        genHigh.observeFrame(
            frame(2005, 0.502, 4.32, "GNV", o2V = 0.12, stft = 9.0, rpmPerCycle = 0, wallMs = 1_700_000_010_000L),
            null,
            "r1",
        )
        val highCell = genHigh.generateReportJson(ecuParams, "r1").getJSONArray("mapCells").getJSONObject(0)

        // Par de BAIXA qualidade: vizinho distante (~220 rpm e 0.045 bar), transiente forte, O2 contraditória, 14 dias de idade
        val genLow = EquivalenceCorrectionGenerator()
        genLow.observeFrame(frame(2010, 0.505, 4.00, "GASOLINA", wallMs = 1_700_000_000_000L), null, "r1")
        val twoWeeksLater = 1_700_000_000_000L + 14L * 86_400_000L
        genLow.observeFrame(
            frame(2240, 0.548, 4.32, "GNV", o2V = 0.88, stft = -6.0, rpmPerCycle = -180, wallMs = twoWeeksLater),
            null,
            "r1",
        )
        val lowCell = genLow.generateReportJson(ecuParams, "r1").getJSONArray("mapCells").getJSONObject(0)

        val highConf = highCell.getInt("confidencePct")
        val lowConf = lowCell.getInt("confidencePct")
        assertTrue("Alta qualidade ($highConf%) deve superar baixa qualidade ($lowConf%)", highConf > lowConf + 20)
        assertEquals("ALTA", highCell.getString("confidence"))
        assertTrue(lowCell.getString("confidence") in setOf("BAIXA", "MEDIA"))
    }

    @Test
    fun stationaryDeduplicationDecaysWeightOfRedundantTicks() {
        val gen = EquivalenceCorrectionGenerator()
        val ecuParams = defaultEcuParams()

        gen.observeFrame(frame(2000, 0.50, 4.00, "GASOLINA", wallMs = 1_700_000_000_000L), null, "r1")
        // 50 ticks estacionários idênticos no mesmo regime (1 s entre cada)
        repeat(50) { idx ->
            gen.observeFrame(
                frame(2000, 0.50, 4.20, "GNV", o2V = 0.20, wallMs = 1_700_000_010_000L + idx * 1_000L),
                null,
                "r1",
            )
        }
        val cell = gen.generateReportJson(ecuParams, "r1").getJSONArray("mapCells").getJSONObject(0)
        assertEquals(50L, cell.getLong("pairCount"))
        val weight = cell.getDouble("infoWeight")
        // 1 + 0.5 + 0.25 + ... + 42*0.05 ≈ 4.1 -> muito abaixo de 50!
        assertTrue("Peso desduplicado deve ficar muito abaixo de 50 (atual=$weight)", weight < 5.0)
    }

    @Test
    fun synthetic8PctErrorConvergesAcrossTwoRegimesAndPersistsRoundTrip() {
        val gen = EquivalenceCorrectionGenerator()
        val ecuParams = defaultEcuParams(kVal = 120, curveVal = 1.00)

        // 1. Gasolina conhecida: 2000 rpm, MAP 0.50 bar -> petrol_ref_ms = 4.00 ms
        gen.observeFrame(frame(2000, 0.50, 4.00, "GASOLINA", wallMs = 1_700_000_000_000L), virtualObd = null, regimeId = "reg_1")
        gen.observeFrame(frame(2000, 0.50, 4.32, "GNV", gasMs = 4.70, wallMs = 1_700_000_002_000L), virtualObd = null, regimeId = "reg_1")

        val rep1 = gen.generateReportJson(ecuParams, "reg_1")
        val map1 = rep1.getJSONArray("mapCells").getJSONObject(0)
        assertTrue(map1.getBoolean("sufficient"))
        assertEquals(2000, map1.getInt("rpmBin"))
        assertEquals(5.0, map1.getDouble("stepPct"), 0.05) // limitado a +5%
        assertEquals(126, map1.getInt("suggestedK")) // 120 * 1.05 = 126
        assertEquals(3, map1.getDouble("remainingPct").roundToInt()) // restante ~ +2.86% -> ~+3%

        val cur1 = rep1.getJSONArray("curvePoints").getJSONObject(0)
        assertTrue(cur1.getBoolean("sufficient"))
        assertEquals(5.0, cur1.getDouble("stepPct"), 0.05)
        assertEquals(1.05, cur1.getDouble("suggestedFactor"), 0.002)
        assertEquals(3, cur1.getDouble("remainingPct").roundToInt())

        // 2. Regime 2 após aplicar +5% (K = 126, fator = 1.05): sobra +2.86% (~+3%) -> petrol_ms_gnv = 4.114 ms
        val ecuParams2 = defaultEcuParams(kVal = 126, curveVal = 1.05)
        gen.observeFrame(
            frame(2000, 0.50, 4.1143, "GNV", gasMs = 4.70, wallMs = 1_700_000_020_000L),
            virtualObd = VirtualObdEstimate(o2EstV = 0.22, confidence = 0.85),
            regimeId = "reg_2",
        )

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
        assertTrue(md.contains("%"))

        val tmp = Files.createTempFile("eq_gen", ".json").toFile()
        try {
            gen.save(tmp)
            val reloaded = EquivalenceCorrectionGenerator(tmp)
            val repReloaded = reloaded.generateReportJson(ecuParams2, "reg_2")
            assertNotNull(repReloaded)
            assertEquals(rep2.getString("trendStatus"), repReloaded.getString("trendStatus"))
            assertEquals(
                rep2.getJSONArray("mapCells").getJSONObject(0).getInt("suggestedK"),
                repReloaded.getJSONArray("mapCells").getJSONObject(0).getInt("suggestedK"),
            )
            assertEquals(
                rep2.getJSONArray("mapCells").getJSONObject(0).getInt("confidencePct"),
                repReloaded.getJSONArray("mapCells").getJSONObject(0).getInt("confidencePct"),
            )
        } finally {
            tmp.delete()
        }
    }
}
