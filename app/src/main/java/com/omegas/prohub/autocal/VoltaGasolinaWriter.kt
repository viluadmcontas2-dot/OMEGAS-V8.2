package com.omegas.prohub.autocal

import com.omegas.prohub.ecu.AutoCalProtocol
import com.omegas.prohub.ecu.Mp48SerialScheduler
import com.omegas.prohub.ecu.Mp48SerialUnit
import com.omegas.prohub.ecu.Mp48WorkClass
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Liga a volta automática à gasolina (VoltaGasolinaCore) à porta serial. Só roda por toque do dono: UMA chamada `apply(json)`
 * = ler → gravar (cada quadro com ACK) → reler → comparar; "Gravado" só depois da releitura igual. Desfazer = outro toque.
 * Nada aqui dispara sozinho. `readCurrent()` só lê (TEMPO_RITORNO_BENZINA, RIF_PRESS_DIFF, COEFF_PRESS_DIFF).
 *
 * `apply`: {"acao":"desligar"} | {"acao":"ligar"} | {"acao":"espera","segundos":0..3} | {"acao":"pressao","mbar":200..2000}
 * | {"acao":"desfazer"}. A pressão só grava com VoltaGasolinaCore.PRESSURE_WRITE_ENABLED e se a tabela lida bater com a do
 * original (VoltaGasolinaCore.consistentWithOriginal); senão recusa sem enviar.
 */
class VoltaGasolinaWriter(
    private val serial: Mp48SerialScheduler,
    private val record: (type: String, data: JSONObject) -> Unit,
    /** Valor lido da central (leitura, prévia ou releitura): atualiza o que a tela mostra. */
    private val onRead: (session: Long, name: String, address: Int, values: IntArray, trigger: String) -> Unit,
    private val busy: () -> Boolean = { false },
    private val onUnknown: (session: Long, name: String, address: Int, trigger: String) -> Unit = { _, _, _, _ -> },
    private val undoFile: java.io.File? = null,
) {
    private val executor = writerExecutor("omegas-volta-gasolina")
    private val running = AtomicBoolean(false)
    private val reading = AtomicBoolean(false)
    private val lock = Any()
    @Volatile private var status: JSONObject = JSONObject().put("state", "IDLE")
    /** Tempo guardado ao desligar (como o campo +0x1270 do formulário original): religar devolve este tempo. */
    private var savedTempo = 0

    /**
     * O que havia na central ANTES, lido antes do primeiro quadro, mais o que já foi mandado. Sobrevive à troca de sessão
     * USB e ao app fechar ([undoFile]). Valores de 16 bits sem sinal.
     */
    private class Undo(
        var session: Long = 0L,
        var tempo: Int? = null, var tempoSent: Int? = null,
        var rif: IntArray? = null, var coeff: IntArray? = null, var rifSent: IntArray? = null, var coeffSent: IntArray? = null,
        /** A última escrita da tabela não terminou conferida: não pode ser descartada por outro toque. */
        var broken: Boolean = false,
    ) {
        val empty get() = tempo == null && rif == null
        fun copy() = Undo(session, tempo, tempoSent, rif?.copyOf(), coeff?.copyOf(), rifSent?.copyOf(), coeffSent?.copyOf(), broken)

        /** A central está no estado de antes, no mandado, ou numa mistura dos dois (a mesma gravação, na mesma central). */
        fun matches(nowTempo: Int?, nowRif: IntArray?, nowCoeff: IntArray?): Boolean {
            fun words(now: IntArray?, before: IntArray?, sent: IntArray?) =
                before == null || (now != null && now.size == before.size && now.indices.all { now[it] == before[it] || now[it] == sent!![it] })
            return (tempo == null || nowTempo == tempo || nowTempo == tempoSent) && words(nowRif, rif, rifSent) && words(nowCoeff, coeff, coeffSent)
        }

        fun json(): JSONObject = JSONObject().also { o ->
            tempo?.let { o.put("tempo", it).put("tempoSent", tempoSent) }
            rif?.let { o.put("rif", JSONArray(it.toList())).put("coeff", JSONArray(coeff!!.toList()))
                .put("rifSent", JSONArray(rifSent!!.toList())).put("coeffSent", JSONArray(coeffSent!!.toList())).put("broken", broken) }
        }
    }

    private var undo: Undo = loadUndo()

    private fun loadUndo(): Undo = try {
        val o = JSONObject(undoFile!!.readText())
        fun words(k: String) = o.optJSONArray(k)?.let { a -> IntArray(a.length()) { a.getInt(it) } }
        // session = -1: veio do disco, sempre confere a central antes de desfazer.
        Undo(-1L, if (o.has("tempo")) o.getInt("tempo") else null, if (o.has("tempoSent")) o.getInt("tempoSent") else null,
            words("rif"), words("coeff"), words("rifSent"), words("coeffSent"), o.optBoolean("broken"))
    } catch (_: Exception) { Undo() }

    private fun saveUndo() {
        val file = undoFile ?: return
        try {
            if (undo.empty) file.delete() else file.writeText(undo.json().toString())
        } catch (error: Exception) {
            record("volta_gasolina_undo", JSONObject().put("outcome", "NAO_SALVO").put("detail", (error.message ?: "").take(120)))
        }
    }

    fun statusJson(): String = synchronized(lock) {
        val copy = JSONObject(status.toString())
        val session = serial.writerSessionOrZero()
        val available = session > 0L && !undo.empty
        // "Gravado" é da sessão em que foi conferido: trocou o cabo, a frase não volta.
        if (copy.optString("state") == "DONE" && copy.optLong("session") != session &&
            (session > 0L || copy.optString("outcome") == "CONFIRMED")
        ) { copy.put("state", "IDLE"); copy.remove("message"); copy.remove("outcome") }
        copy.put("busy", running.get())
        copy.put("pressureWritable", VoltaGasolinaCore.PRESSURE_WRITE_ENABLED)
        copy.put("notProven", JSONArray(VoltaGasolinaCore.NOT_PROVEN))
        copy.put("undo", JSONObject().put("available", available))
        copy.toString()
    }

    /** Só leitura, na fila READ_ONLY. Duas visitas seguidas não duplicam a leitura. */
    fun readCurrent(): JSONObject {
        if (!serial.isConnected()) return writerFailure("USB desconectado")
        if (busy()) return writerFailure(CALIBRATION_BUSY)
        if (!reading.compareAndSet(false, true)) return JSONObject().put("ok", true).put("alreadyReading", true)
        try {
            executor.execute {
                try {
                    val session = serial.requireWriterSession()
                    serial.unit("volta à gasolina: ler tempo e tabela de pressão", session, Mp48WorkClass.READ_ONLY, true, 8_000L) { unit ->
                        publishRead(session, "TEMPO_RITORNO_BENZINA", VoltaGasolinaCore.TEMPO_ADDRESS, intArrayOf(readTempo(unit)), "ABRIR_VOLTA")
                        publishRead(session, "RIF_PRESS_DIFF", VoltaGasolinaCore.RIF_ADDRESS, readWords(unit, VoltaGasolinaCore.RIF_ADDRESS), "ABRIR_VOLTA")
                        publishRead(session, "COEFF_PRESS_DIFF", VoltaGasolinaCore.COEFF_ADDRESS, readWords(unit, VoltaGasolinaCore.COEFF_ADDRESS), "ABRIR_VOLTA")
                    }
                } catch (error: Exception) {
                    record("volta_gasolina_read", JSONObject().put("outcome", "ERROR").put("error", (error.message ?: error.javaClass.simpleName).take(120)))
                } finally {
                    reading.set(false)
                }
            }
        } catch (_: RejectedExecutionException) {
            reading.set(false)
            return writerFailure("O aplicativo está encerrando.")
        }
        return JSONObject().put("ok", true).put("started", true)
    }

    fun apply(json: String): JSONObject {
        val req = try { JSONObject(json) } catch (_: Exception) { return writerFailure("Pedido inválido.") }
        val acao = req.optString("acao")
        if (acao !in setOf("ligar", "desligar", "espera", "pressao", "salvar", "desfazer")) return writerFailure("Pedido inválido.")
        val seconds: Int? = if (acao in setOf("espera", "salvar") && req.has("segundos")) {
            val v = req.opt("segundos")
            if (v !is Int || v !in 0..VoltaGasolinaCore.TEMPO_MAX) return writerFailure("A espera tem que ficar entre 0 e ${VoltaGasolinaCore.TEMPO_MAX} segundos.")
            v
        } else null
        val mbar: Int? = if (acao in setOf("pressao", "salvar") && req.has("mbar")) {
            if (!VoltaGasolinaCore.PRESSURE_WRITE_ENABLED) return writerFailure("Mudar a pressão não está liberado neste aplicativo. Nada foi enviado.")
            val v = req.opt("mbar")
            if (v !is Int || v !in VoltaGasolinaCore.PMP_MIN_MBAR..VoltaGasolinaCore.PMP_MAX_MBAR || v % 5 != 0) return writerFailure("A pressão tem que ficar entre 0,2 e 2,0 bar.")
            v
        } else null
        if (acao == "espera" && seconds == null) return writerFailure("A espera tem que ficar entre 0 e ${VoltaGasolinaCore.TEMPO_MAX} segundos.")
        if (acao == "pressao" && mbar == null) return writerFailure("A pressão tem que ficar entre 0,2 e 2,0 bar.")
        if (acao == "salvar" && seconds == null && mbar == null) return writerFailure("Nada mudou para salvar.")
        if (!serial.isConnected()) return writerFailure("USB desconectado")
        if (busy()) return writerFailure(CALIBRATION_BUSY)
        val session = try { serial.requireWriterSession() } catch (_: Exception) { return writerFailure("USB desconectado") }
        if (acao == "desfazer" && synchronized(lock) { undo.empty }) return writerFailure("Não há nada para desfazer.")
        if (!running.compareAndSet(false, true)) return writerFailure("Há outra operação em andamento; tente de novo.")
        synchronized(lock) { status = JSONObject().put("state", "WRITING").put("acao", acao) }
        try {
            executor.execute {
                var published = false
                fun publish(next: JSONObject) { if (published) return; synchronized(lock) { running.set(false); status = next }; published = true }
                try {
                    val result = serial.unit("volta à gasolina: $acao (ler, gravar, reler)", session, Mp48WorkClass.MANUAL_WRITE, true, 15_000L) { unit ->
                        val previous = synchronized(lock) { undo.copy() }
                        val io = if (acao == "desfazer") io(unit) else remembering(io(unit), session)
                        when (acao) {
                            "desligar" -> {
                                val now = io.readTempo()
                                if (now != VoltaGasolinaCore.OFF) synchronized(lock) { savedTempo = now }
                                VoltaGasolinaCore.executeTempo(io, VoltaGasolinaCore.OFF)
                            }
                            "ligar" -> VoltaGasolinaCore.executeTempo(io, VoltaGasolinaCore.toggleTarget(true, synchronized(lock) { savedTempo }))
                            "espera" -> VoltaGasolinaCore.executeTempo(io, seconds!!)
                            "pressao" -> VoltaGasolinaCore.executePressure(io, mbar!!)
                            // Salvar = espera e pressão num toque; a pressão só segue se a espera deu certo.
                            "salvar" -> {
                                val t = seconds?.let { VoltaGasolinaCore.executeTempo(io, it) }
                                val p = if (t == null || t.ok) mbar?.let { VoltaGasolinaCore.executePressure(io, it) } else null
                                VoltaGasolinaCore.combine(t, p)
                            }
                            else -> restore(io, session)
                        }.also { result ->
                            // Nada mudou na central: o Desfazer continua como era antes deste toque.
                            if (acao != "desfazer" && result.outcome == VoltaGasolinaCore.Outcome.NOT_ACKED) synchronized(lock) { undo = previous; saveUndo() }
                        }
                    }
                    publish(finish(session, acao, result))
                } catch (error: Throwable) {
                    val message = "A central está ocupada ou o cabo soltou. Nada foi dado como gravado. Confira o cabo e tente de novo."
                    record("volta_gasolina_write", JSONObject().put("outcome", "ERROR").put("acao", acao).put("message", message))
                    publish(JSONObject().put("state", "DONE").put("session", session).put("outcome", "ERROR").put("message", message))
                } finally {
                    if (!published) running.set(false)
                }
            }
        } catch (_: RejectedExecutionException) {
            synchronized(lock) { running.set(false); status = JSONObject().put("state", "ERROR").put("message", "O app está encerrando; nada foi enviado.") }
            return writerFailure("O app está encerrando; nada foi enviado.")
        }
        return JSONObject().put("ok", true).put("started", true)
    }

    private fun finish(session: Long, acao: String, r: VoltaGasolinaCore.Result): JSONObject {
        r.tempo?.let { publishRead(session, "TEMPO_RITORNO_BENZINA", VoltaGasolinaCore.TEMPO_ADDRESS, intArrayOf(it), "APOS_GRAVAR") }
        r.rif?.let { publishRead(session, "RIF_PRESS_DIFF", VoltaGasolinaCore.RIF_ADDRESS, it, "APOS_GRAVAR") }
        r.coeff?.let { publishRead(session, "COEFF_PRESS_DIFF", VoltaGasolinaCore.COEFF_ADDRESS, it, "APOS_GRAVAR") }
        if (r.outcome == VoltaGasolinaCore.Outcome.READBACK_FAILED) {
            if (r.beforeTempo != null) onUnknown(session, "TEMPO_RITORNO_BENZINA", VoltaGasolinaCore.TEMPO_ADDRESS, "APOS_GRAVAR_FALHOU")
            if (r.beforeRif != null) {
                onUnknown(session, "RIF_PRESS_DIFF", VoltaGasolinaCore.RIF_ADDRESS, "APOS_GRAVAR_FALHOU")
                onUnknown(session, "COEFF_PRESS_DIFF", VoltaGasolinaCore.COEFF_ADDRESS, "APOS_GRAVAR_FALHOU")
            }
        }
        synchronized(lock) {
            val done = r.outcome == VoltaGasolinaCore.Outcome.CONFIRMED || r.outcome == VoltaGasolinaCore.Outcome.NOTHING_TO_DO
            if (acao == "desfazer" && done) undo = Undo()
            else if (acao != "desfazer" && r.outcome == VoltaGasolinaCore.Outcome.CONFIRMED) undo.broken = false
            saveUndo()
        }
        val json = JSONObject()
            .put("state", "DONE")
            .put("session", session)
            .put("acao", acao)
            .put("outcome", r.outcome.name)
            .put("message", r.message)
            .put("tempo", r.tempo ?: JSONObject.NULL)
            .put("beforeTempo", r.beforeTempo ?: JSONObject.NULL)
            .put("sent", r.sent)
            .put("frameHex", JSONArray(r.frames.take(r.sent).map { writerFrameHex(it) }))
        record("volta_gasolina_write", JSONObject(json.toString()).put("origin", "APP_UI_MANUAL"))
        return json
    }

    /** Guarda o "antes" lido nesta mesma operação e o que vai sendo mandado, ANTES de cada quadro sair. */
    private fun remembering(io: VoltaGasolinaCore.Io, session: Long): VoltaGasolinaCore.Io {
        var tempo: Int? = null
        var rif: IntArray? = null
        var coeff: IntArray? = null
        var tempoStarted = false
        var tableStarted = false
        return VoltaGasolinaCore.Io(
            readTempo = { io.readTempo().also { tempo = it } },
            readRif = { io.readRif().also { rif = it } },
            readCoeff = { io.readCoeff().also { coeff = it } },
            write = { frame ->
                synchronized(lock) {
                    fun byte(i: Int) = frame[i].toInt() and 0xFF
                    undo.session = session
                    if (byte(0) == 0x12) {
                        if (!tempoStarted) {
                            tempoStarted = true
                            undo.tempo = tempo
                            if (!undo.broken) { undo.rif = null; undo.coeff = null; undo.rifSent = null; undo.coeffSent = null }
                        }
                        undo.tempoSent = byte(3)
                    } else {
                        if (!tableStarted) {
                            tableStarted = true
                            if (!tempoStarted) { undo.tempo = null; undo.tempoSent = null }
                            // Tabela que já estava pela metade: o "antes" bom é o primeiro, não a mistura.
                            if (!undo.broken || undo.rif == null) {
                                undo.rif = rif!!.copyOf(); undo.coeff = coeff!!.copyOf()
                                undo.rifSent = rif!!.copyOf(); undo.coeffSent = coeff!!.copyOf()
                            }
                            undo.broken = true
                        }
                        (if (byte(1) == (VoltaGasolinaCore.RIF_ADDRESS and 0xFF)) undo.rifSent!! else undo.coeffSent!!)[byte(3)] = byte(4) or (byte(5) shl 8)
                    }
                    saveUndo()
                }
                io.write(frame)
            },
        )
    }

    /** Volta ao que era. De outra sessão USB (ou do disco), só se a central ainda estiver como este app a deixou. */
    private fun restore(io: VoltaGasolinaCore.Io, session: Long): VoltaGasolinaCore.Result {
        val target = synchronized(lock) { undo.copy() }
        if (target.session != session) {
            val matches = try {
                target.matches(target.tempo?.let { io.readTempo() }, target.rif?.let { io.readRif() }, target.coeff?.let { io.readCoeff() })
            } catch (_: Exception) {
                return VoltaGasolinaCore.Result(VoltaGasolinaCore.Outcome.ERROR, "Não consegui ler a central. Nada foi enviado. Confira o cabo e tente de novo.")
            }
            if (!matches) return VoltaGasolinaCore.Result(
                VoltaGasolinaCore.Outcome.INCONSISTENT,
                "A central agora tem outros valores. Por segurança, o Desfazer não grava por cima. Nada foi enviado.",
            )
        }
        val t = target.tempo?.let { VoltaGasolinaCore.executeTempo(io, it) }
        val p = if (t == null || t.ok) target.rif?.let { VoltaGasolinaCore.executeRestore(io, it, target.coeff!!) } else null
        return VoltaGasolinaCore.combine(t, p)
    }

    private fun publishRead(session: Long, name: String, address: Int, values: IntArray, trigger: String) {
        // COEFF_PRESS_DIFF é s16 (o original limita a ±99,9 × 100): a tela recebe com sinal, como no snapshot.
        val shown = if (address == VoltaGasolinaCore.COEFF_ADDRESS) IntArray(values.size) { values[it].toShort().toInt() } else values
        if (serial.isConnected() && serial.currentSessionId() == session) onRead(session, name, address, shown, trigger)
    }

    private fun io(unit: Mp48SerialUnit) = VoltaGasolinaCore.Io(
        readTempo = { readTempo(unit) },
        readRif = { readWords(unit, VoltaGasolinaCore.RIF_ADDRESS) },
        readCoeff = { readWords(unit, VoltaGasolinaCore.COEFF_ADDRESS) },
        write = { frame ->
            val reply = unit.writeParameter(frame, "volta à gasolina: gravar")
            VoltaGasolinaCore.WriteReply(reply.acked, reply.transportError, reply.rawHex, reply.message)
        },
    )

    private fun payload(unit: Mp48SerialUnit, request: ByteArray, what: String): IntArray {
        val reply = unit.parameterTransaction(request, "volta à gasolina: ler $what")
        if (!reply.parameterAcknowledged) throw IllegalStateException(reply.error.ifBlank { "central não respondeu à leitura de $what" })
        return IntArray(reply.payload.size) { reply.payload[it].toInt() and 0xFF }
    }

    private fun readTempo(unit: Mp48SerialUnit): Int {
        val p = payload(unit, AutoCalProtocol.readScalar(VoltaGasolinaCore.TEMPO_ADDRESS), "TEMPO_RITORNO_BENZINA")
        if (p.size != 1) throw IllegalStateException("TEMPO_RITORNO_BENZINA veio com ${p.size} bytes (esperado 1)")
        return p[0]
    }

    private fun readWords(unit: Mp48SerialUnit, address: Int): IntArray {
        val p = payload(unit, AutoCalProtocol.readVector(address), "SC $address")
        return VoltaGasolinaCore.wordsFromPayload(p, VoltaGasolinaCore.POINTS)
            ?: throw IllegalStateException("SC $address veio com ${p.size} bytes (esperado 30)")
    }

    fun close() = executor.shutdownNow()

    private companion object {
        const val CALIBRATION_BUSY = "Há calibração em andamento, tente de novo."
    }
}
