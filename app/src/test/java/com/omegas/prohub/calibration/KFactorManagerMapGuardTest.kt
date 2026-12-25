package com.omegas.prohub.calibration

import com.omegas.prohub.ecu.KFactorProtocol
import com.omegas.prohub.util.RingLog
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Trava da Curva K: Mapa K > 200 (ou não lido nesta conexão) ⇒ nenhum ponto sobe acima de 1,5. Baixar sempre pode. */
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

    /** Mesmo arquivo que o KWriteManager grava ao ler o mapa. */
    private fun mapRead(maxCell: Int, sessionId: Long = 7L) = File(dir, "k_map_cache.json").writeText(
        JSONObject().put("complete", true).put("sessionConfirmed", true).put("sessionId", sessionId)
            .put("rows", JSONArray().put(JSONArray(listOf(120, maxCell)))).put("extraRow", JSONArray(listOf(120)))
            .toString(),
    )

    private fun write(currentRaw: Int, targetRaw: Int): JSONObject {
        ecu.factors[3] = currentRaw
        assertTrue(manager.readCurve().optBoolean("ok"))
        val points = JSONArray().put(JSONObject().put("index", 3).put("currentRaw", currentRaw).put("targetRaw", targetRaw))
        val result = manager.startBatchWrite(points)
        val end = System.nanoTime() + 5_000_000_000L
        while (manager.isBusy()) { check(System.nanoTime() < end); Thread.sleep(5) }
        return result
    }

    private fun assertRefused(result: JSONObject, targetRaw: Int, word: String) {
        assertFalse(result.optBoolean("ok"))
        assertTrue(result.getString("error"), result.getString("error").contains(word))
        assertEquals(0, ecu.count(KFactorProtocol.writeFactor(3, targetRaw)))
    }

    @Test fun mapNotReadRefusesRiseAbove15() = assertRefused(write(16_384, 24_577), 24_577, "Mapa K ainda não foi lido")

    @Test fun mapFromAnotherConnectionCountsAsNotRead() {
        mapRead(150, sessionId = 6L)
        assertRefused(write(16_384, 26_000), 26_000, "Mapa K ainda não foi lido")
    }

    @Test fun highMapCellRefusesRiseAbove15() {
        mapRead(201)
        assertRefused(write(16_384, 26_000), 26_000, "acima de 200")
    }

    @Test fun exactly15IsAllowed() = assertTrue(write(16_384, 24_576).optBoolean("ok"))

    @Test fun lowMapAllowsRiseAbove15() {
        mapRead(200)
        assertTrue(write(16_384, 26_000).optBoolean("ok"))
    }

    @Test fun loweringIsAlwaysAllowed() {
        mapRead(230)
        assertTrue(write(27_853, 26_000).optBoolean("ok"))
    }
}
