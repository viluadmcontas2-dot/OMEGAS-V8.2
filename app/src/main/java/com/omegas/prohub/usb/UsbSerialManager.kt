package com.omegas.prohub.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import com.hoho.android.usbserial.util.SerialInputOutputManager
import com.omegas.prohub.settings.AppSettings
import com.omegas.prohub.util.RingLog
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

class UsbSerialManager(
    private val context: Context,
    private val settings: AppSettings,
    private val log: RingLog,
    private val onStateChanged: () -> Unit,
    private val onRawIo: (String, ByteArray) -> Unit = { _, _ -> },
) {

    private val actionUsbPermission = "${context.packageName}.USB_PERMISSION"
    private val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
    private val rxQueue = ArrayDeque<Byte>()
    private val sessionCounter = AtomicLong(0L)
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val reconnectExecutor = Executors.newSingleThreadScheduledExecutor()
    private var reconnectTask: ScheduledFuture<*>? = null
    private var recoveryTask: ScheduledFuture<*>? = null
    private var attachWatchTask: ScheduledFuture<*>? = null
    private var port: UsbSerialPort? = null
    private var ioManager: SerialInputOutputManager? = null
    private var reader: UsbReaderListener? = null
    private val logOnce = UsbLogOnce()
    private val permissionRequest = UsbPermissionRequest()
    private var manualDisconnect = false
    private val transactionLock = ReentrantLock(true)
    private val rxLock = ReentrantLock()
    private val rxCondition = rxLock.newCondition()
    @Volatile var transactionActive = false
        private set

    @Volatile var connected = false
        private set
    @Volatile var recovering = false
        private set
    @Volatile var recoveryAttempts = 0
        private set
    @Volatile var lastRecoveryReason = ""
        private set
    @Volatile var permissionPending = false
        private set
    @Volatile var permissionDeniedDeviceName = ""
        private set
    @Volatile var deviceLabel = "Nenhum"
        private set
    @Volatile var activeDeviceName = ""
        private set
    @Volatile var connectionSessionId = 0L
        private set

    private val permissionIntent = PendingIntent.getBroadcast(
        context,
        4301,
        Intent(actionUsbPermission).setPackage(context.packageName),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
    )

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                actionUsbPermission -> {
                    val device = intent.usbDevice()
                    // Resposta atrasada de um cabo anterior não solta o pedido do cabo atual.
                    if (device == null || device.deviceName == activeDeviceName) permissionPending = false
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    if (granted && device != null && isOmegasDevice(device)) {
                        permissionDeniedDeviceName = ""
                        open(device)
                    } else if (device != null && !isOmegasDevice(device)) {
                        log.add("INFO", "USB", "Permissão ignorada para USB fora da identidade OMEGAS")
                    } else {
                        val deniedDeviceName = device?.deviceName?.takeIf { it.isNotBlank() } ?: activeDeviceName
                        val present = usbManager.deviceList.containsKey(deniedDeviceName)
                        if (permissionRequest.denialIsFromPerson(deniedDeviceName, present)) {
                            if (deniedDeviceName.isNotBlank()) permissionDeniedDeviceName = deniedDeviceName
                            log.add("WARN", "USB", "Permissão USB negada; retry automático suspenso até reconexão física ou nova tentativa manual")
                        } else {
                            log.add("INFO", "USB", "Janela de permissão fechada porque o cabo saiu; peço de novo quando ele voltar")
                        }
                    }
                    onStateChanged()
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    val detached = intent.usbDevice()
                    if (detached != null && OmegasUsbIdentity.matches(detached.vendorId, detached.productId)) permissionRequest.cableLeft()
                    if (detached != null && detached.deviceName == permissionDeniedDeviceName) permissionDeniedDeviceName = ""
                    val detachedIsActive = detached != null && (
                        detached.deviceName == activeDeviceName ||
                            (connected && OmegasUsbIdentity.matches(detached.vendorId, detached.productId) && activeOmegasDevice() == null)
                        )
                    if (detachedIsActive) {
                        log.add("WARN", "USB", "Interface OMEGAS removida: ${detached?.deviceName}")
                        hardDisconnect(scheduleReconnect = false, reason = "USB_DEVICE_DETACHED")
                    }
                    ensureAttachWatch()
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    val attached = intent.usbDevice()
                    if (attached != null && isOmegasDevice(attached)) {
                        if (permissionDeniedDeviceName == attached.deviceName) permissionDeniedDeviceName = ""
                        log.add("INFO", "USB", "Interface OMEGAS detectada: ${attached.deviceName}")
                        if (settings.autoConnectUsb && !connected) connect(attached.deviceName)
                        ensureAttachWatch()
                    }
                }
            }
        }
    }

    init {
        val filter = IntentFilter().apply {
            addAction(actionUsbPermission)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        ensureAttachWatch()
    }

    /**
     * Vigilância de reaparecimento (ColorOS/Oppo): depois de trocar o modo USB padrão o
     * sistema pode enumerar o CP2102 sem entregar ACTION_USB_DEVICE_ATTACHED ao app.
     * A cada 2 s, se a porta está fechada e não houve desconexão manual, procura a
     * interface 10C4:EA60 em deviceList e abre (ou pede permissão uma vez).
     */
    private fun ensureAttachWatch() {
        if (reconnectExecutor.isShutdown) return
        val current = attachWatchTask
        if (current != null && !current.isCancelled && !current.isDone) return
        attachWatchTask = reconnectExecutor.scheduleWithFixedDelay({
            try { attachWatchTick() } catch (e: Exception) { log.add("WARN", "USB", "Vigilância USB falhou: ${e.message}") }
        }, 2, 2, TimeUnit.SECONDS)
    }

    @Synchronized
    private fun attachWatchTick() {
        if (manualDisconnect || !settings.autoReconnectUsb || recovering) return
        if (connected) {
            if (activeDeviceName.isNotBlank() && activeOmegasDevice() == null) {
                log.add("WARN", "USB", "Interface OMEGAS sumiu sem aviso de remoção; liberando porta e aguardando retorno")
                hardDisconnect(scheduleReconnect = false, reason = "USB_SUMIU_NA_VIGILANCIA")
            }
            return
        }
        val device = usbManager.deviceList.values.filter(::isOmegasDevice).minByOrNull { it.deviceId }
        val action = UsbAttachWatchPolicy.decide(
            manualDisconnect = manualDisconnect,
            presentDeviceName = device?.deviceName,
            hasPermission = device != null && usbManager.hasPermission(device),
            pendingDeviceName = activeDeviceName.takeIf { permissionPending },
            deniedDeviceName = permissionDeniedDeviceName,
        )
        if (action == UsbWatchAction.FORGET) {
            logOnce.reset()
            permissionRequest.cableLeft()
        }
        if (action == UsbWatchAction.FORGET && (permissionPending || permissionDeniedDeviceName.isNotBlank())) {
            permissionPending = false
            permissionDeniedDeviceName = ""
            onStateChanged()
        }
        if (action != UsbWatchAction.CONNECT || device == null) return
        note("INFO", "Vigilância USB: interface OMEGAS ${device.deviceName} presente com porta fechada; reconectando")
        connect(device.deviceName)
    }

    fun hasCompatibleDevice(): Boolean = usbManager.deviceList.values.any(::isOmegasDevice)

    private fun isOmegasDevice(device: UsbDevice): Boolean =
        OmegasUsbIdentity.matches(device.vendorId, device.productId) &&
            UsbSerialProber.getDefaultProber().probeDevice(device) != null

    private fun activeOmegasDevice(): UsbDevice? = usbManager.deviceList.values.firstOrNull {
        it.deviceName == activeDeviceName && isOmegasDevice(it)
    }

    fun devicesJson(): String {
        val arr = JSONArray()
        usbManager.deviceList.values.sortedBy { it.deviceId }.forEach { device ->
            val omegas = isOmegasDevice(device)
            val driver = if (omegas) UsbSerialProber.getDefaultProber().probeDevice(device) else null
            arr.put(
                JSONObject()
                    .put("deviceName", device.deviceName)
                    .put("vendorId", device.vendorId)
                    .put("productId", device.productId)
                    .put("permission", if (omegas) usbManager.hasPermission(device) else false)
                    .put("omegasInterface", omegas)
                    .put("compatible", omegas && driver != null)
                    .put("ports", driver?.ports?.size ?: 0)
                    .put("driver", driver?.javaClass?.simpleName ?: "Ignorado")
                    .put("selected", omegas && device.deviceName == activeDeviceName),
            )
        }
        return arr.toString()
    }

    @Synchronized
    fun connect(requestedDeviceName: String? = null, allowPermissionRetry: Boolean = false): Boolean {
        manualDisconnect = false
        ensureAttachWatch()
        recoveryTask?.cancel(false)
        recoveryTask = null
        recovering = false
        recoveryAttempts = 0
        reconnectTask?.cancel(false)
        if (connected && (requestedDeviceName.isNullOrBlank() || requestedDeviceName == activeDeviceName)) return true
        val candidates = usbManager.deviceList.values.filter(::isOmegasDevice).sortedBy { it.deviceId }
        val preferred = requestedDeviceName?.takeIf { it.isNotBlank() }
            ?: settings.preferredDeviceName.takeIf { it.isNotBlank() }
        val device = candidates.firstOrNull { it.deviceName == preferred }
            ?: candidates.firstOrNull()
            ?: run {
                note("INFO", "Aguardando interface OMEGAS 10C4:EA60")
                onStateChanged()
                return false
            }
        settings.preferredDeviceName = device.deviceName
        if (!usbManager.hasPermission(device)) {
            if (permissionPending && activeDeviceName == device.deviceName) {
                note("INFO", "Permissão OMEGAS já solicitada; aguardando resposta Android para ${device.deviceName}")
                return false
            }
            if (permissionDeniedDeviceName == device.deviceName && !allowPermissionRetry) {
                note("INFO", "Permissão OMEGAS negada anteriormente; retry automático suspenso para ${device.deviceName}")
                return false
            }
            if (permissionDeniedDeviceName == device.deviceName && allowPermissionRetry) {
                permissionDeniedDeviceName = ""
            }
            permissionPending = true
            activeDeviceName = device.deviceName
            permissionRequest.requested(device.deviceName)
            usbManager.requestPermission(device, permissionIntent)
            log.add("INFO", "USB", "Solicitando permissão somente para interface OMEGAS ${device.deviceName}")
            onStateChanged()
            return false
        }
        return open(device)
    }

    @Synchronized
    private fun open(device: UsbDevice): Boolean {
        if (!isOmegasDevice(device)) {
            log.add("WARN", "USB", "Dispositivo ignorado: identidade diferente de OMEGAS 10C4:EA60")
            return false
        }
        val wasConnected = connected
        disconnectInternal(scheduleReconnect = false, notify = false)
        val driver = UsbSerialProber.getDefaultProber().probeDevice(device)
            ?: return openFailed(wasConnected, "Driver serial OMEGAS não localizado")
        val connection = usbManager.openDevice(device)
            ?: return openFailed(wasConnected, "Falha ao abrir interface OMEGAS")
        return try {
            val selected = driver.ports.firstOrNull() ?: error("Driver sem porta serial")
            configurePort(selected, connection)
            port = selected
            purge("nova conexão USB OMEGAS", selected)
            clearReceiveBuffer()
            ioManager = SerialInputOutputManager(selected, newReader()).also { ioExecutor.submit(it) }
            logOnce.reset()
            activeDeviceName = device.deviceName
            deviceLabel = "${device.vendorId}:${device.productId} • ${driver.javaClass.simpleName}"
            connected = true
            recovering = false
            recoveryAttempts = 0
            lastRecoveryReason = ""
            connectionSessionId = sessionCounter.incrementAndGet()
            permissionPending = false
            permissionDeniedDeviceName = ""
            log.add(
                "INFO",
                "USB",
                "Conectado ${settings.baudRate} ${settings.dataBits}${settings.parity.firstOrNull() ?: 'N'}${settings.stopBits}: $deviceLabel",
            )
            onStateChanged()
            true
        } catch (e: Exception) {
            try { connection.close() } catch (_: Exception) {}
            openFailed(wasConnected, "Falha ao configurar porta OMEGAS: ${e.message}")
        }
    }

    /** Sem reagendar aqui: a vigilância tenta de novo. Só avisa o serviço se havia conexão a perder. */
    private fun openFailed(wasConnected: Boolean, message: String): Boolean {
        note("ERROR", message)
        disconnectInternal(scheduleReconnect = false, notify = wasConnected)
        return false
    }

    private fun note(level: String, message: String) {
        if (logOnce.fresh(message)) log.add(level, "USB", message)
    }

    private fun newReader() = UsbReaderListener(this, ::onNewData, ::onRunError).also { reader = it }

    private fun configurePort(selected: UsbSerialPort, connection: android.hardware.usb.UsbDeviceConnection) {
        selected.open(connection)
        selected.setParameters(
            settings.baudRate,
            settings.dataBits,
            if (settings.stopBits == 2) UsbSerialPort.STOPBITS_2 else UsbSerialPort.STOPBITS_1,
            parityConstant(settings.parity),
        )
        try { selected.dtr = settings.dtr } catch (_: Exception) {}
        try { selected.rts = settings.rts } catch (_: Exception) {}
    }

    @Synchronized
    fun disconnect() {
        manualDisconnect = true
        attachWatchTask?.cancel(false)
        attachWatchTask = null
        reconnectTask?.cancel(false)
        recoveryTask?.cancel(false)
        hardDisconnect(scheduleReconnect = false, reason = "MANUAL")
        log.add("INFO", "USB", "Desconexão manual")
    }

    @Synchronized
    fun reconfigure(): Boolean {
        val selected = activeDeviceName.takeIf { it.isNotBlank() }
        disconnectInternal(scheduleReconnect = false)
        return connect(selected)
    }

    @Synchronized
    private fun hardDisconnect(scheduleReconnect: Boolean, reason: String) {
        recoveryTask?.cancel(false)
        recoveryTask = null
        recovering = false
        recoveryAttempts = 0
        lastRecoveryReason = reason
        disconnectInternal(scheduleReconnect = scheduleReconnect)
    }

    @Synchronized
    private fun disconnectInternal(scheduleReconnect: Boolean, notify: Boolean = true) {
        closePortOnly()
        connected = false
        recovering = false
        permissionPending = false
        deviceLabel = "Nenhum"
        clearReceiveBuffer()
        if (notify) onStateChanged()
        if (scheduleReconnect) scheduleReconnect()
    }

    private fun closePortOnly() {
        reader?.retire()
        reader = null
        try { ioManager?.stop() } catch (_: Exception) {}
        ioManager = null
        try { port?.close() } catch (_: Exception) {}
        port = null
        clearReceiveBuffer()
    }

    @Synchronized
    fun purge(reason: String = "sincronização serial"): Boolean = purge(reason, port)

    private fun purge(reason: String, target: UsbSerialPort?): Boolean {
        clearReceiveBuffer()
        if (target == null) return false
        return try {
            target.purgeHwBuffers(true, true)
            clearReceiveBuffer()
            log.add("INFO", "USB", "Purge RX/TX concluído • $reason")
            true
        } catch (e: Exception) {
            clearReceiveBuffer()
            log.add("WARN", "USB", "Purge de software aplicado; driver sem purge físico: ${e.message}")
            false
        }
    }

    @Synchronized
    fun send(data: ByteArray) {
        if (recovering) return
        val current = port ?: return
        try {
            current.write(data, 1200)
            onRawIo("TX", data.copyOf())
        } catch (e: IOException) {
            log.add("ERROR", "USB", "Falha TX: ${e.message}")
            beginTransientRecovery("TX: ${e.message ?: "IOException"}")
        }
    }

    fun receive(maxBytes: Int = 8192): ByteArray = rxLock.withLock {
        ByteArray(rxQueue.size.coerceAtMost(maxBytes).coerceAtLeast(0)) { rxQueue.removeFirst() }
    }

    /** Executa uma transação exclusiva com eco, frame 53/LEN/PAYLOAD/CK e checksum. */
    fun protocolTransaction(
        request: ByteArray,
        reason: String,
        timeoutMs: Int = 1800,
        purgeBefore: Boolean = true,
        expectedSessionId: Long = 0L,
    ): UsbProtocolReply = transactionLock.withLock {
        val started = android.os.SystemClock.elapsedRealtime()
        if (recovering) {
            return@withLock UsbProtocolReply(false, error = "USB em recuperação transitória", request = request)
        }
        if (expectedSessionId > 0L && connectionSessionId != expectedSessionId) {
            return@withLock UsbProtocolReply(
                false,
                error = "Sessão USB mudou antes de $reason",
                request = request,
            )
        }
        val current = port
            ?: return@withLock UsbProtocolReply(false, error = "USB desconectado", request = request)
        if (!connected) return@withLock UsbProtocolReply(false, error = "USB desconectado", request = request)
        transactionActive = true
        try {
            if (purgeBefore) purge("$reason • pré-transação")
            current.write(request, timeoutMs)
            onRawIo("TX", request.copyOf())
            val echo = readExact(request.size, minOf(timeoutMs, 900))
            if (!echo.contentEquals(request)) {
                return@withLock UsbProtocolReply(false, request = request, echo = echo, error = "Eco divergente ou incompleto", elapsedMs = android.os.SystemClock.elapsedRealtime() - started)
            }
            val statusBytes = readExact(1, timeoutMs)
            if (statusBytes.size != 1) return@withLock UsbProtocolReply(false, request = request, echo = echo, error = "Timeout aguardando status", elapsedMs = android.os.SystemClock.elapsedRealtime() - started)
            val status = statusBytes[0].toInt() and 0xFF
            val lenBytes = readExact(1, timeoutMs)
            if (lenBytes.size != 1) return@withLock UsbProtocolReply(false, status = status, request = request, echo = echo, rawResponse = statusBytes, error = "Resposta sem campo de tamanho", elapsedMs = android.os.SystemClock.elapsedRealtime() - started)
            val length = usbResponsePayloadLength(status, lenBytes[0].toInt() and 0xFF)
            if (length > 192) return@withLock UsbProtocolReply(false, status = status, request = request, echo = echo, rawResponse = statusBytes + lenBytes, error = "Tamanho de resposta inválido: $length", elapsedMs = android.os.SystemClock.elapsedRealtime() - started)
            val tail = readExact(length + 1, timeoutMs)
            val raw = statusBytes + lenBytes + tail
            if (tail.size != length + 1) return@withLock UsbProtocolReply(false, status = status, request = request, echo = echo, rawResponse = raw, error = "Resposta incompleta: ${tail.size}/${length + 1} bytes", elapsedMs = android.os.SystemClock.elapsedRealtime() - started)
            val expected = raw.dropLast(1).sumOf { it.toInt() and 0xFF } and 0xFF
            val received = raw.last().toInt() and 0xFF
            if (expected != received) return@withLock UsbProtocolReply(false, status = status, request = request, echo = echo, rawResponse = raw, error = "Checksum RX inválido: esperado %02X, recebido %02X".format(expected, received), elapsedMs = android.os.SystemClock.elapsedRealtime() - started)
            val payload = if (length == 0) byteArrayOf() else tail.copyOfRange(0, length)
            if (expectedSessionId > 0L && (!connected || connectionSessionId != expectedSessionId)) {
                UsbProtocolReply(
                    false,
                    status,
                    payload,
                    request,
                    echo,
                    raw,
                    "Sessão USB mudou durante $reason",
                    android.os.SystemClock.elapsedRealtime() - started,
                )
            } else {
                UsbProtocolReply(status == 0x53, status, payload, request, echo, raw, if (status == 0x53) "" else "ECU retornou status 0x%02X".format(status), elapsedMs = android.os.SystemClock.elapsedRealtime() - started)
            }
        } catch (e: Exception) {
            log.add("ERROR", "USB", "Transação serial falhou ($reason): ${e.message}")
            UsbProtocolReply(false, request = request, error = e.message ?: "Falha serial", elapsedMs = android.os.SystemClock.elapsedRealtime() - started)
        } finally {
            transactionActive = false
        }
    }

    private fun readExact(count: Int, timeoutMs: Int): ByteArray {
        if (count <= 0) return byteArrayOf()
        val deadline = android.os.SystemClock.elapsedRealtime() + timeoutMs
        val out = java.io.ByteArrayOutputStream(count)
        while (out.size() < count) {
            val remaining = deadline - android.os.SystemClock.elapsedRealtime()
            if (remaining <= 0) break
            val chunk = receive(count - out.size())
            if (chunk.isNotEmpty()) {
                out.write(chunk)
            } else {
                rxLock.withLock {
                    rxCondition.await(remaining.coerceAtMost(5L), TimeUnit.MILLISECONDS)
                }
            }
        }
        return out.toByteArray()
    }

    private fun onNewData(data: ByteArray) {
        onRawIo("RX", data.copyOf())
        rxLock.withLock {
            data.forEach { byte ->
                if (rxQueue.size == 131_072) rxQueue.removeFirst()
                rxQueue.addLast(byte)
            }
            rxCondition.signalAll()
        }
    }

    private fun onRunError(e: Exception) {
        log.add("ERROR", "USB", "Thread serial interrompida: ${e.message}")
        beginTransientRecovery("IO: ${e.message ?: e.javaClass.simpleName}")
    }

    @Synchronized
    private fun beginTransientRecovery(reason: String) {
        if (recovering || manualDisconnect) return
        val devicePresent = activeOmegasDevice() != null
        val decision = UsbRecoveryPolicy.decide(
            devicePresent = devicePresent,
            autoReconnect = settings.autoReconnectUsb,
            manualDisconnect = manualDisconnect,
            attempt = 0,
        )
        if (decision.action == UsbRecoveryAction.HARD_DISCONNECT) {
            hardDisconnect(scheduleReconnect = devicePresent && settings.autoReconnectUsb, reason = reason)
            return
        }
        recovering = true
        recoveryAttempts = 0
        lastRecoveryReason = reason
        closePortOnly()
        log.add("WARN", "USB", "Falha transitória; preservando sessão lógica e tentando recuperar em ${decision.delayMs} ms • $reason")
        onStateChanged()
        scheduleRecoveryAttempt(decision.delayMs)
    }

    private fun scheduleRecoveryAttempt(delayMs: Long) {
        recoveryTask?.cancel(false)
        recoveryTask = reconnectExecutor.schedule({ performRecoveryAttempt() }, delayMs, TimeUnit.MILLISECONDS)
    }

    @Synchronized
    private fun performRecoveryAttempt() {
        if (!recovering || manualDisconnect) return
        val device = activeOmegasDevice()
        if (device == null) {
            hardDisconnect(scheduleReconnect = false, reason = "OMEGAS_REMOVIDO_DURANTE_RECUPERACAO")
            return
        }
        if (openRecoveredPort(device)) {
            recovering = false
            recoveryAttempts = 0
            val reason = lastRecoveryReason
            lastRecoveryReason = ""
            log.add("INFO", "USB", "Porta OMEGAS recuperada sem derrubar sessão lógica • $reason")
            onStateChanged()
            return
        }
        recoveryAttempts += 1
        val next = UsbRecoveryPolicy.decide(
            devicePresent = activeOmegasDevice() != null,
            autoReconnect = settings.autoReconnectUsb,
            manualDisconnect = manualDisconnect,
            attempt = recoveryAttempts,
        )
        if (next.action == UsbRecoveryAction.RETRY_TRANSPORT) {
            log.add("WARN", "USB", "Recuperação OMEGAS tentativa ${recoveryAttempts + 1}; novo retry em ${next.delayMs} ms")
            scheduleRecoveryAttempt(next.delayMs)
        } else {
            hardDisconnect(scheduleReconnect = settings.autoReconnectUsb && hasCompatibleDevice(), reason = "RECOVERY_EXHAUSTED")
        }
    }

    @Synchronized
    private fun openRecoveredPort(device: UsbDevice): Boolean {
        if (!isOmegasDevice(device) || !usbManager.hasPermission(device)) return false
        val driver = UsbSerialProber.getDefaultProber().probeDevice(device) ?: return false
        val connection = usbManager.openDevice(device) ?: return false
        return try {
            val selected = driver.ports.firstOrNull() ?: error("Driver sem porta serial")
            configurePort(selected, connection)
            port = selected
            purge("recuperação transitória OMEGAS", selected)
            clearReceiveBuffer()
            ioManager = SerialInputOutputManager(selected, newReader()).also { ioExecutor.submit(it) }
            deviceLabel = "${device.vendorId}:${device.productId} • ${driver.javaClass.simpleName}"
            permissionPending = false
            true
        } catch (e: Exception) {
            try { connection.close() } catch (_: Exception) {}
            closePortOnly()
            log.add("WARN", "USB", "Tentativa de recuperar porta OMEGAS falhou: ${e.message}")
            false
        }
    }

    fun close() {
        manualDisconnect = true
        recoveryTask?.cancel(true)
        reconnectTask?.cancel(true)
        attachWatchTask?.cancel(true)
        disconnectInternal(scheduleReconnect = false)
        try { context.unregisterReceiver(receiver) } catch (_: Exception) {}
        ioExecutor.shutdownNow()
        reconnectExecutor.shutdownNow()
    }

    private fun scheduleReconnect() {
        if (manualDisconnect || !settings.autoReconnectUsb || reconnectExecutor.isShutdown || !hasCompatibleDevice()) return
        reconnectTask?.cancel(false)
        reconnectTask = reconnectExecutor.schedule({
            try { connect() } catch (e: Exception) { log.add("WARN", "USB", "Reconexão falhou: ${e.message}") }
        }, 3, TimeUnit.SECONDS)
    }

    private fun clearReceiveBuffer() = rxLock.withLock {
        rxQueue.clear()
    }

    private fun parityConstant(value: String): Int = when (value.uppercase()) {
        "ODD" -> UsbSerialPort.PARITY_ODD
        "EVEN" -> UsbSerialPort.PARITY_EVEN
        "MARK" -> UsbSerialPort.PARITY_MARK
        "SPACE" -> UsbSerialPort.PARITY_SPACE
        else -> UsbSerialPort.PARITY_NONE
    }

    @Suppress("DEPRECATION")
    private fun Intent.usbDevice(): UsbDevice? = if (Build.VERSION.SDK_INT >= 33) {
        getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
    } else {
        getParcelableExtra(UsbManager.EXTRA_DEVICE)
    }
}
