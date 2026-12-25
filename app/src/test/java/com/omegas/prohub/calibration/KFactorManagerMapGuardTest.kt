package com.omegas.prohub.calibration

import com.omegas.prohub.ecu.KFactorProtocol
import com.omegas.prohub.ecu.Mp48Protocol
import com.omegas.prohub.util.RingLog
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Trava da Curva K: Mapa K > 200 (relido na hora; sem leitura, também) ⇒ nenhum ponto sobe acima de 1,5. Baixar sempre pode. */
class KFactorManagerMapGuardTest {
    private lateinit var dir: File
    private lateinit var ecu: FakeKEcuScheduler
    private lateinit var manager: KFactorManager

    @Before fun setUp() {
        dir = Files.createTempDirectory("kfactor-guard").toFile()
        ecu = FakeKEcuScheduler()
        manager = KFactorManager(dir, ecu, RingLog(), {})
    }

    @After fun tearDown() { manager.close(); dir.deleteRecursively() }

    private fun write(currentRaw: Int, targetRaw: Int): JSONObject {
        ecu.factors[3] = currentRaw
        assertTrue(manager.readCurve().optBoolean("ok"))
        val points = JSONArray().put(JSONObject().put("index", 3).put("currentRaw", currentRaw).put("targetRaw", targetRaw))
        assertTrue(manager.startBatchWrite(points).optBoolean("ok"))
        val end = System.nanoTime() + 5_000_000_000L
        while (manager.isBusy()) { check(System.nanoTime() < end); Thread.sleep(5) }
        return JSONObject(manager.statusJson())
    }

    private fun mapReads() = (0 until Mp48Protocol.MAP_ROWS).sumOf { ecu.count(Mp48Protocol.readKRow(it)) }

    private fun assertRefused(status: JSONObject, targetRaw: Int, word: String) {
        assertEquals("BATCH_FAILED", status.getString("state"))
        assertTrue(status.getString("message"), status.getString("message").contains(word))
        assertEquals(0, ecu.count(KFactorProtocol.writeFactor(3, targetRaw)))
    }

    @Test fun highMapCellRefusesRiseAbove15() {
        ecu.map[4][7] = 201
        assertRefused(write(16_384, 26_000), 26_000, "valor acima de 200")
    }

    @Test fun extraRowCountsToo() {
        ecu.map[Mp48Protocol.MAP_ROWS - 1][0] = 210
        assertRefused(write(16_384, 24_577), 24_577, "valor acima de 200")
    }

    @Test fun savedLowMapNeverReplacesTheReadingFromTheCentral() {
        File(dir, "k_map_cache.json").writeText(
            JSONObject().put("complete", true).put("sessionConfirmed", true).put("sessionId", 7L)
                .put("rows", JSONArray().put(JSONArray(listOf(120)))).toString(),
        )
        ecu.map[0][0] = 220
        assertRefused(write(16_384, 26_000), 26_000, "valor acima de 200")
    }

    @Test fun mapThatCannotBeReadRefuses() {
        ecu.forced[FakeKEcuScheduler.key(Mp48Protocol.readKRow(5))] = FakeKEcuScheduler.TIMEOUT
        assertRefused(write(16_384, 26_000), 26_000, "não consegui ler o Mapa K")
    }

    @Test fun lowMapAllowsRiseAbove15() {
        ecu.map[0][0] = 200
        assertEquals("BATCH_CONFIRMED", write(16_384, 26_000).getString("state"))
        assertEquals(Mp48Protocol.MAP_ROWS, mapReads())
    }

    @Test fun upTo15NeedsNoMap() {
        ecu.map[0][0] = 230
        assertEquals("BATCH_CONFIRMED", write(16_384, 24_576).getString("state"))
        assertEquals(0, mapReads())
    }

    @Test fun loweringIsAlwaysAllowed() {
        ecu.map[0][0] = 230
        assertEquals("BATCH_CONFIRMED", write(27_853, 26_000).getString("state"))
        assertEquals(0, mapReads())
    }

    @Test fun refusalSaysWhatWasNotDoneAndTheWayOut() {
        ecu.map[0][0] = 220
        ecu.factors[3] = 16_384
        assertTrue(manager.readCurve().optBoolean("ok"))
        fun message(reason: String): String {
            val points = JSONArray().put(JSONObject().put("index", 3).put("currentRaw", 16_384).put("targetRaw", 26_000))
            assertTrue(manager.startBatchWrite(points, reason).optBoolean("ok"))
            val end = System.nanoTime() + 5_000_000_000L
            while (manager.isBusy()) { check(System.nanoTime() < end); Thread.sleep(5) }
            val text = JSONObject(manager.statusJson()).getString("message")
            assertTrue(manager.readCurve().optBoolean("ok"))
            return text
        }
        assertEquals("Não desfiz: o Mapa K tem valor acima de 200. Baixe o mapa primeiro.", message("Desfazer gravação interrompida da Curva K"))
        assertEquals("Não restaurei: o Mapa K tem valor acima de 200. Baixe o mapa primeiro.", message("Restaurar backup Curva K x.json"))
        assertEquals("Não gravei: o Mapa K tem valor acima de 200. Baixe o mapa primeiro.", message("Ajuste manual"))
    }
}
