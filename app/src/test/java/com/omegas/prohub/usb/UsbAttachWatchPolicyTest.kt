package com.omegas.prohub.usb

import org.junit.Assert.assertEquals
import org.junit.Test

class UsbAttachWatchPolicyTest {
    private val dev = "/dev/bus/usb/001/002"
    private val other = "/dev/bus/usb/001/003"

    private fun decide(
        present: String? = dev,
        permission: Boolean = false,
        pending: String? = null,
        denied: String = "",
        manual: Boolean = false,
    ) = UsbAttachWatchPolicy.decide(manual, present, permission, pending, denied)

    @Test
    fun `cabo ausente esquece permissao pendente ou negada`() {
        assertEquals(UsbWatchAction.FORGET, decide(present = null, pending = dev))
        assertEquals(UsbWatchAction.FORGET, decide(present = null, denied = dev))
    }

    @Test
    fun `permissao concedida abre mesmo sem a resposta do pedido`() {
        assertEquals(UsbWatchAction.CONNECT, decide(permission = true, pending = dev))
        assertEquals(UsbWatchAction.CONNECT, decide(permission = true, denied = dev))
    }

    @Test
    fun `pedido pendente de outro endereco nao trava o cabo recolocado`() {
        assertEquals(UsbWatchAction.CONNECT, decide(present = other, pending = dev))
    }

    @Test
    fun `no mesmo cabo nao repete o aviso pendente ou negado`() {
        assertEquals(UsbWatchAction.WAIT, decide(pending = dev))
        assertEquals(UsbWatchAction.WAIT, decide(denied = dev))
    }

    @Test
    fun `desconexao pelo botao vale so enquanto o cabo continua la`() {
        assertEquals(UsbWatchAction.FORGET, decide(present = null, manual = true))
    }

    @Test
    fun `desconexao manual nunca religa sozinha`() {
        assertEquals(UsbWatchAction.WAIT, decide(permission = true, manual = true))
    }
}
