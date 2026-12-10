package com.omegas.prohub.service

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbSessionTransitionPolicyTest {
    @Test
    fun `first physical session is connected`() {
        assertEquals(
            UsbSessionTransition.CONNECTED,
            UsbSessionTransitionPolicy.classify(false, 0L, true, 4L),
        )
    }

    @Test
    fun `same connected generation is not a transition`() {
        assertEquals(
            UsbSessionTransition.NONE,
            UsbSessionTransitionPolicy.classify(true, 4L, true, 4L),
        )
    }

    @Test
    fun `true to true with a new session id is a physical generation change`() {
        assertEquals(
            UsbSessionTransition.GENERATION_CHANGED,
            UsbSessionTransitionPolicy.classify(true, 4L, true, 5L),
        )
    }

    @Test
    fun `disconnect closes the active generation`() {
        assertEquals(
            UsbSessionTransition.DISCONNECTED,
            UsbSessionTransitionPolicy.classify(true, 5L, false, 0L),
        )
    }
}

class ConnectionPolicyUnitTest {
    private fun run(vararg ev: ConnectionEvent, from: ConnectionState = ConnectionState()) =
        ev.fold(from) { s, e -> ConnectionPolicy.next(s, e) }

    @Test fun `caminho feliz passa por permissao, conectando, lendo e pronto`() {
        var s = ConnectionState()
        s = ConnectionPolicy.next(s, ConnectionEvent.PermissionRequested); assertEquals(ConnectionPhase.PERMISSAO, s.phase)
        s = ConnectionPolicy.next(s, ConnectionEvent.PermissionGranted); assertEquals(ConnectionPhase.CONECTANDO, s.phase)
        s = ConnectionPolicy.next(s, ConnectionEvent.Opened); assertEquals(ConnectionPhase.LENDO, s.phase)
        s = ConnectionPolicy.next(s, ConnectionEvent.Read(true)); assertEquals(ConnectionPhase.PRONTO, s.phase)
    }

    @Test fun `permissao negada nao tenta sozinha e attached limpa a negada`() {
        val negada = run(ConnectionEvent.PermissionDenied)
        assertEquals(ConnectionCause.SEM_PERMISSAO, negada.cause)
        assertEquals(negada, ConnectionPolicy.next(negada, ConnectionEvent.PermissionRequested))
        assertEquals(negada, ConnectionPolicy.next(negada, ConnectionEvent.UsbDetached))
        assertNull(ConnectionPolicy.next(negada, ConnectionEvent.UsbAttached).cause)
    }

    @Test fun `cabo ok mas central muda nunca vira pronto`() {
        var s = run(ConnectionEvent.UsbAttached, ConnectionEvent.Opened)
        repeat(ConnectionPolicy.MAX_READS_WITHOUT_FRAME - 1) { s = ConnectionPolicy.next(s, ConnectionEvent.Read(false)); assertNotEquals(ConnectionPhase.PRONTO, s.phase) }
        s = ConnectionPolicy.next(s, ConnectionEvent.Read(false))
        assertEquals(ConnectionPhase.PROBLEMA, s.phase)
        assertEquals(ConnectionCause.CENTRAL_NAO_RESPONDE, s.cause)
    }

    @Test fun `quadro valido zera a contagem`() {
        var s = run(ConnectionEvent.Opened)
        repeat(5) { s = ConnectionPolicy.next(s, ConnectionEvent.Read(false)) }
        s = ConnectionPolicy.next(s, ConnectionEvent.Read(true))
        assertEquals(0, s.readsWithoutFrame)
    }

    @Test fun `queda depois de ao vivo vira retomando e conta tentativas ate esgotar`() {
        var s = run(ConnectionEvent.Opened, ConnectionEvent.Read(true))
        repeat(ConnectionPolicy.MAX_RECONNECTS) { i ->
            s = ConnectionPolicy.next(s, ConnectionEvent.UsbDetached)
            assertEquals(ConnectionPhase.RETOMANDO, s.phase); assertEquals(i + 1, s.attempts)
        }
        s = ConnectionPolicy.next(s, ConnectionEvent.UsbDetached)
        assertEquals(ConnectionPhase.PROBLEMA, s.phase)
    }

    @Test fun `queda antes de ao vivo volta a procurar`() {
        assertEquals(ConnectionPhase.PROCURANDO, run(ConnectionEvent.Opened, ConnectionEvent.UsbDetached).phase)
    }

    @Test fun `aparelho incompativel e tentar de novo`() {
        val s = run(ConnectionEvent.IncompatibleDevice)
        assertEquals(ConnectionCause.APARELHO_INCOMPATIVEL, s.cause)
        assertEquals(ConnectionPhase.CONECTANDO, ConnectionPolicy.next(s, ConnectionEvent.UserRetry).phase)
    }
}

class ConnectionSupervisorUnitTest {
    @Test fun `attached manda conectar e negada manda mostrar problema`() {
        val sup = ConnectionSupervisor()
        assertEquals(ConnectionAction.CONNECT, sup.onEvent(ConnectionEvent.UsbAttached))
        assertEquals(ConnectionAction.SHOW_PROBLEM, sup.onEvent(ConnectionEvent.PermissionDenied))
        assertEquals(ConnectionAction.REQUEST_PERMISSION, sup.onEvent(ConnectionEvent.UserRetry))
    }

    @Test fun `servico observa porta, quadro valido e queda sem executar reconexao`() {
        val sup = ConnectionSupervisor()
        assertEquals(ConnectionAction.CONNECT, sup.observeUsbConnected())
        assertEquals(ConnectionPhase.LENDO, sup.state.phase)
        assertEquals(ConnectionAction.NONE, sup.observeValidFrame())
        assertEquals(ConnectionPhase.PRONTO, sup.state.phase)
        assertEquals(ConnectionAction.NONE, sup.observeUsbDisconnected())
        assertEquals(ConnectionPhase.RETOMANDO, sup.state.phase)
        assertEquals(1, sup.state.attempts)
        assertEquals(ConnectionAction.CONNECT, sup.observeUsbConnected())
        assertEquals(ConnectionPhase.LENDO, sup.state.phase)
    }

    @Test fun `leituras sem quadro pedem reinicio do nucleo e depois problema`() {
        val sup = ConnectionSupervisor()
        sup.onEvent(ConnectionEvent.Opened)
        val actions = (1..ConnectionPolicy.MAX_READS_WITHOUT_FRAME).map { sup.onEvent(ConnectionEvent.Read(false)) }
        assertTrue(ConnectionAction.RESTART_ENGINE in actions)
        assertEquals(ConnectionAction.SHOW_PROBLEM, actions.last())
    }

    @Test fun `pendencia so aparece no json e nunca dispara gravacao`() {
        val sup = ConnectionSupervisor()
        sup.pending = PendingWriteInfo("Mapa K", "Curva K")
        val j = sup.toJson()
        assertTrue(j.contains("\"fase\":\"PROCURANDO\"")); assertTrue(j.contains("Curva K"))
        assertEquals("null", ConnectionSupervisor().pendingJson())
    }

    @Test fun `permissao pendente e negada sao observadas sem executar transporte`() {
        val sup = ConnectionSupervisor()
        assertEquals(ConnectionAction.NONE, sup.observePermissionState(pending = true, denied = false))
        assertEquals(ConnectionPhase.PERMISSAO, sup.state.phase)

        assertEquals(ConnectionAction.SHOW_PROBLEM, sup.observePermissionState(pending = false, denied = true))
        assertEquals(ConnectionPhase.PROBLEMA, sup.state.phase)
        assertEquals(ConnectionCause.SEM_PERMISSAO, sup.state.cause)

        // Um estado neutro não deve apagar a causa nem solicitar CONNECT.
        assertEquals(ConnectionAction.NONE, sup.observePermissionState(pending = false, denied = false))
        assertEquals(ConnectionCause.SEM_PERMISSAO, sup.state.cause)
    }

    private fun engineStatus(
        state: String,
        handshakeNonRetryable: Boolean = false,
    ) = JSONObject()
        .put("state", state)
        .put("handshakeNonRetryable", handshakeNonRetryable)

    @Test fun `handshake em andamento nao afirma que a central esta pronta`() {
        val sup = ConnectionSupervisor()
        sup.observeUsbConnected()

        assertEquals(ConnectionAction.NONE, sup.observeEngineStatus(engineStatus("HANDSHAKE")))
        assertEquals(ConnectionPhase.CONECTANDO, sup.state.phase)
        assertEquals(ConnectionAction.NONE, sup.observeEngineStatus(engineStatus("ONLINE")))
        assertEquals(ConnectionPhase.LENDO, sup.state.phase)
        assertEquals(ConnectionAction.NONE, sup.observeValidFrame())
        assertEquals(ConnectionPhase.PRONTO, sup.state.phase)
    }

    @Test fun `resposta nao repetivel do handshake vira aparelho incompativel sem tentar conectar`() {
        val sup = ConnectionSupervisor()
        sup.observeUsbConnected()

        val action = sup.observeEngineStatus(
            engineStatus("RECOVERING_HARD", handshakeNonRetryable = true),
        )

        assertEquals(ConnectionAction.SHOW_PROBLEM, action)
        assertEquals(ConnectionPhase.PROBLEMA, sup.state.phase)
        assertEquals(ConnectionCause.APARELHO_INCOMPATIVEL, sup.state.cause)
    }

    @Test fun `falha persistente do handshake vira central sem resposta sem acionar transporte`() {
        val sup = ConnectionSupervisor()
        sup.observeUsbConnected()

        val action = sup.observeEngineStatus(
            engineStatus("RECOVERING_HARD"),
        )

        assertEquals(ConnectionAction.SHOW_PROBLEM, action)
        assertEquals(ConnectionPhase.PROBLEMA, sup.state.phase)
        assertEquals(ConnectionCause.CENTRAL_NAO_RESPONDE, sup.state.cause)
        assertEquals(ConnectionAction.NONE, sup.observeEngineStatus(engineStatus("RECOVERING_HARD")))
    }

    @Test fun `recuperacao depois de conexao valida continua retomando ate quadro valido`() {
        val sup = ConnectionSupervisor()
        sup.observeUsbConnected()
        sup.observeValidFrame()
        sup.observeUsbDisconnected()
        sup.observeUsbConnected()

        assertEquals(ConnectionAction.NONE, sup.observeEngineStatus(engineStatus("RECOVERING")))
        assertEquals(ConnectionPhase.RETOMANDO, sup.state.phase)
        assertEquals(ConnectionAction.NONE, sup.observeEngineStatus(engineStatus("ONLINE")))
        assertEquals(ConnectionPhase.LENDO, sup.state.phase)
        assertEquals(ConnectionAction.NONE, sup.observeValidFrame())
        assertEquals(ConnectionPhase.PRONTO, sup.state.phase)
    }
}
