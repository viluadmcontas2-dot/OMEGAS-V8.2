package com.omegas.prohub.diagnostico

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class DiagnosticoTimelineAndVirtualObdTest {

    @Test
    fun interpolatesKMapAndKCurveAccurately() {
        val grid = Array(12) { r -> IntArray(12) { c -> 100 + r * 10 + c * 5 } }
        val rpmBins = intArrayOf(850, 1350, 1850, 2500, 3000, 3500, 4000, 4500, 5000, 5500, 6000, 6500)
        val petrolBins = doubleArrayOf(2.0, 2.5, 3.0, 3.5, 4.5, 6.0, 8.0, 10.0, 12.0, 14.0, 16.0, 18.0)

        // Exatamente no ponto (r=1 -> 2.5ms, c=1 -> 1350rpm) = 100 + 10 + 5 = 115
        assertEquals(115.0, KInterpolation.interpolateKMap(grid, rpmBins, petrolBins, 1350.0, 2.5)!!, 1e-6)
        // Ponto médio entre (r=0..1, c=0..1) = (100 + 105 + 110 + 115)/4 = 107.5
        assertEquals(107.5, KInterpolation.interpolateKMap(grid, rpmBins, petrolBins, 1100.0, 2.25)!!, 1e-6)

        val axis = doubleArrayOf(2.0, 4.0, 6.0)
        val factors = doubleArrayOf(1.00, 1.20, 1.10)
        assertEquals(1.10, KInterpolation.interpolateKCurve(factors, axis, 3.0)!!, 1e-6)
        assertEquals(1.075 * 1.10, KInterpolation.effectiveAppliedK(107.5, 1.10)!!, 1e-6)
    }

    @Test
    fun attachesGasolineBaselineReferencePerCellAndFlagsOutOfCurveGnv() {
        val store = GasolineBaselineStore()
        repeat(12) { i ->
            store.observe(
                DiagnosticoFrame(
                    wallMs = 1_000L + i * 200L, elapsedMs = 1_000L + i * 200L,
                    hasMp48 = true, rpm = 2100, rpmPerCycle = -4, mapBar = 0.52,
                    petrolMs = 4.0, waterC = 85, fuelState = "GASOLINA",
                    obdConnected = true, obdO2B1S1V = 0.45, obdStftPct = 0.5, obdLtftPct = 1.0,
                ),
                torqueNm = 35.0,
            )
        }

        // No GNV na mesma célula com petrol_ms = 4.5 (+12.5% vs 4.0 -> curva pobre)
        val gnvFrame = DiagnosticoFrame(
            wallMs = 5_000L, elapsedMs = 5_000L,
            hasMp48 = true, rpm = 2100, rpmPerCycle = -4, mapBar = 0.52,
            petrolMs = 4.5, gasMs = 4.8, waterC = 85, fuelState = "GNV",
        )
        val ref = store.evaluateGnvLine(gnvFrame, kApplied = 1.10, torqueNm = null)
        assertNotNull(ref)
        assertEquals(4.0, ref!!.petrolRefMs!!, 1e-6)
        assertEquals(4.8 / 4.0, ref.equivEffective!!, 1e-6)
        assertEquals(12.5, ref.kDeviationPct!!, 1e-4)
        assertTrue(ref.kOffFlag)
    }

    @Test
    fun trainsVirtualObdWithLeakFreeHoldoutAndPredictsWhenObdMissing() {
        val model = VirtualObdModel()
        // Treina 150 amostras sintéticas pareadas MP48 + OBD: stft = 2.0 + 4.0*(petrol_ms/15) + 3.0*(mapBar/1.5)
        for (i in 1..150) {
            val mapBar = 0.30 + (i % 7) * 0.12
            val petrolMs = 2.5 + (i % 9) * 0.8
            val rpm = 1200 + (i % 10) * 300
            val stft = -5.0 + 18.0 * (petrolMs / 15.0) + 6.0 * (mapBar / 1.5)
            val o2 = (0.75 - 0.03 * stft).coerceIn(0.05, 0.95)
            val f = DiagnosticoFrame(
                wallMs = i * 200L, elapsedMs = i * 200L,
                hasMp48 = true, rpm = rpm, mapBar = mapBar,
                petrolMs = petrolMs, gasMs = petrolMs * 1.1,
                pressureDiffBar = 1.60, waterC = 85, gasC = 35,
                fuelState = "GNV",
                obdConnected = true,
                obdO2B1S1V = o2,
                obdStftPct = stft,
                obdLtftPct = 1.5,
                obdLoadPct = mapBar * 85.0,
                obdTpsPct = 20.0,
                obdSpeedKmh = rpm / 40.0,
            )
            model.observePaired(f, torqueNm = 32.0, regimeId = "reg_teste")
        }

        val holdout = model.holdoutSummaryJson().getJSONObject("regimes").getJSONObject("reg_teste")
        val stftHoldout = holdout.getJSONObject("stft_pct").getJSONObject("holdout")
        assertTrue("Holdout n=${stftHoldout.getLong("n")}", stftHoldout.getLong("n") >= 20L)
        assertTrue("MAE muito alto: ${stftHoldout.getDouble("mae")}", stftHoldout.getDouble("mae") < 1.5)

        // Sem OBD: deve prever *_est e manter os campos reais nulos
        val mp48Only = DiagnosticoFrame(
            wallMs = 50_000L, elapsedMs = 50_000L,
            hasMp48 = true, rpm = 2400, mapBar = 0.66,
            petrolMs = 6.5, gasMs = 7.15, pressureDiffBar = 1.60,
            waterC = 85, gasC = 35, fuelState = "GNV", obdConnected = false,
        )
        val est = model.predictWhenMissing(mp48Only, "reg_teste")
        assertNotNull(est.stftEstPct)
        assertNotNull(est.o2EstV)
        assertNotNull(est.o2StateEst)
        assertNotNull(est.torqueEstNm)
        assertNotNull(est.confidence)
    }

    @Test
    fun reliabilityMonitorDetectsLagViaCrossCorrelationAndTracksDropoutsAndAges() {
        val mon = DataReliabilityMonitor()
        // Série de RPM variando em MP48 e atrasada em +300 ms no OBD
        for (step in 0..80) {
            val tMp = step * 100L
            val rpmFn: (Long) -> Double = { t -> 1800.0 + 900.0 * sin(t / 700.0) }
            mon.recordMp48(tMp, rpmFn(tMp))
            if (step >= 3) {
                // OBD recebido em tMp com o valor de 300 ms atrás -> lag +300 ms
                mon.recordObd(tMp, isFast = true, rpm = rpmFn(tMp - 300L))
            }
        }
        val align = mon.estimateRpmCrossCorrelationLag()
        assertNotNull(align.estimatedLagMs)
        assertTrue("Lag esperado ~300ms, veio ${align.estimatedLagMs}", align.estimatedLagMs in 200L..400L)
        assertTrue(align.peakCorrelationR!! > 0.90)

        // Sem preencher silenciosamente: avança relógio e confere age_ms + dropout
        val ages = mon.agesAt(12_000L)
        assertTrue(ages.mp48AgeMs!! >= 3_500L)
        assertTrue(ages.obdAgeMs!! >= 3_500L)
        mon.recordMp48(12_000L, 1500.0)
        assertNull(mon.agesAt(12_000L).gpsAgeMs)
        assertTrue(mon.mp48Dropouts >= 1L)
    }
}
