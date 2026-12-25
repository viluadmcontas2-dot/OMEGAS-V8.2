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

/** Gravação da Curva K interrompida no meio do lote: a central é relida e o resultado diz o que ficou gravado. */
class KFactorManagerInterruptedWriteTest {
    private lateinit var dir: File
    private lateinit var ecu: FakeKEcuScheduler
    private lateinit var manager: KFactorManager

    @Before fun setUp() {
        dir = Files.createTempDirectory("kfactor-int").toFile()
        ecu = FakeKEcuScheduler()
        manager = KFactorManager(dir, ecu, RingLog(), {})
        assertTrue(manager.readCurve().optBoolean("ok"))
    }

    @After fun tearDown() { manager.close(); dir.deleteRecursively() }

    private fun frame(index: Int, raw: Int = 18_000) = FakeKEcuScheduler.key(KFactorProtocol.writeFactor(index, raw))
    private fun writesSent() = synchronized(ecu.sent) {
        ecu.sent.count { sent -> (0 until 30).any { i -> FakeKEcuScheduler.FACTOR_TARGETS.any { sent.contentEquals(KFactorProtocol.writeFactor(i, it)) } } }
    }

    private fun write(): JSONObject {
        val points = JSONArray()
        listOf(3, 5, 7).forEach { points.put(JSONObject().put("index", it).put("currentRaw", 16_384).put("targetRaw", 18_000)) }
        assertTrue(manager.startBatchWrite(points).optBoolean("ok"))
        val end = System.nanoTime() + 5_000_000_000L
        while (manager.isBusy()) { check(System.nanoTime() < end) { "lote não terminou" }; Thread.sleep(5) }
        return JSONObject(manager.statusJson())
    }

    private fun ints(array: JSONArray) = (0 until array.length()).map { array.getInt(it) }

    @Test fun lostAckOnSecondPointIsReadBackAndCountedAsWritten() {
        ecu.lostAck += frame(5)
        val status = write()
        val details = status.getJSONObject("details")
        assertEquals("BATCH_FAILED", status.getString("state"))
        assertTrue(details.getBoolean("readbackKnown"))
        assertEquals(listOf(3, 5), ints(details.getJSONArray("written")))
        assertEquals(listOf(7), ints(details.getJSONArray("pending")))
        assertTrue(details.getBoolean("partial"))
        assertTrue(status.getString("message"), status.getString("message").contains("só uma parte"))
        // o ponto que gravou sem confirmar entra no histórico, marcado como não confirmado pela central
        val events = details.getJSONArray("confirmedEvents")
        assertEquals(2, events.length())
        assertFalse(events.getJSONObject(1).getBoolean("acknowledged"))
        assertEquals(18_000, manager.cachedCurveJson().getJSONArray("factorsRaw").getInt(5))
    }

    @Test fun refusedSecondPointLeavesOnlyTheFirstWritten() {
        ecu.forced[frame(5)] = FakeKEcuScheduler.TIMEOUT
        val details = write().getJSONObject("details")
        assertEquals(listOf(3), ints(details.getJSONArray("written")))
        assertEquals(listOf(5, 7), ints(details.getJSONArray("pending")))
        assertTrue(details.getBoolean("partial"))
    }

    @Test fun nothingWrittenIsSaidAsNothingWritten() {
        ecu.forced[frame(3)] = FakeKEcuScheduler.TIMEOUT
        val status = write()
        assertFalse(status.getJSONObject("details").getBoolean("partial"))
        assertTrue(status.getString("message"), status.getString("message").startsWith("Nada foi gravado"))
    }

    @Test fun unpluggedCableMeansUnknownAndNextWriteRequiresANewRead() {
        ecu.unplugOn = frame(5)
        val status = write()
        val details = status.getJSONObject("details")
        assertFalse(details.getBoolean("readbackKnown"))
        assertFalse(details.has("written"))
        assertTrue(status.getString("message"), status.getString("message").startsWith("Não sei o que ficou gravado"))
        assertFalse(manager.cachedCurveJson().getBoolean("sessionConfirmed"))

        ecu.unplugOn = null
        ecu.connected = true
        val before = writesSent()
        assertTrue(write().getString("message").contains("Leia a curva"))
        assertEquals(before, writesSent())
    }

    @Test fun failureAfterAllAcksIsReadBackToo() {
        ecu.hold("conferência em segundo plano Curva K")
        val points = JSONArray().put(JSONObject().put("index", 3).put("currentRaw", 16_384).put("targetRaw", 18_000))
        assertTrue(manager.startBatchWrite(points).optBoolean("ok"))
        ecu.awaitEntered("conferência em segundo plano Curva K")
        ecu.connected = false
        ecu.release("conferência em segundo plano Curva K")
        val end = System.nanoTime() + 5_000_000_000L
        while (manager.isBusy()) { check(System.nanoTime() < end); Thread.sleep(5) }
        val status = JSONObject(manager.statusJson())
        assertEquals("BATCH_FAILED", status.getString("state"))
        assertFalse(status.getJSONObject("details").getBoolean("readbackKnown"))
        assertEquals("failed", JSONObject(manager.writeVerifyJson()).getString("phase"))
    }
}
