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
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * Leitor OBD (ELM327 por Bluetooth) só de LEITURA: Modo 01. Cada resposta vai crua + decodificada
 * para a sessão e para um arquivo ao vivo no MESMO relógio do MP48 (elapsedRealtimeNanos).
 * Dois ritmos: PIDs rápidos a cada volta, os demais um por volta.
 */
@SuppressLint("MissingPermission")
class ObdLink(private val context: Context, private val sink: (String, JSONObject) -> Unit) {
    @Volatile private var stop = false
    private var thread: Thread? = null
    @Volatile private var socket: BluetoothSocket? = null

    fun start() {
        if (thread != null) return
        stop = false
        thread = Thread({ loop() }, "omegas-obd").also { it.isDaemon = true; it.start() }
    }

    fun close() {
        stop = true
        runCatching { socket?.close() }
        thread?.interrupt()
        thread = null
    }

    private fun granted() = Build.VERSION.SDK_INT < 31 ||
        context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    private fun pick(): BluetoothDevice? = context.getSystemService(BluetoothManager::class.java)?.adapter
        ?.bondedDevices.orEmpty().firstOrNull {
            it.type != BluetoothDevice.DEVICE_TYPE_LE && NAME.containsMatchIn(it.name.orEmpty())
        }

    private fun loop() {
        while (!stop) {
            var err = ""
            try {
                if (!granted()) throw IOException("sem permissão Bluetooth")
                val dev = pick() ?: throw IOException("adaptador OBD pareado não encontrado")
                val s = dev.createRfcommSocketToServiceRecord(SPP)
                socket = s
                s.use { it.connect(); poll(it, dev) }
            } catch (e: Exception) { err = e.message ?: e.javaClass.simpleName }
            socket = null
            if (stop) return
            sink("obd_state", JSONObject().put("state", "offline").put("error", err))
            try { Thread.sleep(3000) } catch (_: InterruptedException) { return }
        }
    }

    private fun poll(link: BluetoothSocket, dev: BluetoothDevice) {
        val inp = link.inputStream; val out = link.outputStream
        fun ex(cmd: String): String {
            out.write((cmd + "\r").toByteArray(Charsets.US_ASCII)); out.flush()
            val sb = StringBuilder()
            while (sb.length < 4096) {
                val b = inp.read(); if (b < 0) throw IOException("adaptador desconectado")
                if (b == '>'.code) break
                sb.append(b.toChar())
            }
            return sb.toString()
        }
        for (c in listOf("ATZ", "ATE0", "ATL0", "ATS0", "ATH0", "ATAT1", "ATSP0")) ex(c)
        val supported = LinkedHashSet<Int>()
        var base = 0
        while (base <= 0xC0) {
            val r = ex("01" + "%02X".format(base))
            val d = data(r, base) ?: break
            if (d.size < 4) break
            val bits = d.take(4).fold(0L) { a, b -> (a shl 8) or b.toLong() }
            for (i in 1..32) if (bits and (1L shl (32 - i)) != 0L) supported += base + i
            if (bits and 1L == 0L) break
            base += 32
        }
        supported.removeAll { it % 32 == 0 }
        sink("obd_state", JSONObject().put("state", "online").put("device", dev.name.orEmpty())
            .put("supported", supported.joinToString(",") { "%02X".format(it) }))
        val fast = supported.filter { ObdPids.table[it]?.fast == true }
        val slow = supported.filter { it !in fast }
        var count1 = true
        var slowIdx = 0; var misses = 0
        while (!stop) {
            val round = fast + if (slow.isNotEmpty()) listOf(slow[slowIdx++ % slow.size]) else emptyList()
            for (pid in round) {
                if (stop) return
                val cmd = "01" + "%02X".format(pid)
                val t0 = SystemClock.elapsedRealtimeNanos()
                var r = ex(if (count1) cmd + "1" else cmd)
                if (count1 && r.contains('?')) { count1 = false; r = ex(cmd) }
                val t1 = SystemClock.elapsedRealtimeNanos()
                val d = data(r, pid)
                val j = JSONObject().put("pid", cmd).put("monoNs", t1).put("sendNs", t0)
                    .put("wall", System.currentTimeMillis()).put("raw", r.trim().replace(Regex("\\s+"), " "))
                if (d != null) {
                    misses = 0
                    j.put("hex", d.joinToString("") { "%02X".format(it) })
                    ObdPids.table[pid]?.let { def ->
                        if (d.size >= def.size) j.put("name", def.name).put("value", def.decode(d.toIntArray()))
                    }
                } else if (++misses > 60) throw IOException("OBD sem respostas válidas")
                sink("obd", j)
            }
        }
    }

    private fun data(resp: String, pid: Int): List<Int>? {
        val tag = "41" + "%02X".format(pid)
        for (line in resp.uppercase().lineSequence()) {
            val h = line.replace(" ", "").trim()
            val i = h.indexOf(tag)
            if (i < 0 || !h.all { it in '0'..'9' || it in 'A'..'F' }) continue
            val body = h.substring(i + 4)
            if (body.length < 2) continue
            return body.chunked(2).filter { it.length == 2 }.map { it.toInt(16) }
        }
        return null
    }

    companion object {
        private val SPP = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        private val NAME = Regex("obd|elm|vlink|v-link|vgate|veepeak|konnwei", RegexOption.IGNORE_CASE)
    }
}

/** Arquivo ao vivo (uma linha JSON por evento) legível pelo shell: Android/data/<pacote>/files/lab/live.ndjson. */
class LiveFile(context: Context) {
    private val f = File(context.getExternalFilesDir(null), "lab").apply { mkdirs() }.let { File(it, "live.ndjson") }
    private val w = f.bufferedWriter().also { }
    @Synchronized fun put(kind: String, j: JSONObject) {
        runCatching { w.write(JSONObject().put("k", kind).put("d", j).toString()); w.newLine(); w.flush() }
    }
    @Synchronized fun close() { runCatching { w.close() } }
}
