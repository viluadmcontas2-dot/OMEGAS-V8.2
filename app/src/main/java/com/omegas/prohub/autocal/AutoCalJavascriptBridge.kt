package com.omegas.prohub.autocal

import android.webkit.JavascriptInterface
import com.omegas.prohub.MainActivity
import com.omegas.prohub.calibration.CalibrationWriteSafetyPolicy
import com.omegas.prohub.ecu.Mp48WorkClass
import com.omegas.prohub.service.TelemetryForegroundService
import org.json.JSONObject
import java.io.File

/**
 * Bridge de paridade host-side AutoCal com o ProgBase.
 *
 * A ECU continua sendo a autoridade do AutoMatch automático. O bridge apenas
 * reproduz operações host-side comprovadas do ProgBase; inteligência adicional
 * do OMEGAS não substitui comandos/estados nativos. Projeção, leitura manual e monitor nativo permanecem separados. As ações nativas
 * ficam numa superfície separada: são preparadas, revisadas no OMEGAS e então
 * executadas diretamente pelo manager canônico com ACK/readback.
 */
class AutoCalJavascriptBridge(activity: MainActivity) {
    private val activityRef = java.lang.ref.WeakReference(activity)
    private val managerLock = Any()
    private var managerService: TelemetryForegroundService? = null
    private var manager: AutoCalSnapshotManager? = null
    private var nativeActions: AutoCalNativeActionManager? = null

    @JavascriptInterface
    fun getStatus(): String = currentManager()?.statusJson()?.toString() ?: unavailable()

    @JavascriptInterface
    fun getSnapshot(): String = currentManager()?.latestSnapshotJson()?.toString() ?: unavailable()

    @JavascriptInterface
    fun getNativeMonitorStatus(): String = activityRef.get()?.serviceOrNull()?.nativeAutoCalStatusJson() ?: unavailable()

    @JavascriptInterface
    fun getNativeMonitorSnapshot(): String = activityRef.get()?.serviceOrNull()?.nativeAutoCalSnapshotJson() ?: unavailable()

    @JavascriptInterface
    fun getUiProjection(): String = try {
        val activity = activityRef.get() ?: throw IllegalStateException("Tela indisponível")
        val service = activity.serviceOrNull() ?: throw IllegalStateException("Serviço indisponível")
        val manual = currentManager()
        // O status do monitor embute a mesma leitura que já vai como nativeSnapshot: a cópia extra saía a cada 1 s
        // pela ponte (a leitura viajava 3 vezes no pacote). A projeção não usa essa cópia.
        val nativeStatus = JSONObject(service.nativeAutoCalStatusJson()).apply { remove("latestSnapshot") }
        val nativeSnapshot = JSONObject(service.nativeAutoCalSnapshotJson())
        val manualStatus = manual?.statusJson() ?: JSONObject()
        val manualSnapshot = manual?.latestSnapshotJson() ?: JSONObject().put("available", false)
        AutoCalUiProjection.project(
            nativeStatus = nativeStatus,
            nativeSnapshot = nativeSnapshot,
            manualStatus = manualStatus,
            manualSnapshot = manualSnapshot,
        ).toString()
    } catch (error: Exception) {
        localFailure(error.message ?: "Projeção AutoCal indisponível")
    }

    @JavascriptInterface
    fun getSessionLedgerStatus(): String = activityRef.get()?.serviceOrNull()?.sessionRecorderStatusJson() ?: unavailable()

    @JavascriptInterface
    fun listAutoCalSessions(): String = activityRef.get()?.serviceOrNull()?.sessionRecorderListJson() ?: "[]"

    @JavascriptInterface
    fun exportAutoCalSession(sessionId: String) {
        activityRef.get()?.exportSession(sessionId)
    }

    @JavascriptInterface
    fun startRead(): String = currentManager()?.startRead()?.toString() ?: unavailable()

    @JavascriptInterface
    fun cancelRead(): String = currentManager()?.cancel()?.toString() ?: unavailable()

    @JavascriptInterface
    fun getNativeActionStatus(): String =
        currentNativeManager()?.statusJson()?.toString() ?: unavailable()

    @JavascriptInterface
    fun prepareNativeAction(action: String): String {
        val requested = action.trim().uppercase()
        if (requested == "NEUTRALIZE_LIVE_K") {
            return localFailure("NEUTRALIZE_LIVE_K foi removido: use RESET_K_FACTOR, que executa o Reset K provado do ProgBase em MUL_ACT")
        }

        val parsed = try {
            AutoCalNativeActionManager.Action.valueOf(requested)
        } catch (_: Exception) {
            return localFailure("Ação nativa inválida")
        }
        if (parsed.operationalToggle) {
            return localFailure("Iniciar/Pausar usa a ação operacional de um toque")
        }
        if (parsed !in setOf(
                AutoCalNativeActionManager.Action.RESET_PETROL,
                AutoCalNativeActionManager.Action.RESET_GAS,
                AutoCalNativeActionManager.Action.RESET_ALL,
                AutoCalNativeActionManager.Action.RESET_K_FACTOR,
                AutoCalNativeActionManager.Action.MANUAL_AUTOMATCH,
                AutoCalNativeActionManager.Action.FINISH_AUTOCAL,
                AutoCalNativeActionManager.Action.FINISH_AUTOMATCH,
                AutoCalNativeActionManager.Action.DELETE_POINT,
            )
        ) {
            return localFailure("Ação destrutiva não suportada")
        }
        return currentNativeManager()?.prepare(parsed.name)?.toString() ?: unavailable()
    }

    @JavascriptInterface
    fun preparePointDelete(fuel: String, index: Int): String =
        currentNativeManager()?.preparePointDelete(fuel, index)?.toString() ?: unavailable()

    @JavascriptInterface
    fun preparePointDeleteBatch(targetsJson: String): String = try {
        val array = org.json.JSONArray(targetsJson)
        val targets = buildList {
            repeat(array.length()) { index ->
                val item = array.optJSONObject(index)
                    ?: throw IllegalArgumentException("Seleção de ponto inválida")
                add(
                    com.omegas.prohub.ecu.AutoCalPointDeleteProtocol.Target(
                        fuel = com.omegas.prohub.ecu.AutoCalPointDeleteProtocol.Fuel.parse(item.optString("fuel")),
                        index = item.getInt("index"),
                    ),
                )
            }
        }
        currentNativeManager()?.preparePointDeletes(targets)?.toString() ?: unavailable()
    } catch (error: Exception) {
        localFailure(error.message ?: "Seleção de pontos inválida")
    }

    @JavascriptInterface
    fun setAcquisitionEnabled(enabled: Boolean): String {
        val actionManager = currentNativeManager() ?: return unavailable()
        val action = if (enabled) {
            AutoCalNativeActionManager.Action.ENABLE_AUTO_CAL
        } else {
            AutoCalNativeActionManager.Action.DISABLE_AUTO_CAL
        }
        val prepared = actionManager.prepare(action.name)
        if (!prepared.optBoolean("ok", false) || !prepared.optBoolean("prepared", false)) {
            return prepared.toString()
        }
        if (prepared.optBoolean("requiresCriticalConfirmation", true)) {
            actionManager.clearPreparation()
            return localFailure("Ação operacional foi classificada incorretamente como crítica")
        }
        return actionManager.execute(prepared.getString("preparationId"))
            .put("operationalOneTouch", true)
            .put("requestedEnabled", enabled)
            .toString()
    }

    /**
     * Executa após a revisão crítica dentro do OMEGAS. Os interlocks, ACK e
     * readback continuam no manager canônico.
     */
    @JavascriptInterface
    fun executeNativeAction(preparationId: String): String {
        val actionManager = currentNativeManager() ?: return unavailable()
        val preparedStatus = actionManager.statusJson()
        if (preparedStatus.optString("state") != "PREPARED" ||
            preparedStatus.optString("preparationId") != preparationId
        ) {
            return localFailure("A preparação não corresponde à ação revisada")
        }
        val actionName = preparedStatus.optString("action")
        val action = try {
            AutoCalNativeActionManager.Action.valueOf(actionName)
        } catch (_: Exception) {
            return localFailure("Ação nativa inválida")
        }
        if (action.operationalToggle) {
            actionManager.clearPreparation()
            return localFailure("Iniciar/Pausar não usa revisão crítica; use a ação operacional de um toque")
        }
        if (action !in setOf(
                AutoCalNativeActionManager.Action.RESET_PETROL,
                AutoCalNativeActionManager.Action.RESET_GAS,
                AutoCalNativeActionManager.Action.RESET_ALL,
                AutoCalNativeActionManager.Action.RESET_K_FACTOR,
                AutoCalNativeActionManager.Action.MANUAL_AUTOMATCH,
                AutoCalNativeActionManager.Action.FINISH_AUTOCAL,
                AutoCalNativeActionManager.Action.FINISH_AUTOMATCH,
                AutoCalNativeActionManager.Action.DELETE_POINT,
            )
        ) {
            actionManager.clearPreparation()
            return localFailure("Ação destrutiva não suportada")
        }

        val result = actionManager.execute(preparationId)
        if (!result.optBoolean("ok", false)) actionManager.clearPreparation()
        else if (action != AutoCalNativeActionManager.Action.FINISH_AUTOCAL && action != AutoCalNativeActionManager.Action.FINISH_AUTOMATCH &&
            action != AutoCalNativeActionManager.Action.RESET_K_FACTOR) {
            activityRef.get()?.serviceOrNull()?.refinementAutopilot?.noteAcquisitionRestart()
        }
        return result
            .put("confirmationPending", false)
            .put("nativeAndroidConfirmation", false)
            .put("writesStarted", result.optBoolean("ok", false))
            .put("automatic", false)
            .put("manualOnly", true)
            .toString()
    }

    @JavascriptInterface
    fun clearNativeActionPreparation(): String =
        currentNativeManager()?.clearPreparation()?.toString() ?: unavailable()

    /** Sonda de escrita única nos pontos do GNV (aba Ferramentas, toque duplo do dono). Uma escrita, restaura o original. */
    @JavascriptInterface
    fun startBufferWriteProbe(): String =
        activityRef.get()?.serviceOrNull()?.startBufferWriteProbe() ?: unavailable()

    /** Modo do Refino automático depois do AutoMatch (D1): OFF, SHADOW (padrão) ou ON. */
    @JavascriptInterface
    fun getAutoRefineMode(): String = activityRef.get()?.serviceOrNull()?.autoRefineModeName() ?: "SHADOW"

    @JavascriptInterface
    fun setAutoRefineMode(mode: String): String =
        activityRef.get()?.serviceOrNull()?.setAutoRefineModeName(mode) ?: unavailable()

    /** Ferramentas > Avançado: parâmetros lidos na sessão (só leitura). Não lido = `read:false`, a tela mostra "—". */
    @JavascriptInterface
    fun getAdvancedParams(): String = activityRef.get()?.serviceOrNull()?.advancedParamsJson() ?: unavailable()

    /** Volta à gasolina por pressão baixa: o toque do dono é a ordem. UMA chamada: ler → gravar → reler; o resultado vem em getVoltaGasolinaStatus. */
    @JavascriptInterface
    fun applyVoltaGasolina(json: String): String =
        activityRef.get()?.serviceOrNull()?.applyVoltaGasolina(json) ?: unavailable()

    /** Lê tempo de volta e tabela de pressão da central. Nunca escreve. */
    @JavascriptInterface
    fun readVoltaGasolina(): String = activityRef.get()?.serviceOrNull()?.readVoltaGasolina() ?: unavailable()

    @JavascriptInterface
    fun getVoltaGasolinaStatus(): String = activityRef.get()?.serviceOrNull()?.voltaGasolinaStatusJson() ?: unavailable()

    /** Preferências do AutoCal (botão Preferências): lê `{"ids":[...]}`. Nunca escreve; não lido = null, a tela mostra "—". */
    @JavascriptInterface
    fun readAutoCalPreference(json: String): String =
        activityRef.get()?.serviceOrNull()?.readAutoCalPreference(json) ?: unavailable()

    /** Preferências do AutoCal: `{"id","raw"}` por toque do dono. Ler → gravar → ACK → reler; "Gravado" só com releitura igual. */
    @JavascriptInterface
    fun applyAutoCalPreference(json: String): String =
        activityRef.get()?.serviceOrNull()?.applyAutoCalPreference(json) ?: unavailable()

    /** Anti-apagão (bit 0x20 de FLAG_CONF3): o toque do dono é a ordem. UMA chamada: ler → gravar → reler; o resultado vem em getAntiStalloFlagStatus. */
    @JavascriptInterface
    fun applyAntiStalloFlag(enable: Boolean): String =
        activityRef.get()?.serviceOrNull()?.applyAntiStalloFlag(enable) ?: unavailable()

    /** Anti-apagão, os 5 números: o toque em − / + é a ordem. UMA chamada: ler → gravar → reler; o resultado vem em getAntiStalloValuesStatus. */
    @JavascriptInterface
    fun applyAntiStalloValues(changesJson: String): String =
        activityRef.get()?.serviceOrNull()?.applyAntiStalloValues(changesJson) ?: unavailable()

    /** Anti-apagão (bit 0x20 de FLAG_CONF3): 1º toque. Lê a ECU e monta a prévia; NÃO grava. */
    @JavascriptInterface
    fun prepareAntiStalloFlag(enable: Boolean): String =
        activityRef.get()?.serviceOrNull()?.prepareAntiStalloFlag(enable) ?: unavailable()

    /** 2º toque (confirmação do dono): só grava com o token da prévia; ACK + leitura de volta. */
    @JavascriptInterface
    fun confirmAntiStalloFlag(token: String): String =
        activityRef.get()?.serviceOrNull()?.confirmAntiStalloFlag(token) ?: unavailable()

    @JavascriptInterface
    fun cancelAntiStalloFlag(): String = activityRef.get()?.serviceOrNull()?.cancelAntiStalloFlag() ?: unavailable()

    @JavascriptInterface
    fun getAntiStalloFlagStatus(): String = activityRef.get()?.serviceOrNull()?.antiStalloFlagStatusJson() ?: unavailable()

    /** Leitura direta de ANTI_STALLO quando o snapshot geral não chegou. Nunca escreve. */
    @JavascriptInterface
    fun readAntiStalloValues(): String =
        activityRef.get()?.serviceOrNull()?.readAntiStalloValues() ?: unavailable()

    /** Anti-apagão, os 5 números: 1º toque. `changesJson` = {"índice": valor}. Valida a faixa, lê o módulo e monta a prévia; NÃO grava. */
    @JavascriptInterface
    fun prepareAntiStalloValues(changesJson: String): String =
        activityRef.get()?.serviceOrNull()?.prepareAntiStalloValues(changesJson) ?: unavailable()

    /** 2º toque (confirmação do dono): só grava com o token da prévia; ACK + leitura de volta. */
    @JavascriptInterface
    fun confirmAntiStalloValues(token: String): String =
        activityRef.get()?.serviceOrNull()?.confirmAntiStalloValues(token) ?: unavailable()

    @JavascriptInterface
    fun cancelAntiStalloValues(): String = activityRef.get()?.serviceOrNull()?.cancelAntiStalloValues() ?: unavailable()

    @JavascriptInterface
    fun getAntiStalloValuesStatus(): String = activityRef.get()?.serviceOrNull()?.antiStalloValuesStatusJson() ?: unavailable()

    /** Mapa K, 12 bins de RPM (GIRI_PER_K): leitura direta. Nunca escreve. */
    @JavascriptInterface
    fun readKRpmBins(): String = activityRef.get()?.serviceOrNull()?.readKRpmBins() ?: unavailable()

    /** 1º toque: {"índice": rpm}. Valida o vetor inteiro (crescente, folga de 100 rpm), lê a central e monta a prévia; NÃO grava. */
    @JavascriptInterface
    fun prepareKRpmBins(changesJson: String): String =
        activityRef.get()?.serviceOrNull()?.prepareKRpmBins(changesJson) ?: unavailable()

    /** 2º toque do dono: só grava com o token da prévia; um 14 3D 00 por bin mudado, ACK + leitura de volta. */
    @JavascriptInterface
    fun confirmKRpmBins(token: String): String = activityRef.get()?.serviceOrNull()?.confirmKRpmBins(token) ?: unavailable()

    @JavascriptInterface
    fun cancelKRpmBins(): String = activityRef.get()?.serviceOrNull()?.cancelKRpmBins() ?: unavailable()

    @JavascriptInterface
    fun getKRpmBinsStatus(): String = activityRef.get()?.serviceOrNull()?.kRpmBinsStatusJson() ?: unavailable()

    @JavascriptInterface
    fun getBufferWriteProbeStatus(): String =
        activityRef.get()?.serviceOrNull()?.bufferWriteProbeStatusJson() ?: unavailable()

    @JavascriptInterface
    fun getIdentity(): String = JSONObject()
        .put("feature", "Auto Calibration nativa — V8.2")
        .put("nativeFirmwareExact", false)
        .put("nativeProtocolEvidenceExact", true)
        .put("readOnly", false)
        .put("readOnlyScope", "STATUS_AND_SNAPSHOT_ONLY")
        .put("localDraft", false)
        .put("nativeActionsManual", true)
        .put("nativeActionsMutateEcu", true)
        .put("nativeAndroidConfirmation", false)
        .put("appAutomaticWrite", false)
        .put("nativeAutoMatchInsideEcu", true)
        .put("manualAutoMatchExposed", true)
        .put("obdIndependent", true)
        .toString()

    /**
     * Equivalência Refinada (o "cérebro" do refino): a última análise que o serviço calculou para a proposta.
     * A ponte não recalcula nem alinha nada (antes rodava o motor a cada 2 s com a aba aberta, sem uso).
     */
    @JavascriptInterface
    fun getRefinedAnalysis(): String = try {
        val service = activityRef.get()?.serviceOrNull() ?: throw IllegalStateException("Serviço indisponível")
        service.refinement.lastAnalysis().toString()
    } catch (error: Exception) {
        localFailure(error.message ?: "Equivalência refinada indisponível")
    }

    /** Pontos próprios + diário + piloto, para a aba Refino. Só leitura. */
    @JavascriptInterface
    fun getEquivalence(): String = try {
        val service = activityRef.get()?.serviceOrNull() ?: throw IllegalStateException("Serviço indisponível")
        service.equivalence.index()
            .put("denseBands", service.equivalence.denseBandsJson())
            .put("typicalBands", service.equivalence.typicalBandsJson())
            .put("nextStep", service.equivalence.nextStep())
            .put("refinement", service.refinementJournal.json())
            .put("restorePoints", service.refinementJournal.restorePoints())
            .put("autopilot", service.refinementAutopilot.json())
            .put("stalls", service.stallWatch.json())
            // Sugestão do Mapa K: memorizada por revisão do ledger e só com o mapa lido nesta sessão; falha vira null
            // sem derrubar a Equivalência inteira.
            .put("mapSuggestion", service.mapSuggestionJson())
            .toString()
    } catch (error: Exception) {
        localFailure(error.message ?: "Equivalência indisponível")
    }

    /**
     * Só a sugestão do Mapa K (redesenho da rota Mapa K a cada amostra de status): memorizada no serviço por revisão do
     * ledger + sessão + arquivo do mapa; não recalcula índice nem bandas. Falha vira null.
     */
    @JavascriptInterface
    fun getMapSuggestion(): String = try {
        val service = activityRef.get()?.serviceOrNull() ?: throw IllegalStateException("Serviço indisponível")
        service.mapSuggestionJson().toString()
    } catch (_: Exception) {
        "null"
    }

    /** Só a fase do piloto (Agora e Sugestões a cada 2–3 s): não recalcula pares nem bandas. */
    @JavascriptInterface
    fun getRefinementPhase(): String = try {
        val service = activityRef.get()?.serviceOrNull() ?: throw IllegalStateException("Serviço indisponível")
        JSONObject().put("ok", true).put("autopilot", service.refinementAutopilot.json()).toString()
    } catch (error: Exception) {
        localFailure(error.message ?: "Refino indisponível")
    }

    /** "Refinar por minha conta": libera as gravações do Refino com a ECU no automático (decisão do dono). */
    @JavascriptInterface
    fun setRefinementManual(enabled: Boolean): String = try {
        val service = activityRef.get()?.serviceOrNull() ?: throw IllegalStateException("Serviço indisponível")
        service.refinementAutopilot.setManual(enabled)
        JSONObject().put("ok", true).put("autopilot", service.refinementAutopilot.json()).toString()
    } catch (error: Exception) {
        localFailure(error.message ?: "Refino indisponível")
    }

    /** Só os engasgos/apagões do GNV (aba Refino local, a cada 2–3 s): não recalcula pares nem bandas. */
    @JavascriptInterface
    fun getStalls(): String = try {
        val service = activityRef.get()?.serviceOrNull() ?: throw IllegalStateException("Serviço indisponível")
        JSONObject().put("ok", true).put("stalls", service.stallWatch.json()).toString()
    } catch (error: Exception) {
        localFailure(error.message ?: "Engasgos indisponíveis")
    }

    /** Inteligência GNV em tempo real (Bloco 1 — 8.3.2). Somente leitura, nunca grava na central. */
    @JavascriptInterface
    fun getGnvRealtimeIntelligence(): String = try {
        val service = activityRef.get()?.serviceOrNull() ?: throw IllegalStateException("Serviço indisponível")
        service.diagnostico.realtimeIntelligenceJson().toString()
    } catch (error: Exception) {
        localFailure(error.message ?: "Inteligência GNV indisponível")
    }

    fun destroy() {
        synchronized(managerLock) {
            manager?.close()
            nativeActions?.clearPreparation()
            nativeActions?.close()
            manager = null
            nativeActions = null
            managerService = null
        }
    }

    private fun currentManager(): AutoCalSnapshotManager? {
        val activity = activityRef.get() ?: return null
        val service = activity.serviceOrNull() ?: return null
        synchronized(managerLock) {
            bindService(service)
            if (manager == null) {
                val serial = service.runtime.serialScheduler()
                manager = AutoCalSnapshotManager(
                    isConnected = serial::isConnected,
                    currentSessionId = serial::currentSessionId,
                    otherCalibrationBusy = {
                        service.kWriter.isBusy() || service.kFactor.isBusy() || nativeActions?.isBusy() == true
                    },
                    transaction = { request, reason, timeoutMs, expectedSessionId ->
                        serial.transaction(
                            request = request,
                            reason = reason,
                            timeoutMs = timeoutMs,
                            purgeBefore = true,
                            expectedSessionId = expectedSessionId,
                            workClass = Mp48WorkClass.READ_ONLY,
                        )
                    },
                    onStateChanged = activity::refreshWebUi,
                    onSnapshotReady = { snapshot ->
                        service.runtime.importNativeAutoCalSnapshot(snapshot)
                        service.sessionRecorder.record("autocal_manual_snapshot", "autocal", snapshot, force = true)
                    },
                )
            }
            manager?.onUsbSessionChanged(service.usb.connectionSessionId)
            return manager
        }
    }

    private fun currentNativeManager(): AutoCalNativeActionManager? {
        val activity = activityRef.get() ?: return null
        val service = activity.serviceOrNull() ?: return null
        synchronized(managerLock) {
            bindService(service)
            if (nativeActions == null) {
                val serial = service.runtime.serialScheduler()
                nativeActions = AutoCalNativeActionManager(
                    receiptFile = File(service.paths.runtimeRoot, "autocal_native_receipts.json"),
                    isConnected = serial::isConnected,
                    currentSessionId = serial::currentSessionId,
                    otherCalibrationBusy = {
                        service.kWriter.isBusy() || service.kFactor.isBusy() || manager?.isBusy() == true
                    },
                    unsafeMutationReason = {
                        CalibrationWriteSafetyPolicy.unsafeReason(service.status())
                    },
                    transaction = { request, reason, timeoutMs, expectedSessionId ->
                        val workClass = when (request.firstOrNull()?.toInt()?.and(0xFF)) {
                            0x09, 0x29, 0x0A -> Mp48WorkClass.READ_ONLY
                            else -> Mp48WorkClass.MANUAL_WRITE
                        }
                        serial.transaction(
                            request = request,
                            reason = reason,
                            timeoutMs = timeoutMs,
                            purgeBefore = true,
                            expectedSessionId = expectedSessionId,
                            workClass = workClass,
                        )
                    },
                    onConfirmed = { receipt ->
                        service.sessionRecorder.record("autocal_native_action", "autocal", receipt, force = true)
                        service.nativeAutoCal.onManualActionConfirmed(receipt)
                    },
                    onStateChanged = activity::refreshWebUi,
                )
            }
            return nativeActions
        }
    }

    private fun bindService(service: TelemetryForegroundService) {
        if (managerService !== service) {
            manager?.close()
            nativeActions?.clearPreparation()
            nativeActions?.close()
            manager = null
            nativeActions = null
            managerService = service
            return
        }
    }

    private fun localFailure(message: String): String = JSONObject()
        .put("ok", false)
        .put("error", message)
        .put("automatic", false)
        .put("manualOnly", true)
        .put("requiresReview", true)
        .toString()

    private fun unavailable(): String = JSONObject()
        .put("ok", false)
        .put("error", "Serviço indisponível")
        .put("automatic", false)
        .put("manualOnly", true)
        .toString()
}