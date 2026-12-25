package com.omegas.prohub.autocal

import com.omegas.prohub.ecu.AutoCalProtocol
import com.omegas.prohub.ecu.Mp48SerialScheduler
import com.omegas.prohub.ecu.Mp48SerialUnit
import com.omegas.prohub.ecu.Mp48WorkClass
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Escrita manual dos 12 bins de RPM do mapa K (KRpmBinsCore). Clone do AntiStalloParamsWriter SEM o toque único (apply):
 * gravar bins exige SEMPRE prévia (prepare) + 2º toque do dono (confirm) + leitura de volta. Nada dispara sozinho.
 */
class KRpmBinsWriter(
    private val serial: Mp48SerialScheduler,
    private val record: (type: String, data: JSONObject) -> Unit,
    /** Valores lidos de GIRI_PER_K (prévia ou leitura de volta): atualiza o que a tela mostra. */
    private val onRead: (session: Long, values: IntArray, trigger: String) -> Unit,
    /** Calibração em andamento: enquanto for verdade, nada é lido nem gravado aqui. */
    private val busy: () -> Boolean = { false },
    /** A leitura de volta falhou: o valor é desconhecido, a tela não pode mostrar o antigo como "lido". */
    private val onUnknown: (session: Long, trigger: String) -> Unit = { _, _ -> },
) {
    private class Pending(val token: String, val plan: KRpmBinsCore.Plan, val session: Long, val undoing: Boolean)

    private val executor = writerExecutor("omegas-k-rpm-bins")
    private val running = AtomicBoolean(false)
    private val backgroundRead = AtomicBoolean(false)
    private val lock = Any()
    private var pending: Pending? = null
    /** Valores anteriores da última gravação CONFIRMADA (para "Desfazer"), da sessão USB em que foi feita. */
    private var undoValues: IntArray? = null
    private var undoSession = 0L
    @Volatile private var status: JSONObject = JSONObject().put("state", "IDLE")

    fun statusJson(): String = synchronized(lock) {
        val copy = JSONObject(status.toString())
        val session = serial.writerSessionOrZero()
        val undo = undoValues
        copy.put("busy", running.get())
        copy.put(
            "undo",
            if (undo != null && undoSession == session && session > 0L) JSONObject().put("available", true).put("values", JSONArray(undo.toList()))
            else JSONObject().put("available", false),
        )
        copy.toString()
    }

    /** `{"0":1700}` → mapa índice→valor. Só inteiros (1.5, "abc" e lista são recusados). Devolve texto de erro em linguagem simples. */
    private fun parseChanges(text: String): Pair<Map<Int, Int>?, String?> {
        val obj = try { JSONObject(text) } catch (_: Exception) { return null to "Pedido inválido." }
        val out = LinkedHashMap<Int, Int>()
        for (key in obj.keys()) {
            val index = key.toIntOrNull() ?: return null to "Esse campo não existe."
            val raw = obj.get(key)
            if (raw !is Int && raw !is Long) return null to "O valor tem que ser um número inteiro."
            val value = (raw as Number).toLong()
            if (value < Int.MIN_VALUE || value > Int.MAX_VALUE) return null to "O valor está fora da faixa."
            out[index] = value.toInt()
        }
        if (out.isEmpty()) return null to "Nenhum número foi informado."
        return out to KRpmBinsCore.validate(out)
    }

    /**
     * Tela do mapa aberta: lê SOMENTE GIRI_PER_K.
     * Usa a mesma fila do gravador, sem prévia, sem token e SEM comando de escrita.
     * Duas visitas concorrentes não duplicam consultas. Falhas só afetam esta leitura.
     */
    fun readCurrent(): JSONObject {
        if (!serial.isConnected()) return writerFailure("USB desconectado")
        if (busy()) return writerFailure(CALIBRATION_BUSY)
        if (!backgroundRead.compareAndSet(false, true))
            return JSONObject().put("ok", true).put("alreadyReading", true)
        try {
            executor.execute {
                try {
                    val session = serial.requireWriterSession()
                    val values = esperandoAVez {
                        serial.unit(
                            reason = "mapa K (faixas de rotação): ler GIRI_PER_K ao abrir valores",
                            expectedSessionId = session,
                            workClass = Mp48WorkClass.READ_ONLY,
                            telemetryAfter = true,
                            waitTimeoutMs = 8_000L,
                        ) { unit -> readValues(unit) }
                    }
                    if (serial.isConnected() && serial.currentSessionId() == session)
                        onRead(session, values, "ABRIR_VALORES")
                } catch (error: Exception) {
                    record("k_rpm_bins_read", JSONObject()
                        .put("outcome", "ERROR")
                        .put("origin", "APP_UI_READ")
                        .put("error", (error.message ?: error.javaClass.simpleName).take(120)))
                } finally {
                    backgroundRead.set(false)
                }
            }
        } catch (_: RejectedExecutionException) {
            backgroundRead.set(false)
            return writerFailure("O aplicativo está encerrando.")
        }
        return JSONObject().put("ok", true).put("started", true)
    }

    /** 1º toque: valida, lê GIRI_PER_K ao vivo e monta a prévia. Não escreve nada. */
    fun prepare(changesJson: String): JSONObject {
        val (changes, problem) = parseChanges(changesJson)
        if (changes == null || problem != null) return writerFailure(problem ?: "Pedido inválido.")
        return preview(undoing = false) { values, undo -> KRpmBinsCore.plan(values, changes, undoFirst = undo?.get(0)) }
    }

    /** "Desfazer": prévia que volta aos valores de antes da última gravação. Grava só com [confirm], como qualquer outra. */
    fun prepareUndo(): JSONObject {
        val possible = synchronized(lock) { undoValues != null && undoSession == serial.writerSessionOrZero() && undoSession > 0L }
        if (!possible) return writerFailure("Não há o que desfazer.")
        return preview(undoing = true) { values, undo ->
            requireNotNull(undo) { "Não há o que desfazer." }
            KRpmBinsCore.plan(values, undo.indices.filter { undo[it] != values[it] }.associateWith { undo[it] }, undoFirst = undo[0])
        }
    }

    private fun preview(undoing: Boolean, buildPlan: (IntArray, IntArray?) -> KRpmBinsCore.Plan): JSONObject {
        if (!serial.isConnected()) return writerFailure("USB desconectado")
        if (busy()) return writerFailure(CALIBRATION_BUSY)
        if (!running.compareAndSet(false, true)) return writerFailure("Há outra operação em andamento; tente de novo.")
        synchronized(lock) { pending = null; status = JSONObject().put("state", "PREPARING") }
        try { executor.execute {
            var published = false
            fun publish(next: JSONObject) { if (published) return; synchronized(lock) { running.set(false); status = next }; published = true }
            try {
                val session = serial.requireWriterSession()
                val values = esperandoAVez { serial.unit(
                    reason = "mapa K (faixas de rotação): ler GIRI_PER_K para a prévia",
                    expectedSessionId = session,
                    workClass = Mp48WorkClass.READ_ONLY,
                    telemetryAfter = true,
                    waitTimeoutMs = 8_000L,
                ) { unit -> readValues(unit) } }
                onRead(session, values, "AO_VIVO")
                val undo = synchronized(lock) { undoValues?.takeIf { undoSession == session }?.copyOf() }
                val plan = buildPlan(values, undo)
                val token = UUID.randomUUID().toString()
                synchronized(lock) { pending = Pending(token, plan, session, undoing) }
                publish(
                    JSONObject()
                        .put("state", "READY")
                        .put("token", token)
                        .put("before", JSONArray(plan.before.toList()))
                        .put("after", JSONArray(plan.after.toList()))
                        .put("changed", JSONArray(plan.changedIndices))
                        .put("frames", JSONArray(plan.frames.map { writerFrameHex(it) }))
                        .put("frameHex", framesHex(plan.frames))
                        .put("noop", plan.noop),
                )
            } catch (error: Exception) {
                // IllegalArgumentException = regra das faixas (texto pronto para a tela); o resto é falha de leitura.
                val message = if (error is IllegalArgumentException) error.message
                else "Não consegui ler a central. Nada foi enviado. Confira o cabo e tente de novo."
                publish(JSONObject().put("state", "ERROR").put("message", message))
            } finally {
                if (!published) running.set(false)
            }
        } } catch (_: RejectedExecutionException) {
            return stopped()
        }
        return JSONObject().put("ok", true).put("started", true)
    }

    /** 2º toque (confirmação): só com o token da prévia, na mesma sessão USB. */
    fun confirm(token: String): JSONObject {
        val ready = synchronized(lock) { pending }
        if (ready == null || ready.token != token) return writerFailure("Não há conferência válida; refaça o toque.")
        if (ready.plan.noop) return writerFailure("Esses números já estão assim na central.")
        if (!serial.isConnected() || serial.writerSessionOrZero() != ready.session) return writerFailure("O cabo USB mudou desde a conferência; refaça o toque.")
        if (busy()) return writerFailure(CALIBRATION_BUSY) // a prévia continua válida: nada mudou
        if (!running.compareAndSet(false, true)) return writerFailure("Há outra operação em andamento; tente de novo.")
        synchronized(lock) { pending = null; status = JSONObject().put("state", "WRITING") }
        try { executor.execute {
            var published = false
            fun publish(next: JSONObject) { if (published) return; synchronized(lock) { running.set(false); status = next }; published = true }
            try {
                val result = serial.unit(
                    reason = "mapa K (faixas de rotação): gravar GIRI_PER_K (12 bins) com leitura de volta",
                    expectedSessionId = ready.session,
                    workClass = Mp48WorkClass.MANUAL_WRITE,
                    telemetryAfter = true,
                    waitTimeoutMs = 8_000L,
                ) { unit -> KRpmBinsCore.execute(io(unit), ready.plan) }
                finish(ready, result) { publish(it) }
            } catch (error: Exception) {
                val message = "A central está ocupada ou o cabo soltou. Nada foi dado como gravado. Confira o cabo e tente de novo."
                record("k_rpm_bins_write", JSONObject().put("outcome", "ERROR").put("message", message).put("origin", "APP_UI_MANUAL"))
                publish(JSONObject().put("state", "DONE").put("outcome", "ERROR").put("message", message))
            } finally {
                if (!published) running.set(false)
            }
        } } catch (_: RejectedExecutionException) {
            return stopped()
        }
        return JSONObject().put("ok", true).put("started", true)
    }

    /** Descarta a prévia (outro toque, troca de aba, USB caiu). Não mexe na central. */
    fun cancel(): JSONObject {
        synchronized(lock) {
            if (status.optString("state") == "READY") status = JSONObject().put("state", "IDLE")
            pending = null
        }
        return JSONObject().put("ok", true)
    }

    private fun finish(ready: Pending, result: KRpmBinsCore.Result, publish: (JSONObject) -> Unit) {
        val plan = ready.plan
        result.readback?.let { onRead(ready.session, it, "APOS_GRAVAR") }
        if (result.outcome == KRpmBinsCore.Outcome.READBACK_FAILED) onUnknown(ready.session, "APOS_GRAVAR_FALHOU")
        val json = JSONObject()
            .put("state", "DONE")
            .put("outcome", result.outcome.name)
            .put("message", result.message)
            .put("before", JSONArray(plan.before.toList()))
            .put("after", JSONArray(plan.after.toList()))
            .put("changed", JSONArray(plan.changedIndices))
            .put("readback", result.readback?.let { JSONArray(it.toList()) } ?: JSONObject.NULL)
            .put("valueChanged", result.valueChanged)
            .put("frames", JSONArray(result.frames.map { writerFrameHex(it) }))
            .put("frameHex", framesHex(result.frames))
            .put("written", JSONArray(result.written))
            .put("replyHex", result.replies.joinToString(" · ") { it.replyHex })
        synchronized(lock) {
            if (result.outcome == KRpmBinsCore.Outcome.CONFIRMED || result.outcome == KRpmBinsCore.Outcome.PARTIAL) {
                // PARTIAL: a leitura de volta é conhecida; o Desfazer pede os valores de antes e só os campos já gravados saem (por 14).
                // Desfazer que parou no meio continua apontando para o original, não para o estado misturado.
                if (!(ready.undoing && result.outcome == KRpmBinsCore.Outcome.PARTIAL)) undoValues = plan.before.copyOf()
                undoSession = ready.session
            } else if (result.outcome == KRpmBinsCore.Outcome.READBACK_FAILED || result.outcome == KRpmBinsCore.Outcome.READBACK_DIVERGED || result.valueChanged) {
                // A central pode já não estar no estado que o "Desfazer" supõe: não oferecer desfazer sobre valor incerto.
                undoValues = null
            }
        }
        record("k_rpm_bins_write", JSONObject(json.toString()).put("origin", "APP_UI_MANUAL"))
        publish(json)
    }

    private fun io(unit: Mp48SerialUnit) = KRpmBinsCore.Io(
        read = { readValues(unit) },
        write = { frame ->
            val reply = unit.writeParameter(frame, "mapa K: SetNumber indexado GIRI_PER_K")
            KRpmBinsCore.WriteReply(reply.acked, reply.transportError, reply.rawHex, reply.message)
        },
    )

    private fun readValues(unit: Mp48SerialUnit): IntArray {
        val reply = unit.parameterTransaction(AutoCalProtocol.readVector(KRpmBinsCore.ADDRESS), "mapa K (faixas de rotação): ler GIRI_PER_K")
        if (!reply.parameterAcknowledged) throw IllegalStateException(reply.error.ifBlank { "central não respondeu à leitura de GIRI_PER_K" })
        return KRpmBinsCore.valuesFromPayload(IntArray(reply.payload.size) { reply.payload[it].toInt() and 0xFF })
            ?: throw IllegalStateException("GIRI_PER_K veio com ${reply.payload.size} bytes (esperado 24)")
    }

    private fun framesHex(frames: List<ByteArray>) = frames.joinToString(" · ") { writerFrameHex(it) }

    private fun stopped(): JSONObject = stoppedWriter(lock) { message ->
        running.set(false)
        pending = null
        status = JSONObject().put("state", "ERROR").put("message", message)
    }

    fun close() = executor.shutdownNow()

    private companion object {
        const val CALIBRATION_BUSY = "Há calibração em andamento, tente de novo."
    }
}
