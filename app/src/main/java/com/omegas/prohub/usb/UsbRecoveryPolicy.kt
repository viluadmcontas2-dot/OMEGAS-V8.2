package com.omegas.prohub.usb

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
        // Cabo fora: o pedido, a negação e o "desconectar" do botão morreram com ele, mesmo que o DETACHED não tenha chegado.
        presentDeviceName == null -> UsbWatchAction.FORGET
        manualDisconnect -> UsbWatchAction.WAIT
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
    fun cableLeft(deviceName: String?) {
        if (deviceName == null || deviceName == name) left = true
    }

    @Synchronized
    fun denialIsFromPerson(deviceName: String, devicePresent: Boolean): Boolean =
        devicePresent && !(left && deviceName == name)
}
