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
        assertEquals("Gravei só uma parte: 2 de 3. Veja o que ficou na central.", status.getString("message"))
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
        assertEquals("A gravação falhou. A central continua como antes.", status.getString("message"))
    }

    @Test fun unpluggedCableMeansUnknownAndNextWriteRequiresANewRead() {
        ecu.unplugOn = frame(5)
        val status = write()
        val details = status.getJSONObject("details")
        assertFalse(details.getBoolean("readbackKnown"))
        assertFalse(details.has("written"))
        assertTrue(status.getString("message"), status.getString("message").startsWith("Não sei como ficou na central"))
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

    private val releitura = "releitura da Curva K após falha"

    /** Faz o 2º ponto falhar e deixa [meanwhile] agir antes de a releitura responder. */
    private fun writeFailing(meanwhile: () -> Unit): JSONObject {
        ecu.forced[frame(5)] = FakeKEcuScheduler.TIMEOUT
        ecu.hold(releitura)
        val points = JSONArray()
        listOf(3, 5, 7).forEach { points.put(JSONObject().put("index", it).put("currentRaw", 16_384).put("targetRaw", 18_000)) }
        assertTrue(manager.startBatchWrite(points).optBoolean("ok"))
        ecu.awaitEntered(releitura)
        meanwhile()
        ecu.release(releitura)
        val end = System.nanoTime() + 5_000_000_000L
        while (manager.isBusy()) { check(System.nanoTime() < end); Thread.sleep(5) }
        return JSONObject(manager.statusJson())
    }

    @Test fun everyPointLandedDespiteALostAckIsRecorded() {
        ecu.lostAck += frame(7)
        val status = write()
        assertEquals("BATCH_CONFIRMED", status.getString("state"))
        assertEquals("Gravado", status.getString("message"))
        assertTrue(status.getJSONObject("details").getBoolean("readbackValid"))
        assertFalse(manager.readCurve().has("interrupted"))
    }

    @Test fun sessionChangeDuringRecoveryMeansUnknown() {
        val status = writeFailing { ecu.session = 8L }
        assertFalse(status.getJSONObject("details").getBoolean("readbackKnown"))
    }

    @Test fun thirdValueCountsAsMixture() {
        val status = writeFailing { ecu.factors[3] = 16_384; ecu.factors[5] = 24_576 }
        assertEquals("Gravei só uma parte: 0 de 3. Veja o que ficou na central.", status.getString("message"))
        assertTrue(status.getJSONObject("details").getBoolean("partial"))
    }

    @Test fun attemptedPointsSurviveClosingTheApp() {
        ecu.forced[frame(5)] = FakeKEcuScheduler.TIMEOUT
        write()
        manager.close()
        manager = KFactorManager(dir, ecu, RingLog(), {})
        val points = manager.readCurve().getJSONObject("interrupted").getJSONArray("points")
        assertEquals(3, points.length())
        assertEquals(16_384, points.getJSONObject(0).getInt("currentRaw"))
        assertEquals(18_000, points.getJSONObject(0).getInt("targetRaw"))
        // só leitura: reler de novo continua avisando e não grava nada
        val before = writesSent()
        assertTrue(manager.readCurve().has("interrupted"))
        assertEquals(before, writesSent())
    }

    @Test fun undoThatFailsKeepsTheOriginalValuesAndUndoThatWorksClearsThem() {
        ecu.forced[frame(7)] = FakeKEcuScheduler.TIMEOUT
        write()
        assertTrue(manager.readCurve().has("interrupted"))
        ecu.forced[frame(5, 16_384)] = FakeKEcuScheduler.TIMEOUT
        fun undo(vararg indices: Int) {
            val points = JSONArray()
            indices.forEach { points.put(JSONObject().put("index", it).put("currentRaw", 18_000).put("targetRaw", 16_384)) }
            assertTrue(manager.startBatchWrite(points).optBoolean("ok"))
            val end = System.nanoTime() + 5_000_000_000L
            while (manager.isBusy()) { check(System.nanoTime() < end); Thread.sleep(5) }
        }
        undo(3, 5)
        val kept = manager.readCurve().getJSONObject("interrupted").getJSONArray("points")
        assertEquals(18_000, kept.getJSONObject(1).getInt("targetRaw"))
        assertEquals(16_384, kept.getJSONObject(1).getInt("currentRaw"))
        ecu.forced.clear()
        undo(5)
        assertFalse(manager.readCurve().has("interrupted"))
    }

    private fun reopen(): JSONObject {
        manager.close()
        manager = KFactorManager(dir, ecu, RingLog(), {})
        return manager.readCurve()
    }

    @Test fun pendingFromAnotherCurveIsFlaggedSoNothingIsUndone() {
        ecu.forced[frame(5)] = FakeKEcuScheduler.TIMEOUT
        write()
        assertFalse(manager.readCurve().getJSONObject("interrupted").optBoolean("curveChanged"))
        ecu.factors[10] = 18_000 // outra central, ou a curva mudou depois: ponto fora do lote
        assertTrue(reopen().getJSONObject("interrupted").getBoolean("curveChanged"))
        // mesmo que o lote pareça "todo no antes", a pendência não é dada como resolvida
        ecu.factors[3] = 16_384
        assertTrue(manager.readCurve().getJSONObject("interrupted").getBoolean("curveChanged"))
        ecu.factors[10] = 16_384
        manager.readCurve() // esta leitura ainda conta o que houve e encerra a pendência
        assertFalse(manager.readCurve().has("interrupted"))
    }

    @Test fun batchWithAllThirtyPointsFlagsAValueThatIsNeitherBeforeNorTarget() {
        ecu.forced[frame(5)] = FakeKEcuScheduler.TIMEOUT
        val points = JSONArray()
        repeat(30) { points.put(JSONObject().put("index", it).put("currentRaw", 16_384).put("targetRaw", 18_000)) }
        assertTrue(manager.startBatchWrite(points).optBoolean("ok"))
        val end = System.nanoTime() + 5_000_000_000L
        while (manager.isBusy()) { check(System.nanoTime() < end); Thread.sleep(5) }
        ecu.factors[20] = 24_576
        assertTrue(reopen().getJSONObject("interrupted").getBoolean("curveChanged"))
    }

    @Test fun malformedPendingFileNeverBreaksTheRead() {
        for (bad in listOf("{\"points\":[{\"currentRaw\":1}]}", "{\"points\":[{\"index\":30,\"currentRaw\":1,\"targetRaw\":2}]}", "{\"points\":7}")) {
            File(dir, "k_factor_pending.json").writeText(bad)
            val read = manager.readCurve()
            assertTrue(bad, read.getBoolean("ok"))
            assertFalse(bad, read.has("interrupted"))
        }
    }

    @Test fun noPendingFileMeansNoWrite() {
        File(dir, "k_factor_pending.json").apply { mkdirs(); File(this, "x").writeText("x") }
        val status = write()
        assertEquals(0, writesSent())
        assertEquals("BATCH_FAILED", status.getString("state"))
    }
}
