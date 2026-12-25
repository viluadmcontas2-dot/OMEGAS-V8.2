package com.omegas.prohub.calibration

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

/** Cabo caiu e voltou entre ler e gravar: nenhum quadro sai para a central (Mapa K e Curva K). */
class KWritersNewSessionTest {
    private lateinit var dir: File
    private lateinit var ecu: FakeKEcuScheduler
    private lateinit var map: KWriteManager
    private lateinit var curve: KFactorManager
    private val point = JSONArray().put(JSONObject().put("index", 3).put("currentRaw", 16_384).put("targetRaw", 18_000))

    @Before fun setUp() {
        dir = Files.createTempDirectory("sessao-k").toFile()
        ecu = FakeKEcuScheduler()
        map = KWriteManager(dir, ecu, RingLog(), { false }, { true }, { true }, {})
        curve = KFactorManager(dir, ecu, RingLog(), {})
        assertTrue(map.readFullMap().optBoolean("ok"))
        assertTrue(curve.readCurve().optBoolean("ok"))
        ecu.sent.clear()
    }

    @After fun tearDown() { map.close(); curve.close(); dir.deleteRecursively() }

    private fun waitIdle(busy: () -> Boolean) {
        val end = System.nanoTime() + 5_000_000_000L
        while (busy()) {
            check(System.nanoTime() < end) { "tempo esgotado" }
            Thread.sleep(5)
        }
    }

    /** [notified]: o serviço já avisou os escritores da sessão nova, ou ainda não. */
    private fun newSession(notified: Boolean) {
        ecu.session = 8L
        if (notified) {
            map.beginUsbSession(8L)
            curve.beginUsbSession(8L)
        }
    }

    @Test fun mapKReadBeforeTheDropIsRefusedWithoutAnyFrame() {
        for (notified in listOf(true, false)) {
            newSession(notified)
            map.startWrite(0, 0, 120, 130)
            waitIdle(map::isBusy)
            assertEquals("avisado=$notified", 0, ecu.sent.size)
            assertEquals("BATCH_PARTIAL_FAILED", JSONObject(map.statusJson()).getString("state"))
        }
    }

    @Test fun curveKReadBeforeTheDropIsRefusedWithoutAnyFrame() {
        for (notified in listOf(true, false)) {
            newSession(notified)
            curve.startBatchWrite(point)
            waitIdle(curve::isBusy)
            assertEquals("avisado=$notified", 0, ecu.sent.size)
            assertTrue(JSONObject(curve.statusJson()).getString("state").contains("FAILED"))
        }
    }

    @Test fun dropWhileTheWriteWaitsForTheSerialSendsNothing() {
        ecu.hold("escrita direta")
        assertTrue(map.startWrite(0, 0, 120, 130).optBoolean("ok"))
        ecu.awaitEntered("escrita direta")
        newSession(notified = false)
        ecu.release("escrita direta")
        waitIdle(map::isBusy)
        assertEquals(ecu.sent.joinToString { FakeKEcuScheduler.key(it) }, 0, ecu.sent.size)
    }

    @Test fun curveDropWhileTheWriteWaitsForTheSerialSendsNothing() {
        ecu.hold("escrita direta")
        assertTrue(curve.startBatchWrite(point).optBoolean("ok"))
        ecu.awaitEntered("escrita direta")
        newSession(notified = false)
        ecu.release("escrita direta")
        waitIdle(curve::isBusy)
        assertEquals(0, ecu.sent.size)
    }
}
