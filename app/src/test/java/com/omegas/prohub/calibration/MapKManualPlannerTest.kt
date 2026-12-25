package com.omegas.prohub.calibration

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MapKManualPlannerTest {
    @Test
    fun percentAdjustmentMatchesExistingManualSemantics() {
        assertEquals(134, MapKManualPlanner.target(120, "percent", 12.0))
        assertEquals(114, MapKManualPlanner.target(120, "percent", -5.0))
    }

    @Test
    fun deltaAndAbsoluteTargetAreNormalizedInKotlin() {
        assertEquals(125, MapKManualPlanner.target(120, "delta", 5.0))
        assertEquals(150, MapKManualPlanner.target(120, "target", 150.0))
    }

    @Test
    fun safetyBoundsRemainIdentical() {
        assertEquals(100, MapKManualPlanner.target(120, "target", 10.0))
        assertEquals(255, MapKManualPlanner.target(120, "target", 999.0))
        assertEquals(100, MapKManualPlanner.target(101, "delta", -50.0))
    }

    @Test
    fun invalidModeIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            MapKManualPlanner.target(120, "automatic", 5.0)
        }
    }
}

class MapKManualPlannerDirecaoTest {
    @Test
    fun resultado_no_sentido_contrario_ao_pedido_e_recusado() {
        // 95 − 2% daria 93, e o piso 100 transformaria a redução em aumento
        for ((modo, ajuste) in listOf("percent" to -2.0, "delta" to -1.0, "target" to 90.0)) {
            val erro = assertThrows(IllegalArgumentException::class.java) { MapKManualPlanner.target(95, modo, ajuste) }
            assertTrue(erro.message!!, erro.message!!.contains("95"))
        }
        val previa = MapKManualPlanner.preview("""[{"row":0,"column":0,"current":95}]""", "percent", -2.0)
        assertFalse(previa.getBoolean("ok"))
    }

    @Test
    fun corte_no_limite_e_avisado() {
        val previa = MapKManualPlanner.preview(
            """[{"row":0,"column":0,"current":253},{"row":0,"column":1,"current":120}]""", "percent", 6.0,
        )
        assertEquals(255, previa.getJSONArray("items").getJSONObject(0).getInt("target"))
        assertTrue(previa.getJSONArray("items").getJSONObject(0).getBoolean("limited"))
        assertFalse(previa.getJSONArray("items").getJSONObject(1).getBoolean("limited"))
        assertEquals(1, previa.getInt("limitedCount"))
    }

    @Test
    fun subir_quem_esta_abaixo_do_piso_continua_valendo() {
        assertEquals(100, MapKManualPlanner.target(95, "percent", 2.0))
        assertEquals(100, MapKManualPlanner.target(95, "target", 100.0))
    }
}
