package com.omegas.prohub.calibration

import com.omegas.prohub.autocal.AutoRefinePolicy
import com.omegas.prohub.util.AtomicJsonFile
import com.omegas.prohub.ecu.KFactorProtocol
import com.omegas.prohub.ecu.Mp48Protocol
import com.omegas.prohub.ecu.Mp48SerialScheduler
import com.omegas.prohub.ecu.Mp48SerialUnit
import com.omegas.prohub.ecu.Mp48WorkClass
import com.omegas.prohub.usb.UsbProtocolReply
import com.omegas.prohub.util.RingLog
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Autoridade Android da curva azul K factor.
 *
 * Toda escrita é iniciada pelo usuário e confirmada por ACK + readback.
 * Backup da Curva K é uma ação manual separada; não é pré-requisito para escrever.
 * Sugestões do aprendizado nunca chamam este gerenciador.
 */
class KFactorManager(
    /** Pasta de trabalho (AppPaths.runtimeRoot no app; pasta temporária nos testes JVM). */
    private val runtimeRoot: File,
    private val serial: Mp48SerialScheduler,
    private val log: RingLog,
    private val onBusyChanged: (Boolean) -> Unit,
    private val onConfirmedBatch: (JSONObject) -> Unit = {},
    /** Curva lida por inteiro da ECU (qualquer origem: botão, abertura de tela, leitura automática). */
    private val onCurveRead: (JSONObject) -> Unit = {},
    private val publishManualBackup: (File) -> JSONObject = {
        JSONObject().put("ok", true).put("published", false)
    },
    private val busy: OwnedBusyLock = OwnedBusyLock(),
) {
    companion object {
        const val MAX_BATCH_POINTS = KFactorProtocol.POINT_COUNT
        const val MIN_SAFE_FACTOR = 0.60
        const val MAX_SAFE_FACTOR = KFactorProtocol.MAX_WRITE_FACTOR
    }

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "omegas-k-factor-writer").apply { isDaemon = true }
    }
    private val cacheFile = File(runtimeRoot, "k_factor_cache.json")
    private val historyFile = File(runtimeRoot, "k_factor_history.json")
    /** Pontos {antes, alvo} de um lote que já mandou quadro e ainda não foi resolvido pela leitura da central. */
    private val pendingFile = File(runtimeRoot, "k_factor_pending.json")
    private val backupDir = File(runtimeRoot, "k_factor_backups").apply { mkdirs() }
    private val statusLock = Any()
    @Volatile private var status = JSONObject()
        .put("state", "IDLE")
        .put("busy", false)
        .put("message", "Aguardando ação manual")

    fun isBusy(): Boolean = busy.isBusy()
    @Volatile private var verify = JSONObject().put("phase", KBatchVerifyCore.Phase.IDLE)
    fun writeVerifyJson(): String = synchronized(statusLock) { verify.toString() }
    private fun setVerify(phase: String, detail: String) = synchronized(statusLock) {
        verify = JSONObject().put("phase", phase).put("detail", detail).put("kind", "curve")
            .put("label", if (phase == KBatchVerifyCore.Phase.FAILED) "não confere" else if (phase == KBatchVerifyCore.Phase.FIXING) "corrigindo" else "conferindo")
    }

    fun statusJson(): String = synchronized(statusLock) { JSONObject(status.toString()).toString() }

    fun historyJson(): String = loadHistory().toString()

    /** Última curva confirmada pela ECU (leitura ou gravação com readback), para a linha do tempo da sessão. */
    fun cachedCurveJson(): JSONObject = loadCache()

    /**
     * Réplica funcional do ActionResetKFactorExecute do ProgBase 4.2.0.6.
     *
     * A prova canônica em 0x0051A070 itera o vetor MUL_ACT e chama
     * TAebVector.SetDouble com 1.0 em cada elemento. O OMEGAS preserva o
     * mesmo alvo (MUL_ACT 0x0161, Q14 0x4000) e acrescenta ACK + readback.
     * VECT_AUTOCAL_EE é uma superfície distinta e não é o alvo deste reset.
     */
    fun startResetToNeutral(reason: String = "Neutralizar MUL_ACT live em 1.0 · OMEGAS"): JSONObject {
        val expectedSessionId = try { currentSessionId() } catch (error: Exception) {
            return error(error.message ?: "USB desconectado")
        }
        val token = busy.tryAcquire()
        if (token == 0L) return error("Outra operação de calibração está em andamento")
        val resetId = "KRESET-" + System.currentTimeMillis() + "-" + UUID.randomUUID().toString().take(8)
        onBusyChanged(true)
        update("RESET_READING", "Lendo Curva K antes do reset", 0, JSONObject().put("resetId", resetId))
        executor.execute {
            var delegated = false
            try {
                val axisRaw = readRawPoints(KFactorProtocol.readPetrolAxis(), "eixo Petrol Inj para reset K", expectedSessionId)
                val factorsRaw = readRawPoints(KFactorProtocol.readFactors(), "Curva K antes do reset", expectedSessionId)
                val now = System.currentTimeMillis()
                val cache = curveJson(axisRaw, factorsRaw)
                    .put("schema", "omegas-k-factor-cache-v1")
                    .put("updatedAt", now)
                    .put("complete", true)
                    .put("sessionConfirmed", true)
                    .put("sessionId", expectedSessionId)
                    .put("source", "ECU_RESET_PRECHECK")
                    .put("hash", hash(factorsRaw))
                AtomicJsonFile.write(cacheFile, cache.toString(2), keepBackup = false)

                val targetRaw = KFactorProtocol.rawFromFactor(1.0)
                val points = JSONArray()
                repeat(KFactorProtocol.POINT_COUNT) { index ->
                    val currentRaw = factorsRaw[index]
                    if (currentRaw != targetRaw) {
                        points.put(JSONObject()
                            .put("index", index)
                            .put("currentRaw", currentRaw)
                            .put("targetRaw", targetRaw)
                            .put("currentFactor", KFactorProtocol.factorFromRaw(currentRaw))
                            .put("targetFactor", 1.0))
                    }
                }

                if (points.length() == 0) {
                    update(
                        "RESET_CONFIRMED",
                        "Curva K já está neutra em 1.0",
                        100,
                        JSONObject().put("resetId", resetId).put("changedPoints", 0),
                    )
                } else {
                    delegated = true
                    executeBatch(resetId, points, reason, expectedSessionId, token)
                }
            } catch (error: Exception) {
                update(
                    "RESET_FAILED",
                    error.message ?: "Reset da Curva K interrompido",
                    100,
                    JSONObject().put("resetId", resetId),
                )
            } finally {
                if (!delegated) releaseBusy(token)
            }
        }
        return JSONObject()
            .put("ok", true)
            .put("started", true)
            .put("action", "RESET_K_FACTOR")
            .put("resetId", resetId)
            .put("targetFactor", 1.0)
            .put("targetRaw", KFactorProtocol.rawFromFactor(1.0))
            .put("automatic", false)
            .put("humanConfirmed", true)
    }

    @Synchronized
    fun beginUsbSession(sessionId: Long) {
        val cache = loadCache()
            .put("sessionConfirmed", false)
            .put("sessionStartedAt", System.currentTimeMillis())
            .put("sessionId", sessionId)
        AtomicJsonFile.write(cacheFile, cache.toString(2), keepBackup = false)
        update("CURVE_PENDING", "Leia a curva K factor nesta conexão", 0)
    }

    fun readCurve(): JSONObject {
        val expectedSessionId = try { currentSessionId() } catch (error: Exception) {
            return error(error.message ?: "USB desconectado")
        }
        val token = busy.tryAcquire()
        if (token == 0L) return error("Outra operação de calibração está em andamento")
        onBusyChanged(true)
        update("READING_AXIS", "Lendo eixo Petrol Inj", 10)
        return try {
            val axisRaw = readRawPoints(KFactorProtocol.readPetrolAxis(), "eixo Petrol Inj", expectedSessionId)
            update("READING_FACTORS", "Lendo 30 pontos K factor", 55)
            val factorsRaw = readRawPoints(KFactorProtocol.readFactors(), "curva K factor", expectedSessionId)
            val now = System.currentTimeMillis()
            val curveHash = hash(factorsRaw)
            val cache = curveJson(axisRaw, factorsRaw)
                .put("schema", "omegas-k-factor-cache-v1")
                .put("updatedAt", now)
                .put("complete", true)
                .put("sessionConfirmed", true)
                .put("sessionId", expectedSessionId)
                .put("source", "ECU_FULL_READ")
                .put("hash", curveHash)
            AtomicJsonFile.write(cacheFile, cache.toString(2), keepBackup = false)
            update("CURVE_SYNCED", "Curva K factor confirmada pela ECU", 100, cache)
            try { onCurveRead(JSONObject(cache.toString())) } catch (_: Exception) {}
            val result = JSONObject(cache.toString()).put("ok", true).put("manualOnly", true)
            // Só conta o que ficou de uma gravação interrompida; nunca regrava.
            loadPending()?.let {
                result.put("interrupted", JSONObject().put("points", it.getJSONArray("points"))
                    .put("curveChanged", curveChanged(it, factorsRaw)))
                resolvePending(factorsRaw)
            }
            result
        } catch (error: Exception) {
            update("FAILED", error.message ?: "Falha ao ler K factor", 100)
            error(error.message ?: "Falha ao ler K factor")
        } finally {
            releaseBusy(token)
        }
    }

    fun saveCurrentBackup(label: String = "Curva salva manualmente"): JSONObject {
        val curve = readCurve()
        if (!curve.optBoolean("ok", false)) return curve
        return try {
            val axisRaw = jsonIntArray(curve.optJSONArray("axisRaw"))
            val factorsRaw = jsonIntArray(curve.optJSONArray("factorsRaw"))
            require(axisRaw.size == KFactorProtocol.POINT_COUNT && factorsRaw.size == KFactorProtocol.POINT_COUNT) {
                "Curva K incompleta; backup não salvo"
            }
            val createdAt = System.currentTimeMillis()
            val curveHash = hash(factorsRaw)
            val fileName = "MANUAL-$createdAt-${curveHash.take(8)}.json"
            val backup = curveJson(axisRaw, factorsRaw)
                .put("format", "omegas-k-factor-backup-v1")
                .put("type", "MANUAL_SNAPSHOT")
                .put("label", label.trim().take(80).ifBlank { "Curva salva manualmente" })
                .put("createdAt", createdAt)
                .put("hash", curveHash)
                .put("changes", JSONArray())
            val backupFile = File(backupDir, fileName)
            AtomicJsonFile.write(backupFile, backup.toString(2), keepBackup = false)
            val verified = loadBackup(fileName)
            require(verified.getString("hash") == curveHash) { "Hash do backup salvo divergiu" }
            val publicCopy = try {
                publishManualBackup(backupFile)
            } catch (error: Exception) {
                JSONObject().put("ok", false).put("error", error.message ?: "Falha ao publicar backup")
            }
            if (!publicCopy.optBoolean("ok", false)) {
                return error("Backup interno validado, mas não foi possível salvar em Download/Omegas")
                    .put("internalSaved", true)
                    .put("fileName", fileName)
                    .put("hash", curveHash)
                    .put("publicError", publicCopy.optString("error", "Armazenamento público indisponível"))
            }
            pruneBackups()
            JSONObject()
                .put("ok", true)
                .put("fileName", fileName)
                .put("publicPath", publicCopy.optString("path", "Download/Omegas/$fileName"))
                .put("publicCopy", publicCopy)
                .put("createdAt", createdAt)
                .put("hash", curveHash)
                .put("type", "MANUAL_SNAPSHOT")
                .put("label", backup.getString("label"))
                .put("pointCount", KFactorProtocol.POINT_COUNT)
                .put("curve", curve)
        } catch (error: Exception) {
            error(error.message ?: "Falha ao salvar backup da Curva K")
        }
    }

    fun listBackups(): JSONArray {
        val rows = KFactorBackupRetention.visibleFiles(backupDir.listFiles())
            .mapNotNull { file ->
                try {
                    val backup = loadBackup(file.name)
                    JSONObject()
                        .put("fileName", file.name)
                        .put("createdAt", backup.optLong("createdAt", file.lastModified()))
                        .put("hash", backup.getString("hash"))
                        .put("type", backup.optString("type", "PRE_WRITE"))
                        .put("label", backup.optString("label", if (file.name.startsWith("MANUAL-")) "Curva salva" else "Backup automático"))
                        .put("pointCount", KFactorProtocol.POINT_COUNT)
                } catch (_: Exception) {
                    null
                }
            }
            .sortedByDescending { it.optLong("createdAt", 0L) }
        return JSONArray(rows)
    }

    fun prepareRestore(fileName: String): JSONObject {
        return try {
            val backup = loadBackup(fileName)
            val targetAxis = jsonIntArray(backup.optJSONArray("axisRaw"))
            val targetFactors = jsonIntArray(backup.optJSONArray("factorsRaw"))
            val fresh = readCurve()
            if (!fresh.optBoolean("ok", false)) return fresh
            val currentAxis = jsonIntArray(fresh.optJSONArray("axisRaw"))
            val currentFactors = jsonIntArray(fresh.optJSONArray("factorsRaw"))
            if (!currentAxis.contentEquals(targetAxis)) {
                return error("O eixo Petrol Inj. atual difere do backup; restauração bloqueada")
                    .put("geometryMismatch", true)
                    .put("fileName", fileName)
            }
            val minimumRaw = KFactorProtocol.rawFromFactor(MIN_SAFE_FACTOR)
            val points = JSONArray()
            repeat(KFactorProtocol.POINT_COUNT) { index ->
                val currentRaw = currentFactors[index]
                val targetRaw = targetFactors[index]
                if (targetRaw !in minimumRaw..KFactorProtocol.MAX_WRITE_RAW) {
                    return error("O backup contém fator fora da faixa segura no ponto ${index + 1}")
                        .put("unsafeBackup", true)
                        .put("fileName", fileName)
                }
                if (currentRaw != targetRaw) {
                    points.put(
                        JSONObject()
                            .put("index", index)
                            .put("petrolMs", KFactorProtocol.petrolMsFromAxisRaw(currentAxis[index]))
                            .put("currentRaw", currentRaw)
                            .put("targetRaw", targetRaw)
                            .put("currentFactor", KFactorProtocol.factorFromRaw(currentRaw))
                            .put("targetFactor", KFactorProtocol.factorFromRaw(targetRaw))
                            .put(
                                "deltaPercent",
                                if (currentRaw == 0) 0.0
                                else (targetRaw.toDouble() / currentRaw.toDouble() - 1.0) * 100.0,
                            ),
                    )
                }
            }
            JSONObject()
                .put("ok", true)
                .put("fileName", fileName)
                .put("createdAt", backup.optLong("createdAt", 0L))
                .put("hash", backup.getString("hash"))
                .put("type", backup.optString("type", "PRE_WRITE"))
                .put("label", backup.optString("label", "Backup Curva K"))
                .put("currentHash", hash(currentFactors))
                .put("changedPoints", points.length())
                .put("points", points)
                .put("currentCurve", fresh)
                .put("restoreUsesExistingWriter", true)
                .put("preWriteBackupRequired", false)
                .put("automaticBackup", false)
        } catch (error: Exception) {
            error(error.message ?: "Backup da Curva K inválido")
        }
    }

    fun startBatchWrite(points: JSONArray, reason: String = "Ajuste manual assistido"): JSONObject {
        if (points.length() !in 1..MAX_BATCH_POINTS) {
            return error("Selecione entre 1 e $MAX_BATCH_POINTS pontos")
        }
        val normalized = JSONArray()
        val seen = linkedSetOf<Int>()
        val minimumRaw = KFactorProtocol.rawFromFactor(MIN_SAFE_FACTOR)
        val maximumRaw = KFactorProtocol.MAX_WRITE_RAW
        repeat(points.length()) { position ->
            val point = points.optJSONObject(position) ?: return error("Ponto ${position + 1} inválido")
            val index = point.optInt("index", -1)
            val currentRaw = point.optInt("currentRaw", -1)
            val targetRaw = point.optInt("targetRaw", -1)
            if (index !in 0 until KFactorProtocol.POINT_COUNT) return error("Índice inválido: $index")
            if (currentRaw !in 0..KFactorProtocol.MAX_RAW || targetRaw !in minimumRaw..maximumRaw) {
                return error("K factor alvo deve estar entre %.2f e %.4f".format(MIN_SAFE_FACTOR, MAX_SAFE_FACTOR))
            }
            if (currentRaw == targetRaw) return error("O ponto $index não possui alteração")
            if (!seen.add(index)) return error("Ponto $index repetido")
            normalized.put(JSONObject()
                .put("index", index)
                .put("currentRaw", currentRaw)
                .put("targetRaw", targetRaw)
                .put("currentFactor", KFactorProtocol.factorFromRaw(currentRaw))
                .put("targetFactor", KFactorProtocol.factorFromRaw(targetRaw)))
        }
        val token = busy.tryAcquire()
        if (token == 0L) return error("Outra operação de calibração está em andamento")
        val expectedSessionId = try { currentSessionId() } catch (error: Exception) {
            busy.release(token)
            return error(error.message ?: "USB desconectado")
        }
        val adjustmentId = "KF-${System.currentTimeMillis()}-${UUID.randomUUID().toString().take(8)}"
        onBusyChanged(true)
        update(
            "BATCH_QUEUED",
            "Alteração manual preparada para conferência",
            0,
            JSONObject().put("adjustmentId", adjustmentId).put("points", normalized),
        )
        executor.execute { executeBatch(adjustmentId, normalized, reason, expectedSessionId, token) }
        return JSONObject()
            .put("ok", true)
            .put("started", true)
            .put("adjustmentId", adjustmentId)
            .put("points", normalized.length())
            .put("automatic", false)
            .put("humanConfirmationRequired", true)
            .put("automaticBackup", false)
    }

    fun close() = executor.shutdownNow()

    /**
     * Trava "Mapa K > 200 ⇒ Curva K ≤ 1,5": nenhum ponto SOBE acima de 1,5 com célula acima de 200. O Mapa K é
     * relido na central agora (nunca o guardado); sem leitura, recusa. Baixar é sempre permitido e não lê o mapa.
     */
    private fun requireMapAllows(unit: Mp48SerialUnit, points: JSONArray, reason: String) {
        val rises = (0 until points.length()).map { points.getJSONObject(it) }
            .any { it.getInt("targetRaw") > maxOf(AutoRefinePolicy.HIGH_MAP_CEILING_RAW, it.getInt("currentRaw")) }
        if (!rises) return
        // Frase para o motorista: o que não foi feito, o motivo e a saída.
        val notDone = when {
            reason.startsWith("Desfazer") -> "Não desfiz"
            reason.startsWith("Restaurar") -> "Não restaurei"
            else -> "Não gravei"
        }
        val maxCell = try {
            (0 until Mp48Protocol.MAP_ROWS).maxOf { row ->
                val reply = unit.transaction(Mp48Protocol.readKRow(row), "trava: Mapa K linha ${row + 1}", 800, purgeBefore = false)
                check(reply.ok && reply.status == Mp48Protocol.STATUS_ACK && reply.payload.size >= Mp48Protocol.MAP_COLUMNS)
                reply.payload.take(Mp48Protocol.MAP_COLUMNS).maxOf { it.toInt() and 0xFF }
            }
        } catch (_: Exception) {
            throw IllegalStateException("$notDone: não consegui ler o Mapa K. Confira o cabo e tente de novo.")
        }
        check(maxCell <= AutoRefinePolicy.HIGH_MAP_CELL) {
            "$notDone: o Mapa K tem valor acima de 200. Baixe o mapa primeiro."
        }
    }

    private fun executeBatch(adjustmentId: String, points: JSONArray, reason: String, expectedSessionId: Long, busyToken: Long) {
        val startedAt = System.currentTimeMillis()
        val confirmed = JSONArray()
        var initialHash = ""
        var historyPersisted = false
        var acked = false
        var sent = false
        try {
            val cache = loadCache()
            val cachedAxis = jsonIntArray(cache.optJSONArray("axisRaw"))
            val cachedFactors = jsonIntArray(cache.optJSONArray("factorsRaw"))
            if (!cache.optBoolean("complete") || !cache.optBoolean("sessionConfirmed") ||
                cache.optLong("sessionId", -1L) != expectedSessionId ||
                cachedAxis.size != KFactorProtocol.POINT_COUNT ||
                cachedFactors.size != KFactorProtocol.POINT_COUNT
            ) {
                throw IllegalStateException("Leia a curva K factor nesta conexão antes de aplicar")
            }

            val expectedAfter = serial.unit(
                reason = "escrita direta Curva K",
                expectedSessionId = expectedSessionId,
                workClass = Mp48WorkClass.MANUAL_WRITE,
                telemetryAfter = true,
                // Vez na porta: se a conferência em segundo plano anterior ainda ocupa a serial, ESPERA a vez (nunca falha por "porta ocupada");
                // a espera termina por evento (unidade anterior termina); o teto de 8 s só protege contra travamento real. A tela não bloqueia.
                waitTimeoutMs = 8_000L,
            ) { unit ->
                update("VERIFYING_CURRENT", "Lendo a curva da ECU…", 8)
                val ecuBefore = readRawPoints(unit, KFactorProtocol.readFactors(), "conferência K factor")
                if (!ecuBefore.contentEquals(cachedFactors)) {
                    throw IllegalStateException("A curva da ECU mudou. Leia novamente antes de aplicar")
                }
                val live = ecuBefore.copyOf()
                initialHash = hash(live)
                requireMapAllows(unit, points, reason)
                rememberAttempt(points, ecuBefore)

                repeat(points.length()) { pointPosition ->
                    val point = points.getJSONObject(pointPosition)
                    val index = point.getInt("index")
                    val currentRaw = point.getInt("currentRaw")
                    val targetRaw = point.getInt("targetRaw")
                    if (live[index] != currentRaw) {
                        throw IllegalStateException("Ponto $index: esperado $currentRaw, encontrado ${live[index]}")
                    }
                    val progress = 15 + (pointPosition * 65 / points.length())
                    update(
                        "WRITING_POINT",
                        KBatchVerifyCore.writingMessage(pointPosition + 1, points.length()),
                        progress,
                        JSONObject().put("adjustmentId", adjustmentId).put("index", index)
                            .put("written", pointPosition).put("total", points.length()),
                    )
                    sent = true
                    requireAck(
                        unit.transaction(
                            KFactorProtocol.writeFactor(index, targetRaw),
                            "escrita K factor[$index]",
                            900,
                            purgeBefore = false,
                        ),
                        "escrita do ponto $index",
                    )
                    live[index] = targetRaw
                    confirmed.put(writeEvent(adjustmentId, point, cachedAxis[index], reason))
                }

                live
            }

            acked = true
            setVerify(KBatchVerifyCore.Phase.CHECKING, "")
            update("BATCH_CONFIRMED", "Conferindo na central", 100,
                JSONObject().put("ok", true).put("calibrationType", "K_FACTOR").put("adjustmentId", adjustmentId)
                    .put("points", points).put("acked", true).put("readbackValid", false))

            val changed = (0 until points.length()).map { points.getJSONObject(it).getInt("index") }
            val targets = HashMap<Int, Int>()
            repeat(points.length()) { i -> val pt = points.getJSONObject(i); targets[pt.getInt("index")] = pt.getInt("targetRaw") }
            var retried = false
            var working = IntArray(0)
            while (true) {
                var bad = emptyList<Int>()
                working = serial.unit(
                    reason = "conferência em segundo plano Curva K",
                    expectedSessionId = expectedSessionId,
                    workClass = Mp48WorkClass.MANUAL_WRITE,
                    telemetryAfter = true,
                    waitTimeoutMs = 3_000L,
                ) { unit ->
                    val readback = readRawPoints(unit, KFactorProtocol.readFactors(), "conferência K factor")
                    // Só os pontos alterados precisam bater (a ECU pode mexer nos outros).
                    bad = KBatchVerifyCore.divergent(expectedAfter, readback, changed)
                    readback
                }
                val phase = KBatchVerifyCore.nextPhase(bad.size, retried)
                if (phase == KBatchVerifyCore.Phase.OK) break
                val detail = "ponto ${bad.first() + 1}"
                if (phase == KBatchVerifyCore.Phase.FAILED) {
                    throw IllegalStateException(KBatchVerifyCore.mismatchDetail(detail, false))
                }
                setVerify(KBatchVerifyCore.Phase.FIXING, KBatchVerifyCore.mismatchDetail(detail, true))
                retried = true
                val fixes = bad.toList()
                serial.unit(
                    reason = "correção autônoma Curva K",
                    expectedSessionId = expectedSessionId,
                    workClass = Mp48WorkClass.MANUAL_WRITE,
                    telemetryAfter = true,
                    waitTimeoutMs = 3_000L,
                ) { unit ->
                    fixes.forEach { index ->
                        val target = targets[index] ?: return@forEach
                        requireAck(unit.transaction(KFactorProtocol.writeFactor(index, target), "regravar K factor[$index]", 900, purgeBefore = false), "escrita do ponto $index")
                    }
                }
            }

            finishConfirmed(adjustmentId, points, confirmed, cachedAxis, working, expectedSessionId, initialHash, startedAt)
        } catch (error: Exception) {
            val cause = error.message ?: "Alteração K factor interrompida"
            val details = JSONObject().put("adjustmentId", adjustmentId).put("oldHash", initialHash).put("points", points)
            var message = cause
            var readback: IntArray? = null
            if (sent) {
                // Algum quadro de escrita saiu: só a central diz o que ficou. Relê (nunca regrava, nunca desfaz sozinho).
                update("BATCH_RECOVERING", "A gravação parou. Relendo a curva na central…", 90, JSONObject().put("adjustmentId", adjustmentId))
                readback = try {
                    readRawPoints(KFactorProtocol.readFactors(), "releitura da Curva K após falha", expectedSessionId)
                } catch (_: Exception) { null }
                // Decide pela releitura, ponto a ponto: tudo no alvo é gravação feita, mesmo com confirmação perdida.
                val landed = readback != null && (0 until points.length()).map { points.getJSONObject(it) }
                    .all { readback[it.getInt("index")] == it.getInt("targetRaw") }
                if (landed && !historyPersisted) {
                    try {
                        val axis = jsonIntArray(loadCache().optJSONArray("axisRaw"))
                        settleInterrupted(adjustmentId, points, readback, confirmed, reason, details)
                        finishConfirmed(adjustmentId, points, confirmed, axis, readback!!, expectedSessionId, initialHash, startedAt)
                        return
                    } catch (failure: Exception) {
                        log.add("ERROR", "K-FACTOR", "$adjustmentId gravado, mas o registro falhou: ${failure.message}")
                    }
                }
                readback?.let { resolvePending(it) }
                message = settleInterrupted(adjustmentId, points, readback, confirmed, reason, details)
            }
            if (!historyPersisted && confirmed.length() > 0) {
                try {
                    appendHistoryBatch(confirmed)
                    historyPersisted = true
                } catch (_: Exception) {}
            }
            val stale = loadCache()
            val axis = jsonIntArray(stale.optJSONArray("axisRaw"))
            if (readback != null && axis.size == KFactorProtocol.POINT_COUNT) {
                val fresh = curveJson(axis, readback)
                fresh.keys().forEach { key -> stale.put(key, fresh.get(key)) }
                stale.put("hash", hash(readback)).put("source", "ECU_PARTIAL_RECOVERY")
            }
            stale.put("sessionConfirmed", false)
            AtomicJsonFile.write(cacheFile, stale.toString(2), keepBackup = false)
            if (acked) setVerify(KBatchVerifyCore.Phase.FAILED, cause)
            update("BATCH_FAILED", message, 100, details.put("confirmedEvents", confirmed))
            log.add("ERROR", "K-FACTOR", "$adjustmentId interrompido: $cause")
        } finally {
            releaseBusy(busyToken)
        }
    }

    private fun writeEvent(adjustmentId: String, point: JSONObject, axisRaw: Int, reason: String): JSONObject {
        val before = point.getInt("currentRaw")
        val after = point.getInt("targetRaw")
        return JSONObject()
            .put("id", UUID.randomUUID().toString())
            .put("adjustmentId", adjustmentId)
            .put("timestamp", System.currentTimeMillis())
            .put("index", point.getInt("index"))
            .put("petrolMs", KFactorProtocol.petrolMsFromAxisRaw(axisRaw))
            .put("beforeRaw", before)
            .put("afterRaw", after)
            .put("beforeFactor", KFactorProtocol.factorFromRaw(before))
            .put("afterFactor", KFactorProtocol.factorFromRaw(after))
            .put("reason", reason.take(180))
            .put("acknowledged", true)
            .put("confirmed", false)
            .put("batchFinalized", false)
            .put("automatic", false)
    }

    /**
     * Preenche [details] com o que a releitura mostrou e devolve a frase para o motorista. Sem releitura = "não sei".
     * Ponto que gravou mas perdeu a confirmação entra no histórico como `acknowledged: false`.
     */
    private fun settleInterrupted(
        adjustmentId: String,
        points: JSONArray,
        readback: IntArray?,
        confirmed: JSONArray,
        reason: String,
        details: JSONObject,
    ): String {
        details.put("readbackKnown", readback != null).put("partial", confirmed.length() > 0)
        if (readback == null) {
            return "Não sei como ficou na central. Reconecte o cabo para eu conferir."
        }
        val wanted = (0 until points.length()).map { points.getJSONObject(it) }
        val (written, pending) = wanted.partition { readback[it.getInt("index")] == it.getInt("targetRaw") }
        val changed = wanted.any { readback[it.getInt("index")] != it.getInt("currentRaw") }
        val acked = (0 until confirmed.length()).map { confirmed.getJSONObject(it).getInt("index") }.toSet()
        val axis = jsonIntArray(loadCache().optJSONArray("axisRaw"))
        written.filter { it.getInt("index") !in acked }.forEach {
            confirmed.put(writeEvent(adjustmentId, it, axis[it.getInt("index")], reason).put("acknowledged", false))
        }
        details.put("written", JSONArray(written.map { it.getInt("index") }))
            .put("pending", JSONArray(pending.map { it.getInt("index") }))
            .put("partial", changed && pending.isNotEmpty())
        return when {
            !changed -> "A gravação falhou. A central continua como antes."
            pending.isEmpty() -> "Os valores novos estão na central, mas não consegui registrar a gravação."
            else -> "Gravei só uma parte: ${written.size} de ${wanted.size}. Veja o que ficou na central."
        }
    }

    private fun finishConfirmed(
        adjustmentId: String,
        points: JSONArray,
        confirmed: JSONArray,
        axisRaw: IntArray,
        working: IntArray,
        expectedSessionId: Long,
        initialHash: String,
        startedAt: Long,
    ) {
        val finalHash = hash(working)
        repeat(confirmed.length()) { index ->
            confirmed.getJSONObject(index)
                .put("confirmed", true)
                .put("batchFinalized", true)
                .put("finalCurveHash", finalHash)
        }
        appendHistoryBatch(confirmed)
        resolvePending(working)

        val now = System.currentTimeMillis()
        val finalCache = curveJson(axisRaw, working)
            .put("schema", "omegas-k-factor-cache-v1")
            .put("updatedAt", now)
            .put("complete", true)
            .put("sessionConfirmed", true)
            .put("sessionId", expectedSessionId)
            .put("source", "ECU_BATCH_VERIFIED")
            .put("hash", finalHash)
        AtomicJsonFile.write(cacheFile, finalCache.toString(2), keepBackup = false)
        val payload = JSONObject()
            .put("ok", true)
            .put("calibrationType", "K_FACTOR")
            .put("adjustmentId", adjustmentId)
            .put("oldHash", initialHash)
            .put("newHash", finalHash)
            .put("points", points)
            .put("confirmedEvents", confirmed)
            .put("curve", finalCache)
            .put("elapsedMs", System.currentTimeMillis() - startedAt)
            .put("automatic", false)
            .put("humanConfirmed", true)
            .put("readbackValid", true)
            .put("automaticBackup", false)
            .put("confirmedAt", now)
        try { onConfirmedBatch(payload) } catch (error: Exception) {
            log.add("WARN", "K-FACTOR", "Curva confirmada; notificação falhou: ${error.message}")
        }
        setVerify(KBatchVerifyCore.Phase.OK, "")
        update("BATCH_CONFIRMED", "Gravado", 100, payload.put("acked", true))
        log.add("INFO", "K-FACTOR", "$adjustmentId confirmado • ${points.length()} pontos")
    }

    /** Arquivo fora do formato vale como ausente: nunca trava a leitura da curva. */
    private fun loadPending(): JSONObject? = try {
        if (!pendingFile.isFile) null else JSONObject(pendingFile.readText(Charsets.UTF_8)).takeIf { saved ->
            val curve = saved.getJSONArray("curve")
            val points = saved.getJSONArray("points")
            (0 until curve.length()).map { curve.getInt(it) }.size == KFactorProtocol.POINT_COUNT &&
                (0 until points.length()).map { points.getJSONObject(it) }.all {
                    it.getInt("index") in 0 until KFactorProtocol.POINT_COUNT && it.getInt("currentRaw") > 0 && it.getInt("targetRaw") > 0
                }
        }
    } catch (_: Exception) { null }

    private fun attempted(saved: JSONObject): List<JSONObject> =
        saved.getJSONArray("points").let { list -> (0 until list.length()).map { list.getJSONObject(it) } }

    /**
     * A leitura não é mais a curva daquela gravação (outra central, ou mudou depois)? Vale um ponto diferente FORA do lote.
     * Lote com os 30 pontos não tem "fora": aí vale um valor que não é nem o antes nem o alvo.
     */
    private fun curveChanged(saved: JSONObject, readback: IntArray): Boolean {
        val batch = attempted(saved).associateBy { it.getInt("index") }
        val curve = saved.getJSONArray("curve")
        return readback.indices.any { index ->
            val point = batch[index]
            if (point == null) readback[index] != curve.getInt(index)
            else batch.size == readback.size && readback[index] != point.getInt("currentRaw") && readback[index] != point.getInt("targetRaw")
        }
    }

    /**
     * Guarda {antes, alvo} e a curva inteira de antes, antes do primeiro quadro, para o aviso sobreviver ao fechamento do app.
     * Sem arquivo, não grava. Um lote que só devolve pontos ao "antes" guardado (Desfazer) mantém o arquivo original.
     */
    private fun rememberAttempt(points: JSONArray, ecuBefore: IntArray) {
        val old = loadPending()?.takeIf { !curveChanged(it, ecuBefore) }
        val before = old?.let { saved -> attempted(saved).associate { it.getInt("index") to it.getInt("currentRaw") } }
        val undo = before != null && (0 until points.length()).map { points.getJSONObject(it) }
            .all { before[it.getInt("index")] == it.getInt("targetRaw") }
        if (undo) return
        try {
            val curve = JSONArray().also { list -> ecuBefore.forEach { list.put(it) } }
            AtomicJsonFile.write(pendingFile, JSONObject().put("points", points).put("curve", curve).toString(), keepBackup = false)
        } catch (_: Exception) {
            throw IllegalStateException("Não consegui guardar o que ia ser gravado. Nada foi enviado.")
        }
    }

    /** Na mesma curva, tudo no "antes" ou tudo no alvo: não há mais o que avisar. */
    private fun resolvePending(readback: IntArray) {
        val saved = loadPending()?.takeIf { !curveChanged(it, readback) } ?: return
        val points = attempted(saved)
        if (points.all { readback[it.getInt("index")] == it.getInt("currentRaw") } ||
            points.all { readback[it.getInt("index")] == it.getInt("targetRaw") }
        ) pendingFile.delete()
    }

    /** Só a operação dona do "ocupado" o libera; liberar de novo (ou com o token de outra) não faz nada. */
    private fun releaseBusy(token: Long) {
        if (!busy.release(token)) return
        synchronized(statusLock) { status.put("busy", busy.isBusy()) }
        onBusyChanged(false)
    }

    private fun readRawPoints(request: ByteArray, reason: String, expectedSessionId: Long): IntArray {
        val reply = transaction(request, reason, 900, expectedSessionId)
        return decodeRawPoints(reply, reason)
    }

    private fun readRawPoints(unit: Mp48SerialUnit, request: ByteArray, reason: String): IntArray =
        decodeRawPoints(
            unit.transaction(request, reason, 900, purgeBefore = false),
            reason,
        )

    private fun decodeRawPoints(reply: UsbProtocolReply, reason: String): IntArray {
        if (!reply.ok) throw IllegalStateException(reply.error.ifBlank { "ECU não confirmou $reason" })
        if (reply.status != Mp48Protocol.STATUS_ACK) {
            throw IllegalStateException("Resposta inesperada 0x%02X em $reason".format(reply.status))
        }
        return KFactorProtocol.decodeRawPoints(reply.payload)
    }

    private fun transaction(
        request: ByteArray,
        reason: String,
        timeoutMs: Int,
        expectedSessionId: Long,
        workClass: Mp48WorkClass = Mp48WorkClass.READ_ONLY,
        telemetryAfter: Boolean = true,
    ): UsbProtocolReply {
        if (!serial.isConnected()) throw IllegalStateException("USB desconectado")
        return serial.transaction(
            request = request,
            reason = reason,
            timeoutMs = timeoutMs,
            purgeBefore = false,
            expectedSessionId = expectedSessionId,
            workClass = workClass,
            telemetryAfter = telemetryAfter,
        )
    }

    private fun currentSessionId(): Long = serial.currentSessionId().takeIf { serial.isConnected() && it > 0L }
        ?: throw IllegalStateException("USB desconectado")

    private fun requireAck(reply: UsbProtocolReply, action: String) {
        if (!reply.ok || reply.status != Mp48Protocol.STATUS_ACK) {
            throw IllegalStateException(reply.error.ifBlank { "ACK inválido em $action" })
        }
    }

    private fun curveJson(axisRaw: IntArray, factorsRaw: IntArray): JSONObject {
        val points = JSONArray()
        repeat(KFactorProtocol.POINT_COUNT) { index ->
            points.put(JSONObject()
                .put("index", index)
                .put("petrolAxisRaw", axisRaw[index])
                .put("petrolMs", KFactorProtocol.petrolMsFromAxisRaw(axisRaw[index]))
                .put("factorRaw", factorsRaw[index])
                .put("factor", KFactorProtocol.factorFromRaw(factorsRaw[index])))
        }
        return JSONObject()
            .put("axisRaw", JSONArray(axisRaw.toList()))
            .put("factorsRaw", JSONArray(factorsRaw.toList()))
            .put("points", points)
            .put("pointCount", KFactorProtocol.POINT_COUNT)
            .put("factorEncoding", "Q14")
            .put("axisEncoding", "raw/512 ms")
            .put("minimumFactor", MIN_SAFE_FACTOR)
            .put("maximumFactor", MAX_SAFE_FACTOR)
            .put("automatic", false)
    }

    private fun loadBackup(fileName: String): JSONObject {
        require(fileName.isNotBlank() && File(fileName).name == fileName && !fileName.contains("..")) {
            "Nome de backup inválido"
        }
        val file = File(backupDir, fileName)
        require(file.isFile) { "Backup da Curva K não encontrado" }
        val backup = JSONObject(file.readText(Charsets.UTF_8))
        require(backup.optString("format") == "omegas-k-factor-backup-v1") { "Formato de backup inválido" }
        val axisRaw = jsonIntArray(backup.optJSONArray("axisRaw"))
        val factorsRaw = jsonIntArray(backup.optJSONArray("factorsRaw"))
        require(axisRaw.size == KFactorProtocol.POINT_COUNT && factorsRaw.size == KFactorProtocol.POINT_COUNT) {
            "Backup da Curva K incompleto"
        }
        val expectedHash = backup.optString("hash")
        require(expectedHash.isNotBlank() && expectedHash == hash(factorsRaw)) { "Hash do backup da Curva K inválido" }
        return backup
    }

    private fun pruneBackups() {
        KFactorBackupRetention.pruneAutomatic(backupDir)
    }

    private fun loadCache(): JSONObject = try {
        if (cacheFile.isFile) JSONObject(cacheFile.readText(Charsets.UTF_8)) else JSONObject()
    } catch (_: Exception) { JSONObject() }

    private fun loadHistory(): JSONArray = try {
        if (historyFile.isFile) JSONArray(historyFile.readText(Charsets.UTF_8)) else JSONArray()
    } catch (_: Exception) { JSONArray() }

    private fun appendHistoryBatch(items: JSONArray) {
        if (items.length() == 0) return
        val history = loadHistory()
        repeat(items.length()) { index ->
            history.put(JSONObject(items.getJSONObject(index).toString()))
        }
        val trimmed = JSONArray()
        val start = (history.length() - 2_000).coerceAtLeast(0)
        for (index in start until history.length()) trimmed.put(history.get(index))
        AtomicJsonFile.write(historyFile, trimmed.toString(2), keepBackup = false)
    }

    private fun jsonIntArray(source: JSONArray?): IntArray {
        if (source == null) return IntArray(0)
        return IntArray(source.length()) { source.optInt(it, -1) }
    }

    private fun hash(values: IntArray): String {
        val canonical = values.joinToString(",")
        return MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    private fun formatFactor(raw: Int): String = "%.3f".format(KFactorProtocol.factorFromRaw(raw))

    private fun error(message: String): JSONObject = JSONObject().put("ok", false).put("error", message)

    private fun update(state: String, message: String, progress: Int, details: JSONObject = JSONObject()) {
        synchronized(statusLock) {
            status = JSONObject()
                .put("state", state)
                .put("busy", busy.isBusy())
                .put("message", message)
                .put("progress", progress.coerceIn(0, 100))
                .put("updatedAt", System.currentTimeMillis())
                .put("details", details)
                .put("automatic", false)
        }
    }
}
