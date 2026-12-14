package com.omegas.prohub.diagnostico

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticoCrossCorrelationTest {

    private fun frameAt(
        tMs: Long,
        rpm: Int,
        mapBar: Double,
        diffBar: Double,
        speedKmh: Double,
        loadPct: Double,
        fuel: String = "GNV",
        o2V: Double = 0.45,
    ) = DiagnosticoFrame(
        wallMs = 1_700_000_000_000L + tMs,
        elapsedMs = tMs,
        hasMp48 = true,
        rpm = rpm,
        rpmPerCycle = 10,
        mapBar = mapBar,
        petrolMs = 4.2,
        gasMs = 4.6,
        pressureDiffBar = diffBar,
        waterC = 85,
        gasC = 35,
        ecuVoltageV = 13.8,
        fuelState = fuel,
        obdConnected = true,
        obdSpeedKmh = speedKmh,
        obdLoadPct = loadPct,
        obdO2B1S1V = o2V,
    )

    @Test
    fun segmentsIntoDeterministicRegimesAndComparesRegimesWithSyntheticData() {
        val engine = CrossCorrelationEngine(minSamplesPerGroup = 10L)
        val cfg = VehicleConfig()
        val p1 = mapOf("RIF_PRESS_DIFF[0]" to "1.05", "ANTI_STALLO[0]" to "1600")
        val p2 = mapOf("RIF_PRESS_DIFF[0]" to "0.70", "ANTI_STALLO[0]" to "1600")

        val reg1 = engine.onParametersSnapshot(p1, wallMs = 1_000L)
        val reg1Again = engine.computeRegimeId(p1.entries.reversed().associate { it.key to it.value })
        assertEquals(reg1, reg1Again)

        var t = 1_000L
        val params1 = EcuReadOnlyParams(rifPressDiff0Mbar = 1050, antiStallo = intArrayOf(1600, 100, 1500, 2, 20))
        // Regime 1: 15 amostras em 2a marcha < 1500 rpm com torque ~32 N.m
        repeat(15) {
            val f = frameAt(t, rpm = 1100, mapBar = 0.60, diffBar = 1.60, speedKmh = 15.2, loadPct = 34.0)
            val m = DiagnosticoMetrics.compute(f, cfg, 0.2, listOf(0.45), null)
            engine.observeFrame(f, m, params1, null)
            t += 500L
        }

        // Troca de parâmetro -> Regime 2
        val reg2 = engine.onParametersSnapshot(p2, wallMs = t + 500L)
        assertNotEquals(reg1, reg2)
        val params2 = EcuReadOnlyParams(rifPressDiff0Mbar = 700, antiStallo = intArrayOf(1600, 100, 1500, 2, 20))
        // Regime 2: 15 amostras na mesma condição comparável com torque ~23 N.m
        repeat(15) {
            t += 500L
            val f = frameAt(t, rpm = 1100, mapBar = 0.60, diffBar = 0.85, speedKmh = 15.2, loadPct = 24.0)
            val m = DiagnosticoMetrics.compute(f, cfg, 0.0, listOf(0.15), null)
            engine.observeFrame(f, m, params2, null)
        }

        val cmp = engine.compareRegimes(reg1, reg2, minN = 10L)
        assertTrue(cmp.getBoolean("ok"))
        val effects = cmp.getJSONArray("effects")
        assertTrue(effects.length() > 0)
        val torqueEff = (0 until effects.length())
            .map { effects.getJSONObject(it) }
            .first { it.optString("outcome") == "RETOMADA_BAIXA_TORQUE_NM" }
        assertTrue(torqueEff.getBoolean("sufficient"))
        assertTrue(torqueEff.getDouble("meanAfter") < torqueEff.getDouble("meanBefore"))
        assertTrue(torqueEff.getString("summary").contains("RIF_PRESS_DIFF[0] 1.05→0.70"))
    }

    @Test
    fun ranksFactorsByMeasuredEffectAndMarksInsufficientSamples() {
        val engine = CrossCorrelationEngine(minSamplesPerGroup = 10L)
        val cfg = VehicleConfig()
        val params = EcuReadOnlyParams(rifPressDiff0Mbar = 1050)
        engine.onParametersSnapshot(mapOf("RIF_PRESS_DIFF[0]" to "1.05"), 1_000L)

        var t = 1_000L
        // 15 amostras SEM pressão baixa: torque ~31 N.m em 2a < 1500 rpm
        repeat(15) {
            val f = frameAt(t, rpm = 1150, mapBar = 0.60, diffBar = 1.65, speedKmh = 15.8, loadPct = 33.0)
            val m = DiagnosticoMetrics.compute(f, cfg, 0.2, listOf(0.45), null)
            engine.observeFrame(f, m, params, null)
            t += 400L
        }
        // 14 amostras COM pressão < 1,1 bar: torque cai para ~21 N.m
        repeat(14) {
            val f = frameAt(t, rpm = 1150, mapBar = 0.60, diffBar = 0.95, speedKmh = 15.8, loadPct = 22.0)
            val m = DiagnosticoMetrics.compute(f, cfg, 0.0, listOf(0.45), null)
            engine.observeFrame(f, m, params, null)
            t += 400L
        }

        val ranked = engine.rankDrivers(minN = 10L)
        assertTrue(ranked.length() > 0)
        val top = (0 until ranked.length()).map { ranked.getJSONObject(it) }
            .first { it.optString("outcome") == "RETOMADA_BAIXA_TORQUE_NM" && it.optBoolean("sufficient") }
        assertEquals("PRESSAO_GAS_BAIXA_1_1", top.getString("factor"))
        assertTrue(top.getBoolean("worsensOutcome"))
        assertTrue(top.getDouble("meanWithout") > top.getDouble("meanWith") + 5.0)
        assertTrue(top.getString("summary").contains("pressão do gás < 1,1 bar"))

        // Quando exige minN = 20 -> deve marcar insuficiente
        val rankedStrict = engine.rankDrivers(minN = 20L)
        val firstStrict = rankedStrict.getJSONObject(0)
        assertFalse(firstStrict.getBoolean("sufficient"))
        assertTrue(firstStrict.getString("summary").contains("insuficiente"))
    }
}
