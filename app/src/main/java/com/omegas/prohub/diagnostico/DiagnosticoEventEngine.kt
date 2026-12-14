package com.omegas.prohub.diagnostico

import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * Motor de eventos em tempo real (janela 5 s antes / 5 s depois) — SOMENTE LEITURA.
 * Funciona 100% apenas com quadros MP48 e enriquece todos os campos quando o OBD está presente.
 */
class DiagnosticoEventEngine(
    private val configProvider: () -> VehicleConfig = { VehicleConfig() },
    private val ecuParamsProvider: () -> EcuReadOnlyParams = { EcuReadOnlyParams() },
    private val baselineProvider: () -> GasolineBaselineStore? = { null },
    private val onEventFinalized: (DiagnosticoEvent) -> Unit = {},
) {
    companion object {
        const val WINDOW_BEFORE_MS = 5_000L
        const val WINDOW_AFTER_MS = 5_000L
        private const val PRE_BUFFER_MS = 6_500L
        private const val DEBOUNCE_MS = 2_500L
    }

    private data class PendingEvent(
        val id: String,
        val type: DiagnosticoEventType,
        val triggerFrame: DiagnosticoFrame,
        val preFrames: List<DiagnosticoFrame>,
        val postFrames: MutableList<DiagnosticoFrame> = ArrayList(),
        val rpmStart: Double,
        val antiStalloEnteredBeforeMin: Boolean,
    )

    private val seq = AtomicLong(0L)
    private val lock = Any()
    private val preBuffer = ArrayDeque<DiagnosticoFrame>()
    private val pending = ArrayList<PendingEvent>()
    private val lastTriggerByType = HashMap<DiagnosticoEventType, Long>()
    private val finalizedHistory = ArrayList<DiagnosticoEvent>()

    private var prevFrame: DiagnosticoFrame? = null
    private var lastManualSwitchElapsedMs: Long? = null

    // Estados auxiliares dos detectores
    private var stallCandidateAt: Long? = null
    private var stallCandidateFrame: DiagnosticoFrame? = null
    private var stallTriggered = false

    private var nearStallActive = false
    private var nearStallStartAt = 0L
    private var nearStallMinRpm = Double.MAX_VALUE
    private var nearStallStartRpm = 0.0
    private var nearStallAntiStallo = false
    private var nearStallFrame: DiagnosticoFrame? = null

    private var wasAntiStallo = false
    private var wasInCutoff = false

    // Rastreio de mudança sustentada GNV -> GASOLINA para volta automática
    private var gnvActiveBefore = false
    private var gasSwitchCandidateAt: Long? = null
    private var gasSwitchCandidateFrame: DiagnosticoFrame? = null

    fun markManualFuelSwitch(elapsedMs: Long) = synchronized(lock) {
        lastManualSwitchElapsedMs = elapsedMs
    }

    fun recentEvents(limit: Int = 50): List<DiagnosticoEvent> = synchronized(lock) {
        if (finalizedHistory.size <= limit) finalizedHistory.toList()
        else finalizedHistory.takeLast(limit)
    }

    fun allEvents(): List<DiagnosticoEvent> = synchronized(lock) { finalizedHistory.toList() }

    fun pendingCount(): Int = synchronized(lock) { pending.size }

    fun accept(frame: DiagnosticoFrame): List<DiagnosticoEvent> {
        val completed = ArrayList<DiagnosticoEvent>()
        synchronized(lock) {
            preBuffer.addLast(frame)
            while (preBuffer.isNotEmpty() && frame.elapsedMs - preBuffer.first().elapsedMs > PRE_BUFFER_MS) {
                preBuffer.removeFirst()
            }

            // Alimentar eventos pendentes aguardando os 5 s posteriores
            val iterator = pending.iterator()
            while (iterator.hasNext()) {
                val p = iterator.next()
                p.postFrames.add(frame)
                if (frame.elapsedMs - p.triggerFrame.elapsedMs >= WINDOW_AFTER_MS) {
                    iterator.remove()
                    val ev = finalizePending(p)
                    finalizedHistory.add(ev)
                    if (finalizedHistory.size > 200) finalizedHistory.removeAt(0)
                    completed.add(ev)
                }
            }

            detectAll(frame)
            prevFrame = frame
        }
        completed.forEach(onEventFinalized)
        return completed
    }

    fun flushPending(): List<DiagnosticoEvent> {
        val completed = synchronized(lock) {
            val out = pending.map { finalizePending(it) }
            pending.clear()
            out.forEach { ev ->
                finalizedHistory.add(ev)
                if (finalizedHistory.size > 200) finalizedHistory.removeAt(0)
            }
            out
        }
        completed.forEach(onEventFinalized)
        return completed
    }

    private fun detectAll(frame: DiagnosticoFrame) {
        val rpm = frame.effectiveRpm ?: return
        val prev = prevFrame
        val now = frame.elapsedMs
        val recent5s = preBuffer.filter { now - it.elapsedMs <= WINDOW_BEFORE_MS }

        // 1. Ação do anti-apagão: gas_raw == 0 enquanto GNV_ATIVO
        val antiStallNow = frame.hasMp48 && frame.fuelState == "GNV" && frame.gasRaw == 0 && frame.petrolRaw > 0 && rpm > 350.0
        if (antiStallNow && !wasAntiStallo) {
            if (nearStallActive) nearStallAntiStallo = true
            trigger(DiagnosticoEventType.ACAO_ANTI_APAGAO, frame, recent5s, rpm, antiStallNow)
        }
        wasAntiStallo = antiStallNow

        // 2. Saída do corte: petrol_ms 0 (ou <= 0.3 / CUTOFF) -> > 0.8 ms
        val inCutoffNow = frame.hasMp48 && (frame.fuelState == "CUTOFF" || (frame.petrolMs <= 0.30 && rpm >= 1_000.0))
        if (wasInCutoff && !inCutoffNow && frame.hasMp48 && frame.petrolMs > 0.80 && rpm > 450.0) {
            trigger(DiagnosticoEventType.SAIDA_CORTE, frame, recent5s, rpm, antiStallNow)
        }
        if (frame.hasMp48) {
            wasInCutoff = inCutoffNow
        }

        // 3. Apagou (rpm -> 0 com ignição viva) & 4. Quase apagou (queda < 600 rpm e volta)
        val runningRecently = recent5s.any { (it.effectiveRpm ?: 0.0) >= 650.0 }
        val revvedOrMoving = recent5s.any { (it.effectiveRpm ?: 0.0) >= 850.0 || (it.effectiveSpeedKmh ?: 0.0) >= 3.0 }
        if (rpm >= 650.0) {
            if (nearStallActive && !stallTriggered && (now - nearStallStartAt >= 120L || nearStallMinRpm < 600.0)) {
                val baseFrame = nearStallFrame ?: frame
                val preAtTrigger = recent5s.filter { it.elapsedMs <= baseFrame.elapsedMs }
                trigger(DiagnosticoEventType.QUASE_APAGOU, baseFrame, preAtTrigger, nearStallStartRpm, nearStallAntiStallo)
            }
            nearStallActive = false
            nearStallMinRpm = Double.MAX_VALUE
            nearStallFrame = null
            stallCandidateAt = null
            stallCandidateFrame = null
            stallTriggered = false
        } else {
            if (rpm in 1.0..599.9 && runningRecently && !stallTriggered) {
                if (!nearStallActive) {
                    nearStallActive = true
                    nearStallStartAt = now
                    nearStallMinRpm = rpm
                    nearStallStartRpm = recent5s.filter { (it.effectiveRpm ?: 0.0) >= 650.0 }
                        .maxOfOrNull { it.effectiveRpm ?: 0.0 } ?: rpm
                    nearStallAntiStallo = antiStallNow
                    nearStallFrame = frame
                } else {
                    if (rpm < nearStallMinRpm) {
                        nearStallMinRpm = rpm
                        nearStallFrame = frame
                    }
                    if (antiStallNow) nearStallAntiStallo = true
                }
            }
            if (rpm <= 220.0 && runningRecently && revvedOrMoving && !stallTriggered) {
                val startedAt = stallCandidateAt
                if (startedAt == null) {
                    stallCandidateAt = now
                    stallCandidateFrame = frame
                } else if (now - startedAt >= 500L) {
                    stallTriggered = true
                    nearStallActive = false
                    val trig = stallCandidateFrame ?: frame
                    val preAtTrigger = recent5s.filter { it.elapsedMs <= trig.elapsedMs }
                    val startRpm = preAtTrigger.filter { (it.effectiveRpm ?: 0.0) >= 650.0 }
                        .maxOfOrNull { it.effectiveRpm ?: 0.0 } ?: rpm
                    val antiBefore = preAtTrigger.any { it.hasMp48 && it.fuelState == "GNV" && it.gasRaw == 0 }
                    trigger(DiagnosticoEventType.APAGOU, trig, preAtTrigger, startRpm, antiBefore)
                }
            } else if (rpm > 250.0) {
                stallCandidateAt = null
                stallCandidateFrame = null
            }
        }

        // 5. Saída só na embreagem: velocidade ~0 -> > 3 km/h com rpm caindo
        val speed = frame.effectiveSpeedKmh
        val prevSpeed = prev?.effectiveSpeedKmh
        if (speed != null && speed > 3.0) {
            val wasStopped = (prevSpeed != null && prevSpeed <= 1.5) ||
                recent5s.any { now - it.elapsedMs <= 2_500L && (it.effectiveSpeedKmh ?: 99.0) <= 1.5 }
            val peakRecentRpm = recent5s.filter { now - it.elapsedMs <= 2_500L }
                .mapNotNull { it.effectiveRpm }.maxOrNull() ?: rpm
            val rpmDropping = (peakRecentRpm - rpm >= 100.0) || (frame.hasMp48 && frame.rpmPerCycle <= -15)
            if (wasStopped && rpmDropping && rpm > 400.0) {
                trigger(DiagnosticoEventType.SAIDA_EMBREAGEM, frame, recent5s, peakRecentRpm, antiStallNow)
            }
        }

        // 6. Retomada em baixa: velocidade < 20 km/h (ou ausente), MAP subindo, rpm < 1300
        val mapBar = frame.effectiveMapBar
        if (mapBar != null && rpm in 650.0..1299.9 && (speed == null || speed < 20.0)) {
            val minMap1s = recent5s.filter { now - it.elapsedMs <= 1_200L }
                .mapNotNull { it.effectiveMapBar }.minOrNull()
            if (minMap1s != null && mapBar - minMap1s >= 0.12) {
                trigger(DiagnosticoEventType.RETOMADA_BAIXA, frame, recent5s, rpm, antiStallNow)
            }
        }

        // 7. Troca de combustível e 8. Volta automática à gasolina
        if (frame.hasMp48) {
            if (frame.fuelState == "GNV") {
                if (prev != null && prev.fuelState == "GASOLINA") {
                    trigger(DiagnosticoEventType.TROCA_COMBUSTIVEL, frame, recent5s, rpm, antiStallNow)
                }
                gnvActiveBefore = true
                gasSwitchCandidateAt = null
                gasSwitchCandidateFrame = null
            } else if (frame.fuelState == "GASOLINA") {
                val isManual = lastManualSwitchElapsedMs?.let { (now - it) in 0L..5_000L } == true
                if (gnvActiveBefore) {
                    if (isManual) {
                        trigger(DiagnosticoEventType.TROCA_COMBUSTIVEL, frame, recent5s, rpm, antiStallNow)
                        gnvActiveBefore = false
                        gasSwitchCandidateAt = null
                    } else {
                        if (gasSwitchCandidateAt == null) {
                            gasSwitchCandidateAt = now
                            gasSwitchCandidateFrame = frame
                        } else if (now - gasSwitchCandidateAt!! >= 800L) {
                            val trig = gasSwitchCandidateFrame ?: frame
                            val preAtTrigger = recent5s.filter { it.elapsedMs <= trig.elapsedMs }
                            trigger(DiagnosticoEventType.VOLTA_AUTOMATICA_GASOLINA, trig, preAtTrigger, rpm, antiStallNow)
                            gnvActiveBefore = false
                            gasSwitchCandidateAt = null
                            gasSwitchCandidateFrame = null
                        }
                    }
                } else if (prev != null && prev.fuelState == "TRANSICAO") {
                    trigger(DiagnosticoEventType.TROCA_COMBUSTIVEL, frame, recent5s, rpm, antiStallNow)
                }
            } else if (frame.fuelState == "DESLIGADO") {
                gnvActiveBefore = false
                gasSwitchCandidateAt = null
                gasSwitchCandidateFrame = null
            }
        }
    }

    private fun trigger(
        type: DiagnosticoEventType,
        triggerFrame: DiagnosticoFrame,
        preFrames: List<DiagnosticoFrame>,
        rpmStart: Double,
        antiStalloBeforeMin: Boolean,
    ) {
        val lastAt = lastTriggerByType[type]
        if (lastAt != null && triggerFrame.elapsedMs - lastAt < DEBOUNCE_MS) return
        lastTriggerByType[type] = triggerFrame.elapsedMs

        val id = String.format(Locale.US, "evt_%d_%s", seq.incrementAndGet(), type.wireName)
        val filteredPre = preFrames.filter { triggerFrame.elapsedMs - it.elapsedMs <= WINDOW_BEFORE_MS }
        pending.add(
            PendingEvent(
                id = id,
                type = type,
                triggerFrame = triggerFrame,
                preFrames = filteredPre,
                rpmStart = rpmStart,
                antiStalloEnteredBeforeMin = antiStalloBeforeMin,
            ),
        )
    }

    private fun finalizePending(p: PendingEvent): DiagnosticoEvent {
        val allFrames = (p.preFrames + p.triggerFrame + p.postFrames).sortedBy { it.elapsedMs }
        val rpms = allFrames.mapNotNull { f -> f.effectiveRpm?.let { f.elapsedMs to it } }
        val rpmMinPair = rpms.minByOrNull { it.second }
        val rpmMin = rpmMinPair?.second ?: (p.triggerFrame.effectiveRpm ?: 0.0)
        val rpmMinAt = rpmMinPair?.first ?: p.triggerFrame.elapsedMs

        // dRPM/dt (rpm/s) entre o início da queda (último ponto alto antes do mínimo) e o mínimo
        val beforeMin = allFrames.filter { it.elapsedMs <= rpmMinAt && it.elapsedMs >= rpmMinAt - 2_000L }
        val peakBeforeMin = beforeMin.mapNotNull { f -> f.effectiveRpm?.let { f.elapsedMs to it } }.maxByOrNull { it.second }
        val dRpmDt = if (peakBeforeMin != null && rpmMinAt > peakBeforeMin.first) {
            (rpmMin - peakBeforeMin.second) / ((rpmMinAt - peakBeforeMin.first) / 1000.0)
        } else if (p.triggerFrame.hasMp48 && p.triggerFrame.effectiveRpm != null && p.triggerFrame.effectiveRpm!! > 0) {
            p.triggerFrame.rpmPerCycle * (p.triggerFrame.effectiveRpm!! / 120.0)
        } else 0.0

        val traj = downsampleTrajectory(allFrames, p.triggerFrame.elapsedMs)
        val ecuParams = ecuParamsProvider()
        val cfg = configProvider()

        val gasMs = p.triggerFrame.gasMs
        val petrolMs = p.triggerFrame.petrolMs
        val ratio = if (gasMs != null && petrolMs > 0.2) gasMs / petrolMs else null
        val cellLookup = p.triggerFrame.effectiveRpm?.let { r ->
            if (petrolMs > 0.2) ecuParams.lookupKCell(r, petrolMs) else null
        }

        val obdTorqueKgfm = p.triggerFrame.obdLoadPct?.let {
            DiagnosticoMetrics.loadPowerTorque(it, p.triggerFrame.effectiveRpm, cfg)?.torqueKgfm
        }

        val mapBar = p.triggerFrame.effectiveMapBar ?: p.triggerFrame.mapBar
        val baselineComparison = p.triggerFrame.effectiveRpm?.let { r ->
            baselineProvider()?.compare(
                rpm = r,
                mapBar = mapBar,
                rpmDrop = if (p.triggerFrame.hasMp48) p.triggerFrame.rpmPerCycle.toDouble() else null,
                o2V = p.triggerFrame.obdO2B1S1V,
                petrolMs = petrolMs.takeIf { it > 0.2 },
            )
        }

        val voltaTrigger = if (p.type == DiagnosticoEventType.VOLTA_AUTOMATICA_GASOLINA) {
            DiagnosticoCauseAnalyzer.classifyVoltaGasolina(p.preFrames, p.postFrames, p.triggerFrame, ecuParams).first
        } else null

        val (causeCode, causeText) = DiagnosticoCauseAnalyzer.analyzeCause(
            eventType = p.type,
            preWindow = p.preFrames,
            postWindow = p.postFrames,
            triggerFrame = p.triggerFrame,
            rpmStart = p.rpmStart,
            rpmMin = rpmMin,
            dRpmDt = dRpmDt,
            antiStalloEnteredBeforeMin = p.antiStalloEnteredBeforeMin,
            ecuParams = ecuParams,
            baselineComparison = baselineComparison,
        )

        val winStart = (p.preFrames.firstOrNull()?.wallMs ?: (p.triggerFrame.wallMs - WINDOW_BEFORE_MS))
        val winEnd = (p.postFrames.lastOrNull()?.wallMs ?: (p.triggerFrame.wallMs + WINDOW_AFTER_MS))

        return DiagnosticoEvent(
            id = p.id,
            type = p.type,
            wallMs = p.triggerFrame.wallMs,
            elapsedMs = p.triggerFrame.elapsedMs,
            windowStartWallMs = winStart,
            windowEndWallMs = winEnd,
            fuel = p.triggerFrame.fuelState,
            rpmStart = p.rpmStart,
            rpmMin = rpmMin,
            dRpmDt = dRpmDt,
            mapBar = mapBar,
            petrolMs = petrolMs,
            gasMs = gasMs,
            gasPetrolRatio = ratio,
            kCellRow = cellLookup?.first?.first,
            kCellCol = cellLookup?.first?.second,
            kCellValue = cellLookup?.second,
            antiStalloEnteredBeforeMin = p.antiStalloEnteredBeforeMin,
            gasPressureAbsBar = if (p.triggerFrame.hasMp48) p.triggerFrame.gasPressureAbsBar else null,
            pressureDiffBar = if (p.triggerFrame.hasMp48) p.triggerFrame.pressureDiffBar else null,
            waterC = p.triggerFrame.effectiveWaterC,
            gasC = p.triggerFrame.gasC?.toDouble(),
            levelRaw = p.triggerFrame.levelRaw,
            voltageV = p.triggerFrame.effectiveVoltageV,
            obdO2V = p.triggerFrame.obdO2B1S1V,
            obdPedalPct = p.triggerFrame.effectivePedalPct,
            obdTpsPct = p.triggerFrame.obdTpsPct,
            obdSpeedKmh = p.triggerFrame.effectiveSpeedKmh,
            obdTimingDeg = p.triggerFrame.obdTimingDeg,
            obdStftPct = p.triggerFrame.obdStftPct,
            obdLtftPct = p.triggerFrame.obdLtftPct,
            obdLoadPct = p.triggerFrame.obdLoadPct,
            obdTorqueKgfm = obdTorqueKgfm,
            voltaGasolinaTrigger = voltaTrigger,
            causeCode = causeCode,
            causeText = causeText,
            baselineComparison = baselineComparison,
            trajectory = traj,
        )
    }

    private fun downsampleTrajectory(frames: List<DiagnosticoFrame>, triggerElapsedMs: Long): List<RpmTrajectoryPoint> {
        val out = ArrayList<RpmTrajectoryPoint>()
        var lastOffset: Long? = null
        for (f in frames) {
            val rpm = f.effectiveRpm ?: continue
            val off = f.elapsedMs - triggerElapsedMs
            if (lastOffset == null || off - lastOffset >= 250L) {
                out.add(RpmTrajectoryPoint(off, rpm))
                lastOffset = off
            }
        }
        return out
    }
}
