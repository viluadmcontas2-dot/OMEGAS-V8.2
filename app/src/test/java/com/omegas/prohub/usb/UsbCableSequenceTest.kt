package com.omegas.prohub.usb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sequências de cabo/permissão sobre as mesmas duas decisões que o UsbSerialManager usa. */
class UsbCableSequenceTest {
    private class Cable {
        val request = UsbPermissionRequest()
        var present: String? = null
        var permission = false
        var pending: String? = null
        var denied = ""
        var requests = 0
        var open = false
        private var seq = 1

        fun plug(sameName: Boolean = false) {
            if (!sameName) seq++
            present = "/dev/bus/usb/001/$seq"
        }

        /** [seen] = o DETACHED chegou ao app; o Android sempre apaga a permissão ao tirar o cabo. */
        fun unplug(seen: Boolean = true) {
            val gone = present
            present = null
            permission = false
            open = false
            if (seen) {
                request.cableLeft(gone)
                pending = null
                denied = ""
            }
        }

        fun answer(name: String, granted: Boolean) {
            if (pending == name) pending = null
            if (granted) permission = true else if (request.denialIsFromPerson(name, name == present)) denied = name
        }

        fun tick() {
            if (open) return
            when (UsbAttachWatchPolicy.decide(false, present, permission, pending, denied)) {
                UsbWatchAction.FORGET -> { request.cableLeft(null); pending = null; denied = "" }
                UsbWatchAction.CONNECT -> if (permission) open = true else {
                    pending = present; request.requested(present!!); requests++
                }
                UsbWatchAction.WAIT -> {}
            }
        }
    }

    @Test
    fun `janela morta com o cabo nao conta como negacao, nas duas ordens`() {
        for (sameName in listOf(true, false)) {
            val c = Cable()
            c.plug(); c.tick()
            val asked = c.present!!
            c.unplug(); c.answer(asked, false)
            c.plug(sameName); c.answer(asked, false); c.tick()
            assertEquals("", c.denied)
            assertEquals(c.present, c.pending)
        }
    }

    @Test
    fun `janela morta com o cabo de volta no mesmo nome antes da resposta`() {
        val c = Cable()
        c.plug(); c.tick()
        val asked = c.present!!
        c.unplug(); c.plug(sameName = true)
        c.answer(asked, false); c.tick()
        assertEquals("", c.denied)
        assertEquals(asked, c.pending)
    }

    @Test
    fun `resposta antiga depois do pedido novo nao gera terceiro pedido`() {
        val c = Cable()
        c.plug(); c.tick()
        val old = c.present!!
        c.unplug(); c.plug(); c.tick()
        c.answer(old, false); c.tick()
        assertEquals(2, c.requests)
    }

    @Test
    fun `negacao da pessoa com o cabo no lugar vale e nao repete o pedido`() {
        val c = Cable()
        c.plug(); c.tick()
        c.answer(c.present!!, false)
        repeat(5) { c.tick() }
        assertEquals(c.present, c.denied)
        assertEquals(1, c.requests)
    }

    @Test
    fun `saida de outro aparelho nao apaga o nao da pessoa`() {
        val c = Cable()
        c.plug(); c.tick()
        val asked = c.present!!
        c.request.cableLeft("/dev/bus/usb/001/099")
        c.answer(asked, false); c.tick()
        assertEquals(asked, c.denied)
        assertEquals(1, c.requests)
    }

    @Test
    fun `vinte piscadas seguidas com permissao terminam com a porta aberta`() {
        val c = Cable()
        repeat(20) { i ->
            c.plug(sameName = i % 2 == 0); c.tick()
            c.unplug(seen = i % 3 != 0)
        }
        c.plug(); c.permission = true; c.tick()
        assertTrue(c.open)
    }
}
