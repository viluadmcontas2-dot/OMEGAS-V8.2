package com.omegas.prohub.usb

enum class UsbRecoveryAction {
    RETRY_TRANSPORT,
    HARD_DISCONNECT,
}

data class UsbRecoveryDecision(
    val action: UsbRecoveryAction,
    val delayMs: Long,
)

/**
 * Política fail-closed para falhas do transporte USB.
 *
 * Uma reabertura física da porta não pode preservar a geração lógica anterior:
 * qualquer porta reaberta precisa passar novamente por `open()`, que atribui um
 * novo `connectionSessionId`. Isso permite ao serviço invalidar Store, runtime,
 * writers, AutoCal, buffers e telemetria antes de aceitar dados da nova geração.
 *
 * Por isso, falha de transporte não usa `openRecoveredPort()` como continuação
 * da mesma sessão. O caminho seguro é desconectar e deixar o auto-reconnect abrir
 * uma geração nova. `RETRY_TRANSPORT` permanece no enum apenas por compatibilidade
 * binária durante a reconstrução, mas esta política não o emite.
 */
object UsbRecoveryPolicy {
    fun decide(
        devicePresent: Boolean,
        autoReconnect: Boolean,
        manualDisconnect: Boolean,
        attempt: Int,
    ): UsbRecoveryDecision {
        @Suppress("UNUSED_VARIABLE")
        val context = Triple(devicePresent, autoReconnect, manualDisconnect)
        @Suppress("UNUSED_VARIABLE")
        val ignoredAttempt = attempt
        return UsbRecoveryDecision(UsbRecoveryAction.HARD_DISCONNECT, 0L)
    }
}

enum class UsbWatchAction { WAIT, FORGET, CONNECT }

/** Decisão da vigilância de reaparecimento (porta fechada). Nomes /dev/bus/usb são reaproveitados após o replug. */
object UsbAttachWatchPolicy {
    fun decide(
        manualDisconnect: Boolean,
        presentDeviceName: String?,
        hasPermission: Boolean,
        pendingDeviceName: String?,
        deniedDeviceName: String,
    ): UsbWatchAction = when {
        manualDisconnect -> UsbWatchAction.WAIT
        // Cabo fora: o pedido e a negação morreram com ele, mesmo que o DETACHED não tenha chegado.
        presentDeviceName == null -> UsbWatchAction.FORGET
        hasPermission -> UsbWatchAction.CONNECT
        presentDeviceName == pendingDeviceName || presentDeviceName == deniedDeviceName -> UsbWatchAction.WAIT
        else -> UsbWatchAction.CONNECT
    }
}

/**
 * O Android fecha a janela de permissão quando o cabo sai e responde "negada". Só vale como decisão da pessoa se o
 * aparelho ainda está lá e o cabo não saiu desde o pedido.
 */
internal class UsbPermissionRequest {
    private var name = ""
    private var left = false

    @Synchronized
    fun requested(deviceName: String) {
        name = deviceName
        left = false
    }

    @Synchronized
    fun cableLeft() {
        left = true
    }

    @Synchronized
    fun denialIsFromPerson(deviceName: String, devicePresent: Boolean): Boolean =
        devicePresent && !(left && deviceName == name)
}
