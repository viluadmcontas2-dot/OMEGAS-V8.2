package com.omegas.prohub.diagnostico

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticoEventEngineTest {

    private fun frame(
        tMs: Long,
        rpm: Int,
        fuel: String = "GNV",
        mapBar: Double = 0.45,
        petrolMs: Double = 3.5,
        gasMs: Double? = 4.0,
        gasRaw: Int = 400,
        petrolRaw: Int = 350,
        rpmPerCycle: Int = 0,
        diffBar: Double = 1.60,
        absBar: Double = 2.05,
        waterC: Int = 82,
        levelRaw: Int = 100,
        volt: Double = 13.8,
        obdSpeed: Double? = null,
        obdO2: Double? = null,
        hasMp48: Boolean = true,
    ) = DiagnosticoFrame(
        wallMs = 1_700_000_000_000L + tMs,
        elapsedMs = tMs,
        hasMp48 = hasMp48,
        rpm = rpm,
        rpmPerCycle = rpmPerCycle,
        mapBar = mapBar,
        petrolMs = petrolMs,
        gasMs = gasMs,
        petrolRaw = petrolRaw,
        gasRaw = gasRaw,
        gasPressureAbsBar = absBar,
        pressureDiffBar = diffBar,
        waterC = waterC,
        gasC = 35,
        ecuVoltageV = volt,
        fuelState = fuel,
        levelRaw = levelRaw,
        obdConnected = obdSpeed != null || obdO2 != null,
        obdSpeedKmh = obdSpeed,
        obdO2B1S1V = obdO2,
    )

    @Test
    fun detectsAllCoreEventsAcrossSyntheticWindowsWithoutObd() {
        val events = ArrayList<DiagnosticoEvent>()
        val engine = DiagnosticoEventEngine(
            ecuParamsProvider = { EcuReadOnlyParams(antiStallo = intArrayOf(1250, 100, 1500, 2, 20)) },
            onEventFinalized = { events.add(it) },
        )

        var t = 0L
        // Estável em gasolina -> troca para GNV
        repeat(10) { engine.accept(frame(t, rpm = 1800, fuel = "GASOLINA", gasMs = null, gasRaw = 0)); t += 200L }
        repeat(10) { engine.accept(frame(t, rpm = 1800, fuel = "GNV")); t += 200L }

        // Retomada em baixa (MAP subindo, rpm < 1300)
        engine.accept(frame(t, rpm = 1050, mapBar = 0.35)); t += 200L
        engine.accept(frame(t, rpm = 1080, mapBar = 0.58)); t += 200L

        // Corte -> saída do corte
        engine.accept(frame(t, rpm = 1900, fuel = "CUTOFF", mapBar = 0.22, petrolMs = 0.0, gasMs = null, gasRaw = 0, petrolRaw = 0)); t += 200L
        engine.accept(frame(t, rpm = 1650, fuel = "GNV", mapBar = 0.40, petrolMs = 2.6, gasMs = 3.0)); t += 200L

        // Ação do anti-apagão (gas_raw=0 enquanto GNV_ATIVO) + quase apagou (<600 e volta)
        engine.accept(frame(t, rpm = 1400, fuel = "GNV", rpmPerCycle = -60)); t += 200L
        engine.accept(frame(t, rpm = 520, fuel = "GNV", gasRaw = 0, gasMs = null, rpmPerCycle = -120)); t += 250L
        engine.accept(frame(t, rpm = 880, fuel = "GNV", gasRaw = 400)); t += 200L

        // Apagou (rpm -> 0 com ignição viva)
        repeat(4) { engine.accept(frame(t, rpm = 1300, fuel = "GNV")); t += 200L }
        repeat(5) { engine.accept(frame(t, rpm = 0, fuel = "DESLIGADO", gasRaw = 0, gasMs = null, petrolRaw = 0, petrolMs = 0.0)); t += 200L }

        // Completa janela de +5 s após último evento
        repeat(30) { engine.accept(frame(t, rpm = 900, fuel = "GASOLINA", gasRaw = 0, gasMs = null)); t += 200L }
        engine.flushPending()

        val types = events.map { it.type }.toSet()
        assertTrue("Faltou TROCA_COMBUSTIVEL em $types", DiagnosticoEventType.TROCA_COMBUSTIVEL in types)
        assertTrue("Faltou RETOMADA_BAIXA em $types", DiagnosticoEventType.RETOMADA_BAIXA in types)
        assertTrue("Faltou SAIDA_CORTE em $types", DiagnosticoEventType.SAIDA_CORTE in types)
        assertTrue("Faltou ACAO_ANTI_APAGAO em $types", DiagnosticoEventType.ACAO_ANTI_APAGAO in types)
        assertTrue("Faltou QUASE_APAGOU em $types", DiagnosticoEventType.QUASE_APAGOU in types)
        assertTrue("Faltou APAGOU em $types", DiagnosticoEventType.APAGOU in types)
    }

    @Test
    fun detectsClutchLaunchWithObdSpeed() {
        val events = ArrayList<DiagnosticoEvent>()
        val engine = DiagnosticoEventEngine(onEventFinalized = { events.add(it) })
        var t = 0L
        repeat(10) { engine.accept(frame(t, rpm = 1100, obdSpeed = 0.0, obdO2 = 0.45)); t += 200L }
        engine.accept(frame(t, rpm = 920, rpmPerCycle = -45, obdSpeed = 4.5, obdO2 = 0.16)); t += 200L
        repeat(30) { engine.accept(frame(t, rpm = 1200, obdSpeed = 12.0, obdO2 = 0.50)); t += 200L }

        assertTrue(events.any { it.type == DiagnosticoEventType.SAIDA_EMBREAGEM })
    }

    @Test
    fun classifiesAllVoltaAutomaticaGasolinaTriggersFromMeasuredData() {
        // 1. Pressão abaixo do limiar RIF_PRESS_DIFF[0] = 1,05 bar por >= 1 s
        val eventsPress = ArrayList<DiagnosticoEvent>()
        val engPress = DiagnosticoEventEngine(
            ecuParamsProvider = { EcuReadOnlyParams(rifPressDiff0Mbar = 1050, tempoRitornoBenzinaS = 1) },
            onEventFinalized = { eventsPress.add(it) },
        )
        var t = 0L
        repeat(5) { engPress.accept(frame(t, rpm = 2200, fuel = "GNV", diffBar = 1.60)); t += 300L }
        repeat(5) { engPress.accept(frame(t, rpm = 2200, fuel = "GNV", diffBar = 0.85)); t += 300L }
        repeat(6) { engPress.accept(frame(t, rpm = 2200, fuel = "GASOLINA", diffBar = 0.85, gasRaw = 0, gasMs = null)); t += 300L }
        engPress.flushPending()
        val evPress = eventsPress.first { it.type == DiagnosticoEventType.VOLTA_AUTOMATICA_GASOLINA }
        assertEquals(VoltaGasolinaTrigger.PRESSAO_ABAIXO_DO_LIMIAR, evPress.voltaGasolinaTrigger)

        // 2. Tanque baixo (nível >= 252)
        val eventsTank = ArrayList<DiagnosticoEvent>()
        val engTank = DiagnosticoEventEngine(onEventFinalized = { eventsTank.add(it) })
        t = 0L
        repeat(5) { engTank.accept(frame(t, rpm = 2000, fuel = "GNV", levelRaw = 254, absBar = 1.15, diffBar = 0.70)); t += 300L }
        repeat(5) { engTank.accept(frame(t, rpm = 2000, fuel = "GASOLINA", levelRaw = 254, gasRaw = 0, gasMs = null)); t += 300L }
        engTank.flushPending()
        assertEquals(VoltaGasolinaTrigger.TANQUE_BAIXO, eventsTank.first { it.type == DiagnosticoEventType.VOLTA_AUTOMATICA_GASOLINA }.voltaGasolinaTrigger)

        // 3. Redutor frio
        val eventsCold = ArrayList<DiagnosticoEvent>()
        val engCold = DiagnosticoEventEngine(
            ecuParamsProvider = { EcuReadOnlyParams(tempRidCambioC = 40) },
            onEventFinalized = { eventsCold.add(it) },
        )
        t = 0L
        repeat(5) { engCold.accept(frame(t, rpm = 1500, fuel = "GNV", waterC = 28, diffBar = 1.6)); t += 300L }
        repeat(5) { engCold.accept(frame(t, rpm = 1500, fuel = "GASOLINA", waterC = 28, gasRaw = 0, gasMs = null)); t += 300L }
        engCold.flushPending()
        assertEquals(VoltaGasolinaTrigger.REDUTOR_FRIO, eventsCold.first { it.type == DiagnosticoEventType.VOLTA_AUTOMATICA_GASOLINA }.voltaGasolinaTrigger)

        // 4. Indeterminado cita números que faltaram (sem parâmetros lidos e leituras normais)
        val pre = listOf(frame(0L, rpm = 2000, fuel = "GNV", diffBar = 1.65, waterC = 85, levelRaw = 80))
        val trig = frame(500L, rpm = 2000, fuel = "GASOLINA", diffBar = 1.65, waterC = 85, levelRaw = 80, gasRaw = 0, gasMs = null)
        val (indTrig, indMsg) = DiagnosticoCauseAnalyzer.classifyVoltaGasolina(pre, emptyList(), trig, EcuReadOnlyParams())
        assertEquals(VoltaGasolinaTrigger.INDETERMINADO, indTrig)
        assertTrue(indMsg.contains("RIF_PRESS_DIFF[0]"))
        assertTrue(indMsg.contains("TEMPO_RITORNO_BENZINA"))
    }
}
