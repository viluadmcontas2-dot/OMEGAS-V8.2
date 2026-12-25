package com.omegas.prohub.calibration

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** O piso do Mapa K nunca inverte o pedido, mesmo quando o arredondamento o esconde (achado da juíza). */
class MapKPedidoSemArredondarTest {
    private fun recusado(current: Int, mode: String, adjustment: Double) = assertTrue(
        "$current $mode $adjustment", runCatching { MapKManualPlanner.target(current, mode, adjustment) }.isFailure,
    )

    @Test fun pedido_pequeno_abaixo_do_piso_nao_vira_subida() {
        recusado(95, "percent", -0.5)
        recusado(90, "percent", -0.5)
        recusado(95, "percent", 0.0)
        recusado(95, "delta", -0.4)
        recusado(95, "target", 94.6)
    }

    @Test fun sem_inversao_continua_valendo() {
        assertEquals(150, MapKManualPlanner.target(150, "percent", 0.1))
        assertEquals(100, MapKManualPlanner.target(95, "percent", 2.0))
    }
}
