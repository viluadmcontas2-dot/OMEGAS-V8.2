package com.omegas.prohub.ecu

import android.os.SystemClock
import com.omegas.prohub.learning.DeferredLiveOnlyLearningStore
import com.omegas.prohub.learning.LiveOnlyLearningStore
import com.omegas.prohub.learning.SampleDecision
import com.omegas.prohub.storage.AppPaths
import com.omegas.prohub.usb.UsbSerialManager
import com.omegas.prohub.util.LatestOnlyBackgroundPipeline
import com.omegas.prohub.util.RealtimeLearningBuffer
import com.omegas.prohub.util.RingLog
import org.json.JSONObject
import java.security.MessageDigest

/**
 * Runtime único do aplicativo.
 *
 * O ciclo de vida da conexão técnica acompanha a conexão física USB. Um
 * simples reinício do loop não cria outra sessão nem aumenta confiança.
 *
 * A thread da ECU publica somente o quadro leve e volta imediatamente ao ciclo
 * MP48. A entrega visual mantém somente o quadro mais recente enquanto o consumidor
 * está ocupado. O aprendizado usa um
 * buffer quente limitado por geração USB: amostras são preservadas em FIFO curto
 * e quadros transitórios são coalescidos para a leitura mais recente. A sessão
 * gravada permanece como backlog frio/durável para auditoria/exportação.
 */
class NativeRuntimeManager(
    paths: AppPaths,
    private val usb: UsbSerialManager,
    private val log: RingLog,
    private val onStateChanged: () -> Unit,
    private val onTelemetryEvent: (JSONObject) -> Unit,
    private val onEngineExited: (Boolean) -> Unit,
    /** Quadro `48 01` cru de cada leitura válida (camada bruta v2); roda na thread da ECU, deve só enfileirar. */
    private val onRawFrame: (Mp48Telemetry, EngineMetrics) -> Unit = { _, _ -> },
    private val onReadHandshakeStalled: (Long) -> Unit = {},
) {
    companion object {
        /**
         * Espera padrão por uma fronteira dos pipelines. Eram 10 s: as sessões de 15–16/10 registraram
         * "Buffer não drenou … dentro de 10000ms" antes de importar o contexto AutoCal e antes de exportar, com o
         * agendador do serviço (o mesmo que reconecta o USB) parado esse tempo. O buffer quente tem janela curta;
         * o que não drenou em 1 s não vai drenar esperando mais.
         */
        private const val FLUSH_TIMEOUT_MS = 1_000L
        /** Exportar pode esperar um pouco mais pelo buffer, mas nunca travar: também chega pela thread do agendador e do escritor K. */
        private const val EXPORT_FLUSH_TIMEOUT_MS = 2_000L
    }

    private val snapshotLock = Any()
    private val learningSessionLock = Any()
    private val learning = DeferredLiveOnlyLearningStore(paths.runtimeRoot, log)
    private val telemetryDeliveryPipeline = LatestOnlyBackgroundPipeline(
        threadName = "omegas-telemetry-delivery",
        threadPriority = Thread.NORM_PRIORITY,
        onFailure = { sequence, error ->
            log.add(
                "ERROR",
                "TELEMETRY-DELIVERY",
                "Falha ao entregar quadro $sequence fora da thread ECU: ${error.message}",
            )
        },
    )
    private val learningPipeline = RealtimeLearningBuffer(
        threadName = "omegas-learning-realtime",
        importantCapacity = 128,
        threadPriority = Thread.NORM_PRIORITY - 1,
        onFailure = { sequence, error ->
            log.add(
                "ERROR",
                "LEARNING-PIPELINE",
                "Falha ao processar quadro $sequence: ${error.message}",
            )
        },
    )
    private val engine = ResponseDrivenEcuEngine(
        usb = usb,
        log = log,
        onTelemetry = ::consumeTelemetry,
        onStateChanged = ::consumeState,
    )
    private val serialAdmission = Mp48BackpressureScheduler(engine)

    @Volatile private var latestLearningState = safeLearningStatus()
    @Volatile private var latestLearningSequence = 0L
    @Volatile private var latestSnapshot = emptySnapshot()
    @Volatile private var intentionalStop = false
    @Volatile private var crashed = false
    @Volatile private var exitReported = false
    @Volatile private var currentUsbSessionId = 0L

    @Volatile var running = false
        private set
    @Volatile var ready = false
        private set
    @Volatile var stuck = false
        private set
    @Volatile var lastError = ""
        private set
    @Volatile var startedAt = 0L
        private set
    @Volatile var exitCount = 0
        private set

    /** Deve ser chamado somente quando uma nova conexão física USB é aberta. */
    fun beginUsbSession(sessionId: Long): JSONObject {
        // Entrega visual pode terminar em paralelo; o aprendizado não carrega fila
        // da sessão anterior. A nova geração invalida imediatamente o buffer velho.
        currentUsbSessionId = sessionId
        learningPipeline.beginGeneration(sessionId)
        latestLearningSequence = 0L
        engine.beginUsbSession(sessionId)
        val learningState = synchronized(learningSessionLock) { learning.startSession() }
        publishLearningState(0L, learningState)
        synchronized(snapshotLock) { latestSnapshot = emptySnapshot(sessionId, "INITIALIZING") }
        ready = false
        return JSONObject(learningState.toString())
    }

    /** Fecha somente a conexão física; a memória confirmada e a sessão gravada permanecem. */
    fun endUsbSession(reason: String): JSONObject {
        val endingSession = currentUsbSessionId
        // Dá uma janela curta para o buffer saudável terminar. Depois disso a RAM
        // não segura trabalho antigo: a sessão gravada continua disponível como
        // evidência durável, mas não invade a próxima conexão.
        learningPipeline.flush(750L)
        currentUsbSessionId = 0L
        learningPipeline.endGeneration(endingSession, 1L)
        engine.endUsbSession()
        val learningState = synchronized(learningSessionLock) { learning.endSession(reason) }
        publishLearningState(latestLearningSequence, learningState)
        synchronized(snapshotLock) { latestSnapshot = emptySnapshot(0L, reason) }
        ready = false
        return JSONObject(learningState.toString())
    }

    @Synchronized
    fun start(): Boolean {
        if (running || stuck || !usb.connected) return false
        intentionalStop = false
        crashed = false
        exitReported = false
        lastError = ""
        ready = false
        startedAt = System.currentTimeMillis()
        val ok = engine.start()
        running = ok
        if (!ok) {
            lastError = "A engine Android nativa não iniciou"
        } else {
            log.add("INFO", "ECU-NATIVE", "Runtime Android iniciado")
        }
        onStateChanged()
        return ok
    }

    @Synchronized
    fun stop(timeoutSeconds: Long = 8): Boolean {
        if (!running && !engine.isRunning()) {
            ready = false
            // Um stop anterior pode ter expirado antes de o leitor encerrar.
            stuck = false
            flushPipelines("parada com engine já inativa", timeoutSeconds * 1_000L)
            return true
        }
        intentionalStop = true
        engine.stop(graceful = true)
        val deadline = SystemClock.elapsedRealtime() + timeoutSeconds.coerceAtLeast(1) * 1_000L
        while (engine.isRunning() && SystemClock.elapsedRealtime() < deadline) {
            SystemClock.sleep(20L)
        }
        val stopped = !engine.isRunning()
        if (!stopped) {
            stuck = true
            lastError = "O núcleo Android não encerrou em ${timeoutSeconds}s"
            log.add("ERROR", "ECU-NATIVE", lastError)
        } else {
            flushPipelines("após parar engine", timeoutSeconds * 1_000L)
            running = false
            ready = false
            stuck = false
            reportExit(false)
        }
        onStateChanged()
        return stopped
    }

    @Synchronized
    fun restart(): Boolean {
        if (!stop()) return false
        return start()
    }

    /** Única autoridade serial disponibilizada aos managers Android. */
    fun serialScheduler(): Mp48SerialScheduler = serialAdmission

    fun statusJson(): JSONObject = engine.statusJson()
        .put("native", true)
        .put("running", running)
        .put("ready", ready)
        .put("startedAt", startedAt)
        .put("last_error", lastError)
        .put("telemetryScaleSchema", Mp48Protocol.TELEMETRY_SCALE_SCHEMA)
        .put("learningScaleMigration", learning.migrationStatus())
        .put("telemetryDeliveryPipeline", telemetryDeliveryPipeline.metricsJson())
        .put("learningPipeline", learningPipeline.metricsJson())
        .put("serialAdmission", serialAdmission.metricsJson())

    fun fullSnapshotJson(): String = snapshotJson()

    fun metricsJson(): String = statusJson()
        .put("learning", cachedLearningState())
        .toString()

    fun protocolJson(): String = JSONObject()
        .put("ok", true)
        .put("native", true)
        .put("mode", "response-driven")
        .put("baud", 9_600)
        .put("format", "8N1")
        .put("telemetry", hex(Mp48Protocol.CMD_TELEMETRY))
        .put("telemetryScaleSchema", Mp48Protocol.TELEMETRY_SCALE_SCHEMA)
        .put("disconnect", hex(Mp48Protocol.CMD_DISCONNECT))
        .put("mapRows", Mp48Protocol.MAP_ROWS)
        .put("mapColumns", Mp48Protocol.MAP_COLUMNS)
        .put("status", statusJson())
        .toString()

    fun selfTestJson(): String {
        val telemetryChecksum = Mp48Protocol.checksum(byteArrayOf(0x48, 0x01))
        val disconnectChecksum = Mp48Protocol.checksum(byteArrayOf(0x00, 0x01))
        val readRow = Mp48Protocol.readKRow(0)
        val writeCell = Mp48Protocol.writeKCell(0, 0, 0x93)
        val ok = telemetryChecksum == 0x49 &&
            disconnectChecksum == 0x01 &&
            (readRow.last().toInt() and 0xFF) ==
                Mp48Protocol.checksum(readRow.copyOfRange(0, readRow.lastIndex)) &&
            (writeCell.last().toInt() and 0xFF) ==
                Mp48Protocol.checksum(writeCell.copyOfRange(0, writeCell.lastIndex))
        return JSONObject()
            .put("ok", ok)
            .put("native", true)
            .put("telemetryScaleSchema", Mp48Protocol.TELEMETRY_SCALE_SCHEMA)
            .put("telemetryChecksum", telemetryChecksum)
            .put("disconnectChecksum", disconnectChecksum)
            .put("readRowFrame", hex(readRow))
            .put("writeCellFrame", hex(writeCell))
            .put("telemetryDeliveryPipeline", telemetryDeliveryPipeline.metricsJson())
            .put("learningPipeline", learningPipeline.metricsJson())
            .toString()
    }

    fun exportLearning(deviceId: String): JSONObject {
        flushLearning("antes de exportar aprendizado", EXPORT_FLUSH_TIMEOUT_MS)
        val exported = learning.export(deviceId)
        if (!exported.optBoolean("ok", false)) return exported.put("componentRevision", 0L)
        val canonical = JSONObject(exported.toString()).apply {
            remove("exportedAt")
            remove("componentRevision")
        }.toString()
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(Charsets.UTF_8))
        var revision = 0L
        repeat(7) { index -> revision = (revision shl 8) or (digest[index].toLong() and 0xFFL) }
        return exported.put("componentRevision", revision)
    }

    /**
     * Imports only contextual evidence from a read-only AutoCal snapshot.
     * It never prepares or invokes any ECU writer.
     */
    fun importNativeAutoCalSnapshot(snapshot: JSONObject): JSONObject {
        flushLearning("antes de importar contexto AutoCal")
        val result = learning.importNativeSnapshot(snapshot)
            .put("automatic", false)
            .put("manualOnly", true)
        publishLearningState(latestLearningSequence, safeLearningStatus())
        return result
    }

    fun learningStatus(): JSONObject {
        val cached = cachedLearningState()
        if (cached.optString("state") == DeferredLiveOnlyLearningStore.STATE_RESTORING) {
            val refreshed = safeLearningStatus()
            if (!refreshed.optBoolean("restoring", false)) {
                publishLearningState(latestLearningSequence, refreshed)
            }
        }
        val current = cachedLearningState()
        return current
            .put("ok", current.optBoolean("ok", true))
            .put("format", LiveOnlyLearningStore.FORMAT)
            .put("telemetryScaleSchema", Mp48Protocol.TELEMETRY_SCALE_SCHEMA)
            .put("scaleMigration", learning.migrationStatus())
            .put("pipeline", learningPipeline.metricsJson())
    }

    fun notifyCalibrationAdjustment(payload: JSONObject): JSONObject {
        flushLearning("antes de registrar ajuste confirmado")
        val result = learning.onCalibrationAdjustment(payload)
        publishLearningState(latestLearningSequence, safeLearningStatus())
        return result
    }

    fun previewKWrite(row: Int, column: Int, value: Int): JSONObject {
        flushLearning("antes de preparar sugestão manual")
        return learning.previewKWrite(row, column, value)
    }

    fun close() {
        stop(3)
        flushPipelines("encerramento do runtime", 2_000L)
        try { telemetryDeliveryPipeline.close() } catch (_: Exception) { /* encerrando */ }
        try { learningPipeline.close() } catch (_: Exception) { /* encerrando */ }
        try { engine.close() } catch (_: Exception) { /* encerrando */ }
        try { learning.close() } catch (_: Exception) { /* encerrando */ }
    }

    private fun consumeTelemetry(
        telemetry: Mp48Telemetry,
        decision: SampleDecision,
        metrics: EngineMetrics,
    ) {
        // Camada bruta v2: TODO quadro válido, antes de qualquer coalescência do pipeline; só enfileira, nunca espera.
        try { onRawFrame(telemetry, metrics) } catch (_: Exception) { /* gravar nunca atrapalha a ECU */ }
        val sequence = metrics.telemetryFrames
        val generation = currentUsbSessionId
        val learningState = learningLiveSummary()
        val live = telemetry.toJson()
            .put("session_id", generation)
            .put("version", "OMEGAS-NATIVE-CORE-5")
            .put("link", "ONLINE")
            .put("transaction", "IDLE")
            .put("sample_state", decision.state)
            .put("sample_reason", decision.reason)
            .put("sample_frame_count", decision.frameCount)
            .put("sample_minimum_frames", decision.minimumFrames)
            .put("sample_desired_frames", decision.desiredFrames)
            .put("sample_duration_ms", decision.durationMs)
            .put("sample", decision.toTelemetryJson())
            .put("learning_quality", decision.sample?.quality ?: JSONObject.NULL) // sem amostra = desconhecido, não 0%
            .put("stable_ms", decision.durationMs)
            .put("surface_cell", learningState.optString("state", "OBSERVING_ENGINE"))
            .put(
                "current_cell_confidence",
                learningState.optDouble("reference_confidence", learningState.optDouble("quality", 0.0)),
            )
            .put("k_interpolated", 0.0)
            .put("k_suggested", JSONObject.NULL)
            .put("delta_k", JSONObject.NULL)
            .put("last_frame_at", System.currentTimeMillis() / 1000.0)
            .put("last_frame_age_ms", 0)

        val runtime = metrics.toJson()
            .put("native", true)
            .put("link", "ONLINE")
            .put("serial_ready", true)
            .put("last_error", "")
            .put("telemetry_scale_schema", Mp48Protocol.TELEMETRY_SCALE_SCHEMA)
            .put("telemetry_delivery_pipeline", telemetryDeliveryPipeline.metricsJson())
            .put("learning_pipeline", learningPipeline.metricsJson())

        val root = JSONObject()
            .put("event", "telemetry")
            .put("session_id", generation)
            .put("version", "OMEGAS-NATIVE-CORE-5")
            .put("live", live)
            .put("runtime", runtime)
            .put("learning_state", learningState)
            .put("learning", learningState)

        synchronized(snapshotLock) { latestSnapshot = root }
        running = true
        ready = true
        lastError = ""

        if (!telemetryDeliveryPipeline.submit(sequence) { onTelemetryEvent(root) }) {
            log.add("WARN", "TELEMETRY-DELIVERY", "Quadro $sequence não aceito porque a fila está encerrando")
        }

        if (generation > 0L) {
            val important = decision.sample != null
            val accepted = learningPipeline.submit(
                generation = generation,
                sequence = sequence,
                important = important,
            ) {
                if (generation != currentUsbSessionId) return@submit
                synchronized(learningSessionLock) {
                    if (generation != currentUsbSessionId) return@synchronized
                    val processed = learning.ingest(telemetry, decision)
                    if (generation == currentUsbSessionId) publishLearningState(sequence, processed)
                }
            }
            if (!accepted && important && generation == currentUsbSessionId) {
                val buffer = learningPipeline.metricsJson()
                log.add(
                    "WARN",
                    "LEARNING-BUFFER",
                    "Amostra $sequence não coube no buffer quente; sessão gravada preserva a evidência. pending=${buffer.optInt("pending")}",
                )
            }
        }
    }

    private fun publishLearningState(sequence: Long, source: JSONObject) {
        if (sequence < latestLearningSequence) return
        val copy = JSONObject(source.toString())
        latestLearningSequence = sequence
        latestLearningState = copy
        val summary = learningLiveSummary()
        synchronized(snapshotLock) {
            val root = JSONObject(latestSnapshot.toString())
            root.put("learning_state", summary)
            root.put("learning", summary)
            root.optJSONObject("live")?.let { live ->
                live.put("surface_cell", summary.optString("state", "OBSERVING_ENGINE"))
                live.put(
                    "current_cell_confidence",
                    summary.optDouble("reference_confidence", summary.optDouble("quality", 0.0)),
                )
            }
            latestSnapshot = root
        }
    }

    private fun consumeState(status: JSONObject) {
        val state = status.optString("state")
        val wasRunning = running
        running = engine.isRunning()
        ready = engine.isSessionReady()
        lastError = status.optString("lastError", status.optString("message", lastError))
        if (state == "ERROR") crashed = true
        synchronized(snapshotLock) {
            val root = JSONObject(latestSnapshot.toString())
            root.put(
                "runtime",
                statusJson()
                    .put("link", if (ready) "ONLINE" else state)
                    .put("last_error", lastError)
                    .put("telemetry_scale_schema", Mp48Protocol.TELEMETRY_SCALE_SCHEMA),
            )
            latestSnapshot = root
        }
        if (state == "STOPPED") {
            synchronized(this) {
                // Ignora a notificação antiga caso outra execução já tenha iniciado.
                if (!engine.isRunning()) {
                    val lateStop = stuck
                    running = false
                    ready = false
                    if (lateStop) stuck = false
                    // O serviço reavalia a porta atual; pausa manual continua respeitada.
                    if (lateStop || (wasRunning && !intentionalStop)) reportExit(crashed)
                }
            }
        }
        if (currentUsbSessionId > 0L && running && !ready && !intentionalStop &&
            status.optInt("handshakeFailures") >= 5 && !status.optBoolean("handshakeNonRetryable") &&
            status.optInt("queuedTransactions") == 0
        ) onReadHandshakeStalled(currentUsbSessionId)
        onStateChanged()
    }

    private fun reportExit(wasCrash: Boolean) {
        if (exitReported) return
        exitReported = true
        exitCount += 1
        onEngineExited(wasCrash)
    }

    private fun snapshotJson(): String = synchronized(snapshotLock) {
        val fullLearning = cachedLearningState()
        JSONObject(latestSnapshot.toString())
            .put("learning", fullLearning)
            .put("learning_state", learningLiveSummary())
            .put("telemetry_delivery_pipeline", telemetryDeliveryPipeline.metricsJson())
            .put("learning_pipeline", learningPipeline.metricsJson())
            .toString()
    }

    private fun cachedLearningState(): JSONObject = JSONObject(latestLearningState.toString())

    private fun learningLiveSummary(): JSONObject {
        val state = latestLearningState
        return JSONObject()
            .put("state", state.optString("state", "OBSERVING_ENGINE"))
            .put("reason", state.optString("reason", ""))
            .put("learning", state.optBoolean("learning", false))
            .put("reference_confidence", state.optDouble("reference_confidence", 0.0))
            .put("quality", state.optDouble("quality", 0.0))
            .put("epoch", state.optInt("epoch", 1))
            .put("pipeline_pending", learningPipeline.metricsJson().optLong("pending", 0L))
    }

    private fun safeLearningStatus(): JSONObject = try {
        JSONObject(learning.statusJson().toString())
    } catch (error: Exception) {
        JSONObject()
            .put("ok", false)
            .put("state", "LEARNING_STATUS_UNAVAILABLE")
            .put("error", error.message ?: "Estado de aprendizado indisponível")
    }

    /**
     * Dreno do pipeline de aprendizado antes de exportar/registrar: no máximo FLUSH_TIMEOUT_MS (1 s; dono, 16/10).
     * O checkpoint que antecede a gravação pode perder o último segundo de amostras; é inofensivo,
     * e a gravação deixa de ficar "travada confirmando" enquanto o buffer não drena.
     */
    private fun flushLearning(boundary: String, timeoutMs: Long = FLUSH_TIMEOUT_MS): Boolean {
        val ok = learningPipeline.flush(timeoutMs)
        if (!ok) {
            log.add("WARN", "LEARNING-PIPELINE", "Buffer não drenou em $boundary dentro de ${timeoutMs}ms")
        }
        return ok
    }

    private fun flushPipelines(boundary: String, timeoutMs: Long = FLUSH_TIMEOUT_MS): Boolean {
        val deliveryOk = telemetryDeliveryPipeline.flush(timeoutMs)
        // Nunca permita que uma fronteira genérica espere indefinidamente por
        // histórico em RAM. O buffer quente tem janela curta por definição.
        val learningOk = learningPipeline.flush(timeoutMs.coerceAtMost(2_000L))
        if (!deliveryOk) {
            log.add("WARN", "TELEMETRY-DELIVERY", "Fila não drenou em $boundary dentro de ${timeoutMs}ms")
        }
        if (!learningOk) {
            log.add("WARN", "LEARNING-PIPELINE", "Buffer não drenou em $boundary dentro de ${timeoutMs.coerceAtMost(2_000L)}ms")
        }
        return deliveryOk && learningOk
    }

    private fun emptySnapshot(sessionId: Long = 0L, reason: String = "OFFLINE"): JSONObject = JSONObject()
        .put("version", "OMEGAS-NATIVE-CORE-5")
        .put("session_id", sessionId)
        .put("telemetry_valid", false)
        .put(
            "live",
            JSONObject()
                .put("state", reason)
                .put("rpm", 0)
                .put("petrol_ms", 0.0)
                .put("load_bar", 0.0),
        )
        .put(
            "runtime",
            JSONObject()
                .put("native", true)
                .put("link", "OFFLINE")
                .put("telemetry_scale_schema", Mp48Protocol.TELEMETRY_SCALE_SCHEMA),
        )
        .put("learning", JSONObject())
        .put("learning_state", JSONObject())

    private fun hex(bytes: ByteArray): String =
        bytes.joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }
}