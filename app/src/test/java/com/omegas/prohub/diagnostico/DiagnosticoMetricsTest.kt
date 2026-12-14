package com.omegas.prohub.diagnostico

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticoMetricsTest {

    @Test
    fun speedDensityGasolineConsumptionMatchesPhysicsAndCutsToZeroInCutoff() {
        val cfg = VehicleConfig(displacementLiters = 0.999, afrGasoline = 14.7, gasolineDensityKgL = 0.745)
        val ve = DiagnosticoMetrics.estimateVe(2500.0, 50.0)
        assertTrue(ve in 0.70..0.85)

        val lh = DiagnosticoMetrics.gasolineFlowLh(
            rpm = 2500.0,
            mapKpa = 50.0,
            iatC = 25.0,
            ve = ve,
            config = cfg,
            fuelCut = false,
        )!!
        // Para 1.0 a 2500 rpm e 50 kPa, vazão típica fica entre 2 e 4 L/h
        assertTrue("Vazão obtida=$lh L/h", lh in 2.0..4.5)

        val cutLh = DiagnosticoMetrics.gasolineFlowLh(2500.0, 22.0, 25.0, ve, cfg, fuelCut = true)
        assertEquals(0.0, cutLh!!, 1e-6)
    }

    @Test
    fun gnvFlowSupportsInjectorMethodAndEquivalentKFallback() {
        val cfgDefault = VehicleConfig(gnvInjectorFlowM3PerHourAt1Ms = 0.0, priceGnvBrl = 4.50)
        val (m3Fallback, methodFallback) = DiagnosticoMetrics.gnvFlowM3h(
            gasMs = 4.4,
            petrolMs = 4.0,
            rpm = 2500.0,
            gasolineEquivLh = 3.2,
            activeK = 1.1,
            config = cfgDefault,
            fuelCut = false,
        )
        assertEquals("equivalente_gasolina_x_k", methodFallback)
        assertEquals(3.2 * 0.90 * (4.4 / 4.0), m3Fallback!!, 1e-6)

        val cfgInjector = VehicleConfig(gnvInjectorFlowM3PerHourAt1Ms = 0.32)
        val (m3Inj, methodInj) = DiagnosticoMetrics.gnvFlowM3h(
            gasMs = 4.4,
            petrolMs = 4.0,
            rpm = 2500.0,
            gasolineEquivLh = 3.2,
            activeK = 1.1,
            config = cfgInjector,
            fuelCut = false,
        )
        assertEquals("injetor_gas_ms", methodInj)
        assertEquals(4.4 * (2500.0 / 1000.0) * 0.32, m3Inj!!, 1e-6)
    }

    @Test
    fun dynamicPowerTorqueAndGearDetectionWorkForPeugeot208() {
        val cfg = VehicleConfig(massKg = 1140.0, cdA = 0.70, crr = 0.012, nominalMaxTorqueKgfm = 9.7)
        val gear3 = DiagnosticoMetrics.detectGear(speedKmh = 41.0, rpm = 2000.0)
        assertEquals(3, gear3)
        val gear5 = DiagnosticoMetrics.detectGear(speedKmh = 103.5, rpm = 3000.0)
        assertEquals(5, gear5)

        val dyn = DiagnosticoMetrics.dynamicPowerTorque(speedKmh = 72.0, accelMs2 = 0.8, rpm = 3000.0, config = cfg)
        assertNotNull(dyn)
        assertTrue(dyn!!.powerKw > 15.0 && dyn.powerKw < 40.0)
        assertTrue(dyn.torqueKgfm!! > 4.0 && dyn.torqueKgfm!! < 15.0)

        val loadTorque = DiagnosticoMetrics.loadPowerTorque(loadPct = 50.0, rpm = 3000.0, config = cfg)!!
        assertEquals(4.85, loadTorque.torqueKgfm, 1e-4)
    }

    @Test
    fun classifiesMixtureO2TimingRetardAndTripCosts() {
        assertEquals("POBRE", DiagnosticoMetrics.classifyMixture(listOf(0.12, 0.14), 0.11).first)
        assertEquals("RICA", DiagnosticoMetrics.classifyMixture(listOf(0.86, 0.88), 0.87).first)
        assertEquals("OK_OSCILANDO", DiagnosticoMetrics.classifyMixture(listOf(0.15, 0.75, 0.22, 0.81), 0.78).first)
        assertEquals("DESCONHECIDO", DiagnosticoMetrics.classifyMixture(emptyList(), null).first)

        assertEquals("RETARDO_CARGA", DiagnosticoMetrics.analyzeTiming(timingDeg = 8.0, prevTimingDeg = 18.0, mapKpa = 80.0))
        assertEquals("NORMAL", DiagnosticoMetrics.analyzeTiming(timingDeg = 22.0, prevTimingDeg = 21.0, mapKpa = 80.0))

        val cfg = VehicleConfig(priceGnvBrl = 5.0, priceGasolineBrl = 6.0)
        val trip = TripStatsAccumulator()
        val f1 = DiagnosticoFrame(
            wallMs = 1_000L, elapsedMs = 1_000L, hasMp48 = true,
            rpm = 2500, mapBar = 0.50, petrolMs = 4.0, gasMs = 4.4,
            fuelState = "GNV", obdSpeedKmh = 60.0, obdO2B1S1V = 0.12,
        )
        val f2 = f1.copy(wallMs = 2_000L, elapsedMs = 2_000L)
        val m1 = DiagnosticoMetrics.compute(f1, cfg, 0.0, listOf(0.12), null)
        val m2 = DiagnosticoMetrics.compute(f2, cfg, 0.0, listOf(0.12), null)
        assertNotNull(m2.costPerKmBrl)
        assertNull(DiagnosticoMetrics.compute(f1.copy(obdSpeedKmh = null, gpsSpeedKmh = null), cfg, null, emptyList(), null).costPerKmBrl)

        trip.accept(f1, m1, cfg)
        trip.accept(f2, m2, cfg)
        assertTrue(trip.distanceKm > 0.0)
        assertEquals(2L, trip.o2PoorSamples)
    }
}
