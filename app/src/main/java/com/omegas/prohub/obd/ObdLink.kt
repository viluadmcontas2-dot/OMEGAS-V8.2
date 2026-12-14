package com.omegas.prohub.obd

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.UUID

/**
 * Leitor OBD (ELM327 por Bluetooth clássico SPP) estritamente SOMENTE LEITURA:
 * - AT de inicialização: ATZ, ATE0, ATL0, ATS0, ATH0, ATSP6/ATSP0, ATDPN
 * - Modo 01: um PID por pedido (descoberta via 0100/0120/0140/0160, fila rápida e fila lenta 1 a cada ~8 rápidos)
 * - Modo 03: leitura de códigos de falha (1 vez por conexão)
 *
 * Usa o MESMO relógio do MP48 (`System.currentTimeMillis()` + `SystemClock.elapsedRealtime()` / `elapsedRealtimeNanos()`).
 * Reconexão persistente silenciosa com backoff (1, 2, 4, 8, 16, máx 30 s) enquanto o serviço roda.
 */
@SuppressLint("MissingPermission")
class ObdLink(
    private val context: Context,
    private val deviceNameProvider: () -> String = { DEFAULT_DEVICE_NAME },
    private val deviceAddressProvider: () -> String = { DEFAULT_DEVICE_ADDRESS },
    private val sink: (String, JSONObject) -> Unit,
) {
    @Volatile private var stop = false
    private var thread: Thread? = null
    @Volatile private var socket: BluetoothSocket? = null
    @Volatile private var busySince = 0L
    private val wakeLock = Object()

    @Synchronized
    fun start(@Suppress("UNUSED_PARAMETER") force: Boolean = false) {
        synchronized(GLOBAL_LOCK) {
            val prev = activeInstance
            if (prev != null && prev !== this) {
                prev.close()
            }
            activeInstance = this
        }
        if (thread?.isAlive == true) {
            wakeNow()
            return
        }
        stop = false
        thread = Thread({ loop() }, "omegas-obd").also {
            it.isDaemon = true
            it.start()
        }
    }

    fun wakeNow() {
        synchronized(wakeLock) { wakeLock.notifyAll() }
    }

    fun reconnectNow() {
        runCatching { socket?.close() }
        wakeNow()
    }

    @Synchronized
    fun close() {
        stop = true
        runCatching { socket?.close() }
        wakeNow()
        thread?.interrupt()
        thread = null
        synchronized(GLOBAL_LOCK) {
            if (activeInstance === this) activeInstance = null
        }
    }

    private fun hasBluetoothPermission(): Boolean =
        Build.VERSION.SDK_INT < 31 ||
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    private fun pickDevice(): BluetoothDevice? {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return null
        if (!adapter.isEnabled) return null
        val bonded = adapter.bondedDevices.orEmpty()
            .filter { it.type != BluetoothDevice.DEVICE_TYPE_LE }
        if (bonded.isEmpty()) return null

        val targetAddr = deviceAddressProvider().trim()
        if (targetAddr.isNotEmpty()) {
            bonded.firstOrNull { it.address.equals(targetAddr, ignoreCase = true) }?.let { return it }
        }
        val targetName = deviceNameProvider().trim()
        if (targetName.isNotEmpty()) {
            bonded.firstOrNull { it.name.orEmpty().trim().equals(targetName, ignoreCase = true) }?.let { return it }
        }
        return bonded.firstOrNull { it.name.orEmpty().contains("OBD", ignoreCase = true) }
            ?: bonded.firstOrNull { FALLBACK_NAME.containsMatchIn(it.name.orEmpty()) }
    }

    private fun loop() {
        var backoffIdx = 0
        while (!stop) {
            var err = ""
            var gotValidSample = false
            try {
                if (!hasBluetoothPermission()) {
                    sink(
                        "obd_state",
                        JSONObject()
                            .put("state", "sem_permissao")
                            .put("error", "Permissão Bluetooth (BLUETOOTH_CONNECT) pendente"),
                    )
                    sleepBackoff(BACKOFF_SECONDS[backoffIdx])
                    backoffIdx = (backoffIdx + 1).coerceAtMost(BACKOFF_SECONDS.lastIndex)
                    continue
                }
                val dev = pickDevice() ?: throw IOException("Adaptador OBD pareado não encontrado")
                sink(
                    "obd_state",
                    JSONObject()
                        .put("state", "conectando")
                        .put("device", dev.name.orEmpty())
                        .put("address", dev.address.orEmpty()),
                )
                synchronized(GLOBAL_SOCKET_LOCK) {
                    val s = dev.createRfcommSocketToServiceRecord(SPP)
                    socket = s
                    s.use { link ->
                        link.connect()
                        // Vigia silencioso: adaptador mudo por > 4 s com comando aberto fecha o socket e reconecta.
                        val dog = Thread({
                            try {
                                while (!stop && socket === link) {
                                    Thread.sleep(500)
                                    val b = busySince
                                    if (b != 0L && SystemClock.elapsedRealtime() - b > 4000) {
                                        runCatching { link.close() }
                                        break
                                    }
                                }
                            } catch (_: InterruptedException) {
                                /* encerramento da vigia */
                            }
                        }, "omegas-obd-dog").also { d -> d.isDaemon = true; d.start() }
                        try {
                            poll(link, dev) {
                                gotValidSample = true
                                backoffIdx = 0
                            }
                        } finally {
                            busySince = 0L
                            dog.interrupt()
                        }
                    }
                }
            } catch (e: Exception) {
                err = e.message ?: e.javaClass.simpleName
            } finally {
                socket = null
            }
            if (stop) return
            if (gotValidSample) backoffIdx = 0
            val busyByOther = isBusyOrExternalLockError(err)
            if (busyByOther && backoffIdx < BUSY_MIN_BACKOFF_IDX) {
                backoffIdx = BUSY_MIN_BACKOFF_IDX
            }
            val waitSeconds = BACKOFF_SECONDS[backoffIdx]
            backoffIdx = (backoffIdx + 1).coerceAtMost(BACKOFF_SECONDS.lastIndex)
            sink(
                "obd_state",
                JSONObject()
                    .put("state", if (busyByOther) "ocupado_backoff" else "offline")
                    .put("error", err)
                    .put("retrySeconds", waitSeconds),
            )
            sleepBackoff(waitSeconds)
        }
    }

    private fun sleepBackoff(seconds: Int) {
        val deadline = SystemClock.elapsedRealtime() + seconds * 1000L
        synchronized(wakeLock) {
            while (!stop) {
                val remaining = deadline - SystemClock.elapsedRealtime()
                if (remaining <= 0L) break
                try {
                    wakeLock.wait(remaining)
                } catch (_: InterruptedException) {
                    return
                }
            }
        }
    }

    private fun poll(link: BluetoothSocket, dev: BluetoothDevice, onValidRead: () -> Unit) {
        val inp = link.inputStream
        val out = link.outputStream

        fun ex0(cmd: String): String {
            out.write((cmd + "\r").toByteArray(Charsets.US_ASCII))
            out.flush()
            val sb = StringBuilder()
            while (sb.length < 4096) {
                val b = inp.read()
                if (b < 0) throw IOException("Adaptador OBD desconectado")
                if (b == '>'.code) break
                sb.append(b.toChar())
            }
            return sb.toString()
        }

        fun ex(rawCmd: String): String {
            val cmd = ObdCommandGuard.requireAllowed(rawCmd)
            busySince = SystemClock.elapsedRealtime()
            return try {
                ex0(cmd)
            } finally {
                busySince = 0L
            }
        }

        // Inicialização fixa CAN 11-bit 500k (comandos permitidos pelo ObdCommandGuard)
        for (c in listOf("ATZ", "ATE0", "ATL0", "ATS0", "ATH0", "ATSP6")) {
            ex(c)
        }
        var protoRaw = ex("ATDPN").trim().replace(Regex("\\s+"), " ")

        // Auto-descoberta de PIDs suportados via 0100 -> 0120 -> 0140 -> 0160
        var bitmaps = discoverBitmaps(::ex)
        if (bitmaps.isEmpty()) {
            // Fallback para auto-detecção de protocolo caso ATSP6 não responda em algum veículo
            ex("ATSP0")
            protoRaw = ex("ATDPN").trim().replace(Regex("\\s+"), " ")
            bitmaps = discoverBitmaps(::ex)
        }

        val supported = LinkedHashSet<Int>()
        for ((base, bitmap) in bitmaps) {
            for (offset in 1..32) {
                if (ObdCommandGuard.supportsPid(bitmap, offset)) {
                    supported += (base + offset)
                }
            }
        }
        if (supported.isEmpty()) {
            // Se alguma ECU não responder ao 0100, tenta ao menos RPM e MAP antes de falhar
            supported += listOf(0x0C, 0x0B)
        }

        sink(
            "obd_state",
            JSONObject()
                .put("state", "online")
                .put("device", dev.name.orEmpty())
                .put("address", dev.address.orEmpty())
                .put("protocol", protoRaw)
                .put("pids", JSONArray(supported.map { "01%02X".format(it) })),
        )

        // Modo 03: leitura de falhas 1 vez por conexão
        runCatching {
            val raw03 = ex("03")
            val dtcs = ObdCommandGuard.decodeDtcMode03(raw03)
            sink(
                "obd_dtc",
                JSONObject()
                    .put("wall", System.currentTimeMillis())
                    .put("elapsedMs", SystemClock.elapsedRealtime())
                    .put("codes", JSONArray(dtcs))
                    .put("raw", raw03.trim().replace(Regex("\\s+"), " ")),
            )
        }

        val fast = ObdPids.FAST_PIDS.filter { it in supported }.ifEmpty {
            supported.filter { ObdPids.table[it]?.fast == true }
        }
        val slow = ObdPids.SLOW_PIDS.filter { it in supported }

        var slowIdx = 0
        var fastCount = 0
        var misses = 0

        fun querySingle(pid: Int) {
            val cmd = "01" + "%02X".format(pid)
            val t0Ns = SystemClock.elapsedRealtimeNanos()
            val r = ex(cmd)
            val t1Ns = SystemClock.elapsedRealtimeNanos()
            val elapsedMs = SystemClock.elapsedRealtime()
            val wallMs = System.currentTimeMillis()
            val d = parseSinglePidData(r, pid)
            val j = JSONObject()
                .put("pid", cmd)
                .put("monoNs", t1Ns)
                .put("sendNs", t0Ns)
                .put("midNs", (t0Ns + t1Ns) / 2)
                .put("elapsedMs", elapsedMs)
                .put("wall", wallMs)
                .put("raw", r.trim().replace(Regex("\\s+"), " "))

            if (d != null) {
                misses = 0
                onValidRead()
                j.put("hex", d.joinToString("") { "%02X".format(it) })
                ObdPids.table[pid]?.let { def ->
                    if (d.size >= def.size) {
                        j.put("name", def.name).put("value", def.decode(d.toIntArray()))
                        if (pid == 0x14 || pid == 0x15) {
                            ObdPids.decodeO2Trim(d.toIntArray())?.let { trimPct ->
                                val trimName = if (pid == 0x14) "o2B1S1Trim" else "o2B1S2Trim"
                                j.put("trimName", trimName).put("trimValue", trimPct)
                            }
                        }
                    }
                }
            } else if (++misses > 60) {
                throw IOException("OBD sem respostas válidas")
            }
            sink("obd", j)
        }

        while (!stop) {
            if (fast.isEmpty() && slow.isEmpty()) {
                throw IOException("Nenhum PID suportado para leitura")
            }
            val fastLoop = if (fast.isNotEmpty()) fast else slow
            for (pid in fastLoop) {
                if (stop) return
                querySingle(pid)
                fastCount++
                if (slow.isNotEmpty() && fastCount % SLOW_EVERY_FAST == 0) {
                    if (stop) return
                    querySingle(slow[slowIdx++ % slow.size])
                }
            }
        }
    }

    private fun discoverBitmaps(ex: (String) -> String): Map<Int, Long> {
        val out = LinkedHashMap<Int, Long>()
        val pages = listOf(0x00, 0x20, 0x40, 0x60)
        for (base in pages) {
            if (base != 0x00) {
                val prev = out[base - 0x20] ?: break
                if (!ObdCommandGuard.supportsPid(prev, 32)) break
            }
            val cmd = "01" + "%02X".format(base)
            val resp = runCatching { ex(cmd) }.getOrNull() ?: break
            val bitmap = ObdCommandGuard.parseSupportBitmap(base, resp) ?: break
            out[base] = bitmap
        }
        return out
    }

    private fun parseSinglePidData(resp: String, pid: Int): List<Int>? {
        val tag = "41" + "%02X".format(pid)
        for (line in resp.substringBefore('>').uppercase().lineSequence()) {
            val h = line.substringAfter("SEARCHING...").replace(" ", "").trim()
            if (h.isEmpty() || !h.all { it in '0'..'9' || it in 'A'..'F' }) continue
            val i = h.indexOf(tag)
            if (i < 0) continue
            val body = h.substring(i + 4)
            if (body.length < 2) continue
            return body.chunked(2).filter { it.length == 2 }.map { it.toInt(16) }
        }
        return null
    }

    companion object {
        const val DEFAULT_DEVICE_NAME = "OBDII"
        const val DEFAULT_DEVICE_ADDRESS = "01:23:45:67:89:BA"
        private const val SLOW_EVERY_FAST = 8
        private const val BUSY_MIN_BACKOFF_IDX = 2 // 4 s mínimo quando adaptador está ocupado (ex.: Termux)
        private val BACKOFF_SECONDS = intArrayOf(1, 2, 4, 8, 16, 30)
        private val SPP = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        private val FALLBACK_NAME = Regex("obd|elm|vlink|v-link|vgate|veepeak|konnwei", RegexOption.IGNORE_CASE)
        private val GLOBAL_LOCK = Any()
        private val GLOBAL_SOCKET_LOCK = Any()
        @Volatile private var activeInstance: ObdLink? = null

        fun isBusyOrExternalLockError(message: String?): Boolean {
            if (message.isNullOrBlank()) return false
            val low = message.lowercase()
            return low.contains("busy") ||
                low.contains("in use") ||
                low.contains("ocupado") ||
                low.contains("read failed") ||
                low.contains("refused") ||
                low.contains("socket might closed") ||
                low.contains("timeout") ||
                low.contains("bt socket")
        }
    }
}

/** Arquivo ao vivo (uma linha JSON por evento) legível pelo shell: Android/data/<pacote>/files/lab/live.ndjson. */
class LiveFile(context: Context) {
    private val f = FileHelper.create(context)
    private val w = f.bufferedWriter()
    @Synchronized fun put(kind: String, j: JSONObject) {
        runCatching { w.write(JSONObject().put("k", kind).put("d", j).toString()); w.newLine(); w.flush() }
    }
    @Synchronized fun close() { runCatching { w.close() } }

    private object FileHelper {
        fun create(context: Context): java.io.File {
            val dir = java.io.File(context.getExternalFilesDir(null) ?: context.filesDir, "lab").apply { mkdirs() }
            return java.io.File(dir, "live-" + System.currentTimeMillis() + ".ndjson")
        }
    }
}
