package com.omegas.prohub.autocal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Carro sintético QUALQUER: o gás deve pedir q × o tempo da gasolina no mesmo ar. O aprendiz tem de recuperar q sem conhecer o carro. */
class EquivalenceLearnerTest {
    private fun feed(l: EquivalenceLearner, qTrue: Double, mapBar: Double, rpm: Int, frames: Int, seed: Int) {
        val rnd = Random(seed)
        var now = 0L
        repeat(frames) {
            val petrol = 2.0 + 10.0 * mapBar                         // lei arbitrária do carro sintético
            val noise = 1.0 + (rnd.nextDouble() - 0.5) * 0.04
            l.offer(rpm, mapBar, petrol * noise, "GASOLINA", 0, now)
            l.offer(rpm, mapBar, petrol * qTrue * noise, "GNV", 0, now)
            now += 100
        }
    }

    @Test fun recuperaQSemConhecerOCarro() {
        val l = EquivalenceLearner(null)
        feed(l, 0.85, 0.42, 1500, 6000, 1)           // gás 15 % mais rico
        val rows = l.snapshot().getJSONArray("rows")
        assertEquals(1, rows.length())
        val r = rows.getJSONObject(0)
        assertEquals(0.85, r.getDouble("q"), 0.01)
        assertEquals("ALTA", r.getString("confidence"))
    }

    @Test fun semDiferencaNaoViraSugestao() {
        val l = EquivalenceLearner(null)
        feed(l, 1.0, 0.6, 2000, 6000, 2)
        val r = l.snapshot().getJSONArray("rows").getJSONObject(0)
        assertEquals("SEM_DIFERENCA", r.getString("confidence"))
    }

    @Test fun poucosDadosNaoGeraLinha() {
        val l = EquivalenceLearner(null)
        feed(l, 0.8, 0.5, 1800, 10, 3)
        assertEquals(0, l.snapshot().getJSONArray("rows").length())
    }

    @Test fun corteETransicaoNaoEntram() {
        val l = EquivalenceLearner(null)
        repeat(500) { l.offer(1500, 0.4, 3.0, "CUTOFF", 0, it * 100L); l.offer(1500, 0.4, 3.0, "TRANSICAO", 0, it * 100L) }
        assertEquals(0L, l.snapshot().getLong("petrolSamples") + l.snapshot().getLong("gnvSamples"))
    }

    @Test fun regimeInstavelEhIgnorado() {
        val l = EquivalenceLearner(null)
        repeat(500) { l.offer(1500, 0.4, 3.0, "GASOLINA", 80, it * 100L) }   // 80 rpm/ciclo a 1500 rpm = instável
        assertTrue(l.snapshot().getLong("petrolSamples") == 0L)
    }
}
