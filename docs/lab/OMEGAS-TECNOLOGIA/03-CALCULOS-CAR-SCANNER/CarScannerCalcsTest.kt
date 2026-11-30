package com.omegas.prohub.calc

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Testes kotlin.test executáveis pelo main com o kotlin-test.jar do compilador. */
class CarScannerCalcsTest {
    private val calc = CarScannerCalcs

    fun economizerAndFuelCut() {
        assertEquals(0, calc.economizer(0.0))
        assertEquals(1, calc.economizer(1.5))
        assertEquals(2, calc.economizer(1.5, specialState = true))
        assertNull(calc.economizer(-1.0))
        assertTrue(calc.estimatedFuelCut(23.0, 1500.0, 25.0, 16.0, 23.0, 1000.0, 25.0, 16.0))
        assertFalse(calc.estimatedFuelCut(24.0, 1500.0, 25.0, 16.0, 23.0, 1000.0, 25.0, 16.0))
    }

    fun fuelRateFromMapAndRpm() {
        fun rate(rpm: Double, cut: Boolean = false, afr: Double = 15.0, density: Double = 0.75,
                 temperature: Double = 26.85): Double? =
            calc.fuelRateLitersPerHour(50.0, rpm, temperature, 0.7, 0.8, afr, density, cut)

        val expectedAt1000 = 30.0 * 0.999 * 0.7 * 50.0 * 1000.0 / (287.05 * 300.0 * 15.0 * 0.75)
        close(expectedAt1000, rate(1000.0))
        close(expectedAt1000 * 2 * 0.8 / 0.7, rate(2000.0))
        close(0.0, rate(2000.0, cut = true))
        assertNull(rate(2000.0, afr = 0.0))
        assertNull(rate(2000.0, density = 0.0))
        assertNull(rate(2000.0, temperature = -273.15))
    }

    fun instantAndAverageConsumption() {
        close(5.0, calc.instantConsumptionLitersPer100Km(3.0, 60.0))
        close(0.0, calc.instantConsumptionLitersPer100Km(0.0, 60.0))
        assertNull(calc.instantConsumptionLitersPer100Km(3.0, 0.0))
        assertNull(calc.instantConsumptionLitersPer100Km(3.0, Double.NaN))
        close(10.0, calc.averageConsumptionLitersPer100Km(2.0, 20.0))
        assertNull(calc.averageConsumptionLitersPer100Km(2.0, 0.0))
    }

    fun integratesCurrentSamples() {
        close(2.05, calc.fuelUsedLiters(2.0, 6.0, 30.0))
        close(2.0, calc.fuelUsedLiters(2.0, 0.0, 30.0))
        assertNull(calc.fuelUsedLiters(2.0, 6.0, 0.0))
        close(10.5, calc.distanceKm(10.0, 60.0, 30.0))
        close(10.0, calc.distanceKm(10.0, 0.0, 30.0))
        assertNull(calc.distanceKm(10.0, 60.0, -1.0))
        close(30.0, calc.averageSpeedKmh(0.5, 60.0))
        assertNull(calc.averageSpeedKmh(0.5, 0.0))
    }

    fun computesAccelerationAndBoost() {
        close(2.0, calc.accelerationMetersPerSecondSquared(36.0, 0.0, 5.0))
        close(-2.0, calc.accelerationMetersPerSecondSquared(0.0, 36.0, 5.0))
        assertNull(calc.accelerationMetersPerSecondSquared(36.0, 0.0, 0.0))
        close(-0.05325, calc.boostBar(96.0))
        close(0.20, calc.boostBar(121.0, 101.0))
    }

    fun computesPowerAndTorque() {
        close(18.5, calc.powerKw(6.0, 0.74, 40.0, 0.375))
        close(0.0, calc.powerKw(0.0, 0.74, 40.0, 0.375))
        close(1000.0 / kotlin.math.PI, calc.torqueNewtonMeters(20.0, 600.0, 1000.0))
        close(540.959511664834 / kotlin.math.PI, calc.torqueNewtonMeters(20.0, 600.0, 540.959511664834))
        assertNull(calc.torqueNewtonMeters(20.0, 0.0, 1000.0))
        assertNull(calc.torqueNewtonMeters(20.0, Double.MIN_VALUE, 1000.0))
    }

    fun computesPeriodBalancesAndCosts() {
        close(1021.25, calc.distanceWithBalanceKm(1020.0, 1.25))
        close(11.25, calc.distanceWithBalanceKm(10.0, 1.25))
        close(150.25, calc.fuelWithBalanceLiters(150.0, 0.25))
        close(0.25, calc.fuelWithBalanceLiters(0.0, 0.25))
        close(8.50, calc.fuelCost(2.0, 4.25))
    }

    fun inclusiveWindowAndRpmRounding() {
        val samples = listOf(
            CarScannerCalcs.TimedConsumption(9.9, 100.0),
            CarScannerCalcs.TimedConsumption(10.0, 10.0),
            CarScannerCalcs.TimedConsumption(19.5, 20.0),
            CarScannerCalcs.TimedConsumption(20.0, 30.0),
            CarScannerCalcs.TimedConsumption(20.5, 100.0)
        )
        close(20.0, calc.tenSecondAverageConsumption(samples, 20.0))
        assertNull(calc.tenSecondAverageConsumption(samples, 32.0))
        close(1.8, calc.rpmThousands(1777.0))
        close(0.8, calc.rpmThousands(850.0))
        close(2.4, calc.rpmThousands(2350.0))
    }

    private fun close(expected: Double, actual: Double?) {
        requireNotNull(actual)
        assertEquals(expected, actual, absoluteTolerance = 1e-10)
    }
}

fun main() {
    val tests = CarScannerCalcsTest()
    val cases = listOf(
        tests::economizerAndFuelCut,
        tests::fuelRateFromMapAndRpm,
        tests::instantAndAverageConsumption,
        tests::integratesCurrentSamples,
        tests::computesAccelerationAndBoost,
        tests::computesPowerAndTorque,
        tests::computesPeriodBalancesAndCosts,
        tests::inclusiveWindowAndRpmRounding
    )
    cases.forEach { it() }
    println("${cases.size} casos sintéticos passaram")
}
