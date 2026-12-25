package com.omegas.prohub.autocal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Aprendizado rápido: os dois sentidos (META 2) e o próximo melhor passo (META 4). */
class EquivalenceLedgerLearningTest {
    private var t = 0L

    /** [n] leituras estáveis (3 quadros cada) no mesmo ponto. */
    private fun drive(ledger: EquivalenceLedger, fuel: String, rpm: Double, map: Double, n: Int) {
        repeat(n * 3) { ledger.accept(EquivalenceLedger.Frame(t, fuel, rpm, map, 5.0)); t += 280 }
    }

    @Test
    fun `GNV medido antes da gasolina vira par quando a gasolina chega`() {
        val ledger = EquivalenceLedger(null) { 0L }
        drive(ledger, "GNV", 2000.0, 0.40, 10)
        assertEquals(0, ledger.pairs().size)
        drive(ledger, "GASOLINA", 2000.0, 0.40, 2)
        assertEquals(10, ledger.pairs().size)
    }

    @Test
    fun `GNV guardado em disco casa com gasolina feita depois de reiniciar`() {
        val dir = Files.createTempDirectory("ledger").toFile()
        val file = File(dir, "l.json")
        EquivalenceLedger(file) { 0L }.apply { drive(this, "GNV", 2000.0, 0.40, 10); flush() }
        val reloaded = EquivalenceLedger(file) { 0L }
        drive(reloaded, "GASOLINA", 2000.0, 0.40, 2)
        assertEquals(10, reloaded.pairs().size)
        dir.deleteRecursively()
    }

    @Test
    fun `gasolina de depois nao ressuscita GNV de calibracao antiga`() {
        val ledger = EquivalenceLedger(null) { 0L }
        drive(ledger, "GNV", 2000.0, 0.40, 10)
        ledger.resetGas("CURVA_K_GRAVADA")
        drive(ledger, "GASOLINA", 2000.0, 0.40, 2)
        assertEquals(0, ledger.pairs().size)
    }

    @Test
    fun `gasolina readquirida serve para o GNV ja guardado`() {
        val ledger = EquivalenceLedger(null) { 0L }
        ledger.notePetrolGeneration(1L, 0)
        drive(ledger, "GNV", 2000.0, 0.40, 10)
        drive(ledger, "GASOLINA", 2000.0, 0.40, 2)
        assertTrue(ledger.notePetrolGeneration(1L, 1))
        assertEquals(0, ledger.pairs().size)
        drive(ledger, "GASOLINA", 2000.0, 0.40, 2)
        assertEquals(10, ledger.pairs().size)
    }

    @Test
    fun `sem GNV guardado nao ha dica e o que falta e desconhecido`() {
        val step = EquivalenceLedger(null) { 0L }.nextStep()
        assertTrue(step.isNull("condition"))
        assertTrue(step.isNull("missingReadings"))
        assertEquals("SEM_GNV_GUARDADO", step.getString("reason"))
    }

    @Test
    fun `dica pede a condicao com mais GNV sem gasolina e passa para a proxima`() {
        val ledger = EquivalenceLedger(null) { 0L }
        drive(ledger, "GNV", 2000.0, 0.40, 10)
        drive(ledger, "GNV", 900.0, 0.35, 3)
        val first = ledger.nextStep()
        assertEquals("G2100_LEVE", first.getString("condition"))
        assertEquals(2, first.getInt("missingReadings"))
        assertEquals(10, first.getInt("gnvReadings"))
        assertTrue(first.getString("text").contains("gasolina"))
        drive(ledger, "GASOLINA", 2000.0, 0.40, 2)
        assertEquals("LENTA", ledger.nextStep().getString("condition"))
        drive(ledger, "GASOLINA", 900.0, 0.35, 2)
        assertEquals("TUDO_COMPARADO", ledger.nextStep().getString("reason"))
    }

    @Test
    fun `dica nunca pede carga forte`() {
        val ledger = EquivalenceLedger(null) { 0L }
        drive(ledger, "GNV", 3500.0, 0.90, 10)
        val step = ledger.nextStep()
        assertTrue(step.isNull("condition"))
        assertEquals("SEM_CONDICAO_SEGURA", step.getString("reason"))
    }
}
