package com.omegas.prohub.usb

import com.hoho.android.usbserial.util.SerialInputOutputManager

/**
 * Cada porta aberta tem o seu ouvinte. O leitor de uma porta já fechada ainda pode avisar erro (a biblioteca não espera a
 * thread sair): sem isto o aviso atrasado derrubava a porta nova.
 */
internal class UsbReaderListener(
    private val lock: Any,
    private val onData: (ByteArray) -> Unit,
    private val onError: (Exception) -> Unit,
) : SerialInputOutputManager.Listener {
    @Volatile private var retired = false

    fun retire() = synchronized(lock) { retired = true }

    override fun onNewData(data: ByteArray) {
        if (!retired) onData(data)
    }

    override fun onRunError(e: Exception) {
        synchronized(lock) { if (!retired) onError(e) }
    }
}

/** A vigilância tenta de novo a cada 2 s: cada linha sai uma vez até a situação mudar (porta aberta ou cabo fora). */
internal class UsbLogOnce {
    private val seen = mutableSetOf<String>()

    @Synchronized
    fun fresh(line: String): Boolean = seen.add(line)

    @Synchronized
    fun reset() = seen.clear()
}
