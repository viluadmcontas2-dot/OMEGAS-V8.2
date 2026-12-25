package com.omegas.prohub.autocal

import com.omegas.prohub.ecu.Mp48SerialScheduler
import com.omegas.prohub.ecu.Mp48SerialUnit
import com.omegas.prohub.ecu.Mp48WorkClass
import com.omegas.prohub.usb.UsbProtocolReply
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Faixas de RPM (GIRI_PER_K) com central falsa em BYTES: leitura 29 3D 00 e um `14 3D 00 <índice> lo hi soma` por coluna. */
class KRpmBinsWriterTest {
    private val fabrica = intArrayOf(850, 1350, 1850, 2500, 3000, 3500, 4000, 4500, 5000, 5500, 6000, 6500)
    private val preset = intArrayOf(500, 700, 850, 1050, 1300, 1600, 2000, 2500, 3000, 3600, 4500, 6000)

    private class Central(var values: IntArray) : Mp48SerialScheduler {
        var session = 5L
        @Volatile var connected = true
        var nakFromWrite = Int.MAX_VALUE
        var cableDropsAtWrite = Int.MAX_VALUE
        var storeNothing = false
        var writes = 0
        /** Vetor guardado na central depois de cada quadro aceito. */
        val states = ArrayList<IntArray>()
        val frames = ArrayList<ByteArray>()
        override fun isConnected() = connected
        override fun currentSessionId() = session
        override fun transaction(request: ByteArray, reason: String, timeoutMs: Int, purgeBefore: Boolean, expectedSessionId: Long, workClass: Mp48WorkClass, telemetryAfter: Boolean) = handle(request)
        override fun <T> unit(reason: String, expectedSessionId: Long, workClass: Mp48WorkClass, telemetryAfter: Boolean, waitTimeoutMs: Long, block: (Mp48SerialUnit) -> T): T =
            block(object : Mp48SerialUnit {
                override val sessionId = session
                override fun transaction(request: ByteArray, reason: String, timeoutMs: Int, purgeBefore: Boolean) = handle(request)
            })
        private fun handle(request: ByteArray): UsbProtocolReply {
            if (!connected) return UsbProtocolReply(false, error = "sem cabo", request = request)
            frames += request
            if (request[0].toInt() == 0x29) {
                val p = ByteArray(24) { i -> ((values[i / 2] shr (8 * (i % 2))) and 0xFF).toByte() }
                return UsbProtocolReply(true, 0x53, p, request, rawResponse = request + byteArrayOf(0x53, 24) + p)
            }
            writes++
            if (writes >= cableDropsAtWrite) { connected = false; return UsbProtocolReply(false, error = "sem cabo", request = request) }
            val ok = writes < nakFromWrite
            if (ok && !storeNothing) {
                values = values.copyOf().also { it[request[3].toInt()] = (request[4].toInt() and 0xFF) or ((request[5].toInt() and 0xFF) shl 8) }
                states += values.copyOf()
            }
            return UsbProtocolReply(ok, if (ok) 0x53 else 0xCA, request = request, rawResponse = request + byteArrayOf(0x53, 0, 0x53))
        }
    }

    private fun writer(c: Central) = KRpmBinsWriter(c, { _, _ -> }, { _, _, _ -> })
    private fun changes(before: IntArray, after: IntArray) =
        JSONObject().also { o -> after.indices.filter { after[it] != before[it] }.forEach { o.put(it.toString(), after[it]) } }.toString()
    private fun waitFor(w: KRpmBinsWriter, state: String): JSONObject {
        val end = System.nanoTime() + 5_000_000_000L
        while (true) {
            val s = JSONObject(w.statusJson())
            if (s.getString("state") == state && !s.getBoolean("busy")) return s
            check(System.nanoTime() < end) { "esperando $state: $s" }
            Thread.sleep(2)
        }
    }
    private fun gravar(c: Central, w: KRpmBinsWriter, after: IntArray): JSONObject {
        assertTrue(w.prepare(changes(c.values, after)).getBoolean("ok"))
        val ready = waitFor(w, "READY")
        assertTrue(w.confirm(ready.getString("token")).getBoolean("ok"))
        return waitFor(w, "DONE")
    }
    private fun crescente(v: IntArray) = (1 until v.size).all { v[it] - v[it - 1] >= KRpmBinsCore.MIN_GAP }

    @Test fun `nenhum corte no meio deixa a central fora de ordem`() {
        val misto = intArrayOf(850, 1100, 1900, 2700, 2900, 3600, 3900, 4400, 5200, 5600, 6100, 7000)
        for ((de, para) in listOf(fabrica to preset, preset to fabrica, fabrica to misto, misto to preset, preset to misto)) {
            val c = Central(de.copyOf())
            val done = gravar(c, writer(c), para)
            assertEquals(done.toString(), "CONFIRMED", done.getString("outcome"))
            c.states.forEach { assertTrue("${de.toList()} → ${para.toList()} passou por ${it.toList()}", crescente(it)) }
        }
    }

    @Test fun `coluna 1 so aceita o valor lido, 500 ou o de fabrica`() {
        val c = Central(fabrica.copyOf().also { it[0] = 900 })
        val w = writer(c)
        for (ruim in listOf(600, 501, 1000)) {
            assertTrue(w.prepare("""{"0":$ruim}""").getBoolean("ok"))
            val s = waitFor(w, "ERROR")
            assertTrue(s.getString("message"), s.getString("message").contains("coluna 1"))
        }
        assertTrue(c.writes == 0)
        assertEquals("CONFIRMED", gravar(c, w, c.values.copyOf().also { it[1] = 1400 }).getString("outcome")) // coluna 1 = 900, sem mudança
        assertEquals("CONFIRMED", gravar(c, w, c.values.copyOf().also { it[0] = 500 }).getString("outcome"))
        assertEquals("CONFIRMED", gravar(c, w, c.values.copyOf().also { it[0] = 850 }).getString("outcome"))
    }

    @Test fun `valor invalido ou fora de ordem nao envia quadro de escrita`() {
        val c = Central(fabrica.copyOf())
        val w = writer(c)
        for (ruim in listOf("""{"1":200}""", """{"11":9000}""", """{"12":1}""", """{"1":1.5}""", """{"1":"x"}""", "{}")) {
            assertFalse(ruim, w.prepare(ruim).getBoolean("ok"))
        }
        assertTrue(w.prepare("""{"2":1360}""").getBoolean("ok")) // encosta na coluna 2
        waitFor(w, "ERROR")
        assertEquals(0, c.writes)
    }

    @Test fun `NAK no meio e PARTIAL, nunca gravado`() {
        val c = Central(fabrica.copyOf()).apply { nakFromWrite = 3 }
        val done = gravar(c, writer(c), preset)
        assertEquals("PARTIAL", done.getString("outcome"))
        assertEquals(2, done.getJSONArray("written").length())
        assertEquals("para no primeiro sem ACK", 3, c.writes)
        assertFalse(done.getString("message").contains("Gravado e conferido"))
    }

    @Test fun `leitura de volta diferente nao e gravado`() {
        val c = Central(fabrica.copyOf()).apply { storeNothing = true }
        val done = gravar(c, writer(c), preset)
        assertEquals("READBACK_DIVERGED", done.getString("outcome"))
    }

    @Test fun `cabo solta no meio e a leitura de volta falha`() {
        val c = Central(fabrica.copyOf()).apply { cableDropsAtWrite = 2 }
        val done = gravar(c, writer(c), preset)
        assertEquals("READBACK_FAILED", done.getString("outcome"))
        assertTrue(done.isNull("readback"))
    }

    @Test fun `token velho ou de outra sessao e recusado`() {
        val c = Central(fabrica.copyOf())
        val w = writer(c)
        w.prepare(changes(fabrica, preset)); val primeiro = waitFor(w, "READY").getString("token")
        w.prepare(changes(fabrica, preset)); val segundo = waitFor(w, "READY").getString("token")
        assertFalse(w.confirm(primeiro).getBoolean("ok"))
        c.session = 6L
        assertFalse(w.confirm(segundo).getBoolean("ok"))
        assertEquals(0, c.writes)
    }

    @Test fun `dois confirmar seguidos gravam uma vez`() {
        val c = Central(fabrica.copyOf())
        val w = writer(c)
        w.prepare(changes(fabrica, preset)); val token = waitFor(w, "READY").getString("token")
        assertTrue(w.confirm(token).getBoolean("ok"))
        assertFalse(w.confirm(token).getBoolean("ok"))
        waitFor(w, "DONE")
        assertFalse("o mesmo token depois de gravado", w.confirm(token).getBoolean("ok"))
        assertEquals(12, c.writes)
    }

    private fun desfazer(w: KRpmBinsWriter): JSONObject {
        assertTrue(w.prepareUndo().getBoolean("ok"))
        val ready = waitFor(w, "READY")
        assertTrue(w.confirm(ready.getString("token")).getBoolean("ok"))
        return waitFor(w, "DONE")
    }

    @Test fun `desfazer volta ao que era, inclusive a coluna 1, pelo mesmo caminho conferido`() {
        val original = fabrica.copyOf().also { it[0] = 900 }
        val c = Central(original.copyOf())
        val w = writer(c)
        assertFalse(w.prepareUndo().getBoolean("ok")) // nada gravado ainda
        gravar(c, w, preset)
        assertEquals("CONFIRMED", desfazer(w).getString("outcome"))
        assertEquals(original.toList(), c.values.toList())
    }

    @Test fun `desfazer depois de parcial, mesmo se o desfazer tambem parar no meio`() {
        val c = Central(fabrica.copyOf()).apply { nakFromWrite = 4 }
        val w = writer(c)
        assertEquals("PARTIAL", gravar(c, w, preset).getString("outcome"))
        c.writes = 0; c.nakFromWrite = 2
        assertEquals("PARTIAL", desfazer(w).getString("outcome"))
        c.nakFromWrite = Int.MAX_VALUE
        assertEquals("CONFIRMED", desfazer(w).getString("outcome"))
        assertEquals(fabrica.toList(), c.values.toList())
    }
}
