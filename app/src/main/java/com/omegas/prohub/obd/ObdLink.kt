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
    @Volatile private var busySince = 0L

    fun start(force: Boolean = false) {
        // O adaptador OBD só aceita um aparelho: este só lê o OBD se existir lab/obd.enabled (criado no aparelho que está no carro).
        if (!force && !File(context.getExternalFilesDir(null), "lab/obd.enabled").exists()) return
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
                s.use {
                    it.connect()
                    // Vigia: adaptador mudo por mais de 4 s com um pedido aberto => fecha o link e reconecta.
                    val dog = Thread({
                        try {
                            while (!stop && socket === s) {
                                Thread.sleep(500)
                                val b = busySince
                                if (b != 0L && SystemClock.elapsedRealtime() - b > 4000) { runCatching { s.close() }; break }
                            }
                        } catch (_: InterruptedException) { /* encerramento solicitado da vigia */ }
                    }, "omegas-obd-dog").also { d -> d.isDaemon = true; d.start() }
                    try { poll(it, dev) } finally { busySince = 0L; dog.interrupt() }
                }
            } catch (e: Exception) { err = e.message ?: e.javaClass.simpleName }
            socket = null
            if (stop) return
            sink("obd_state", JSONObject().put("state", "offline").put("error", err))
            try { Thread.sleep(3000) } catch (_: InterruptedException) { return }
        }
    }

    private fun poll(link: BluetoothSocket, dev: BluetoothDevice) {
        val inp = link.inputStream; val out = link.outputStream
        fun ex0(cmd: String): String {
            out.write((cmd + "\r").toByteArray(Charsets.US_ASCII)); out.flush()
            val sb = StringBuilder()
            while (sb.length < 4096) {
                val b = inp.read(); if (b < 0) throw IOException("adaptador desconectado")
                if (b == '>'.code) break
                sb.append(b.toChar())
            }
            return sb.toString()
        }
        fun ex(cmd: String): String {
            if (com.omegas.prohub.derivados.EcuSomenteLeitura.comandoObdVetado(cmd)) return "RECUSADO"
            busySince = SystemClock.elapsedRealtime()
            try { return ex0(cmd) } finally { busySince = 0L }
        }
        for (c in listOf("ATZ", "ATE0", "ATL0", "ATS0", "ATH0", "ATAT1", "ATSP0")) ex(c)
        // Perfil fixo deste carro (anunciado pela central, lido ao vivo em 2026-11-29). O app NÃO descobre PIDs.
        // A descoberta completa (01..FF, modos 03/06/07/09/0A) só roda se existir lab/discover.flag, feita por mim, uma vez.
        val discover = File(context.getExternalFilesDir(null), "lab/discover.flag").exists()
        val supported = LinkedHashSet<Int>(KNOWN_PIDS)
        sink("obd_state", JSONObject().put("state", "online").put("device", dev.name.orEmpty())
            .put("profile", "fixo").put("pids", KNOWN_PIDS.size))
        val probe = ArrayDeque<Int>()
        if (discover) { info(::ex); probe.addAll((1..0xFF).filter { it !in supported }) }
        val fast = supported.filter { ObdPids.table[it]?.fast == true }
        val slow = supported.filter { it !in fast }
        var count1 = true
        var slowIdx = 0; var misses = 0
        var roundIdx = 0
        var multiOk = fast.size > 1
        var multiFails = 0
        fun emit(pid: Int, raw: String, d: List<Int>?, t0: Long, t1: Long, multi: Boolean) {
            val j = JSONObject().put("pid", "01" + "%02X".format(pid)).put("monoNs", t1).put("sendNs", t0).put("midNs", (t0 + t1) / 2)
                .put("wall", System.currentTimeMillis()).put("raw", raw.trim().replace(Regex("\\s+"), " "))
            if (multi) j.put("multi", true)
            if (d != null) {
                misses = 0
                j.put("hex", d.joinToString("") { "%02X".format(it) })
                ObdPids.table[pid]?.let { def ->
                    if (d.size >= def.size) j.put("name", def.name).put("value", def.decode(d.toIntArray()))
                }
            } else if (++misses > 60) throw IOException("OBD sem respostas válidas")
            sink("obd", j)
        }
        fun single(pid: Int) {
            val cmd = "01" + "%02X".format(pid)
            val t0 = SystemClock.elapsedRealtimeNanos()
            var r = ex(if (count1) cmd + "1" else cmd)
            if (count1 && r.contains('?')) { count1 = false; r = ex(cmd) }
            emit(pid, r, data(r, pid), t0, SystemClock.elapsedRealtimeNanos(), false)
        }
        while (!stop) {
            if (multiOk) {
                val prio = fast.filter { it == 0x0C || it == 0x0B }
                val rest = pack(fast.filter { it !in prio })
                val groups = ArrayList<List<Int>>()
                if (prio.isNotEmpty()) groups += prio
                if (rest.isNotEmpty()) groups += rest[roundIdx++ % rest.size]
                for (grp in groups) {
                    if (stop) return
                    val t0 = SystemClock.elapsedRealtimeNanos()
                    val r = ex("01" + grp.joinToString("") { "%02X".format(it) })
                    val t1 = SystemClock.elapsedRealtimeNanos()
                    val got = multi(r, grp)
                    if (got.size < grp.size) multiFails++ else multiFails = 0
                    for (p in grp) got[p]?.let { emit(p, r, it, t0, t1, true) }
                    if (multiFails >= 3) {
                        multiOk = false
                        sink("obd_state", JSONObject().put("state", "online").put("multi", "desligado: ECU respondeu parcial"))
                    }
                }
            } else for (p in fast) { if (stop) return; single(p) }
            if (slow.isNotEmpty()) single(slow[slowIdx++ % slow.size])
            // PIDs que a ECU NÃO anuncia: um por volta, só leitura (algumas ECUs respondem mesmo sem anunciar).
            probe.removeFirstOrNull()?.let { p ->
                val t0 = SystemClock.elapsedRealtimeNanos()
                val r = ex("01" + "%02X".format(p) + if (count1) "1" else "")
                val d = data(r, p)
                if (d != null) emit(p, r, d, t0, SystemClock.elapsedRealtimeNanos(), false)
                else sink("obd_probe", JSONObject().put("pid", "01" + "%02X".format(p)).put("raw", r.trim().replace(Regex("\\s+"), " ")))
            }
        }
    }

    /** Uma vez por conexão, tudo só leitura: protocolo, tensão do adaptador, VIN/calibração (modo 09), falhas (03/07/0A), modo 06. */
    private fun info(ex: (String) -> String) {
        fun q(label: String, cmd: String) {
            val r = runCatching { ex(cmd) }.getOrDefault("erro")
            sink("obd_info", JSONObject().put("q", label).put("cmd", cmd).put("raw", r.trim().replace(Regex("\\s+"), " ")))
        }
        q("protocolo", "ATDP"); q("tensaoAdaptador", "ATRV")
        // Mode 09 (VIN e calibração) não é pedido.
        q("falhasArmazenadas", "03"); q("falhasPendentes", "07"); q("falhasPermanentes", "0A")
        for (m in listOf("00", "20", "40", "60", "80", "A0")) q("modo06_suporte_$m", "06$m")
        for (m in listOf("01", "02", "03", "04", "05", "06", "07", "08", "09", "0A", "0B", "0C", "0D", "0E", "0F", "21", "22", "23", "24", "25", "26", "27", "28", "29", "2A", "2B", "2C", "2D", "2E", "2F")) q("modo06_$m", "06$m")
    }

    /** A ECU entrega só o 1º quadro CAN (5 bytes úteis após o 41): agrupa PIDs até caber (visto no fio, 2026-11-29). */
    private fun pack(pids: List<Int>): List<List<Int>> {
        val out = ArrayList<List<Int>>(); var cur = ArrayList<Int>(); var used = 0
        for (p in pids) {
            val need = 1 + (ObdPids.sizeOf(p) ?: 1)
            if (used + need > 5 && cur.isNotEmpty()) { out += cur; cur = ArrayList(); used = 0 }
            cur += p; used += need
        }
        if (cur.isNotEmpty()) out += cur
        return out
    }

    /** Resposta de vários PIDs numa consulta só: percorre `41 PID dados…` com o tamanho da tabela. */
    private fun multi(resp: String, pids: List<Int>): Map<Int, List<Int>> {
        val sb = StringBuilder()
        val lines = resp.uppercase().lines().map { it.trim() }.filter { it.isNotEmpty() }
        for (l in lines) {
            val body = if (l.contains(':')) l.substringAfter(':') else l
            val h = body.replace(" ", "")
            if (!h.all { it in '0'..'9' || it in 'A'..'F' }) continue
            if (!l.contains(':') && h.length == 3) continue
            sb.append(h)
        }
        val b = sb.toString().chunked(2).filter { it.length == 2 }.map { it.toInt(16) }
        val out = HashMap<Int, List<Int>>()
        var i = b.indexOf(0x41) + 1
        if (i <= 0) return out
        while (i < b.size) {
            val pid = b[i]; val size = ObdPids.sizeOf(pid) ?: break
            if (i + 1 + size > b.size) break
            if (pid in pids) out[pid] = b.subList(i + 1, i + 1 + size)
            i += 1 + size
        }
        return out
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
        private val KNOWN_PIDS = listOf(0x01, 0x03, 0x04, 0x05, 0x06, 0x07, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x11, 0x13, 0x14, 0x15,
            0x1C, 0x1F, 0x21, 0x2F, 0x33, 0x42, 0x45, 0x47, 0x49, 0x4A, 0x93)
        private val SPP = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        private val NAME = Regex("obd|elm|vlink|v-link|vgate|veepeak|konnwei", RegexOption.IGNORE_CASE)
    }
}

/** Arquivo ao vivo (uma linha JSON por evento) legível pelo shell: Android/data/<pacote>/files/lab/live.ndjson. */
class LiveFile(context: Context) {
    private val f = File(context.getExternalFilesDir(null), "lab").apply { mkdirs() }.let { File(it, "live-" + System.currentTimeMillis() + ".ndjson") }
    private val w = f.bufferedWriter().also { }
    @Synchronized fun put(kind: String, j: JSONObject) {
        runCatching { w.write(JSONObject().put("k", kind).put("d", j).toString()); w.newLine(); w.flush() }
    }
    @Synchronized fun close() { runCatching { w.close() } }
}
