package com.omegas.prohub.derivados

import com.omegas.prohub.autocal.EcuParameterSnapshot
import com.omegas.prohub.ecu.Mp48Protocol
import com.omegas.prohub.ecu.Mp48Telemetry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AmostrasDerivadosTest {
    @Test fun constantesECatalogoVemDoArquivo() {
        assertEquals(30, ConstantesOmegas.ntcCrus.size)
        assertEquals(182, CatalogoLeitura.grupos.size)
        assertTrue(CatalogoLeitura.grupos.all { it.nome.isNotBlank() })
        assertTrue(ConstantesOmegas.gasB > 2.0)
    }

    @Test fun quadroRealUsaTabelaNaoCruMenos20() {
        val quadro = primeiroQuadro("amostras/noite-2120-2145-gas-acaba-gasolina/raw/mp48.ndjson")
        val cru = quadro.gasTemperatureRaw
        assertTrue(quadro.gasC != cru - 20)
        assertEquals(com.omegas.prohub.ecu.Mp48TelemetryScale.gasCTabela(cru), TabelaNtc.celsius(cru), 0.0001)
        val painel = SessaoDerivados().atualizar(quadro)
        val gas = item(painel, "temp_gas")
        assertEquals("INDICIO", gas.getString("status"))
        assertFalse(gas.isNull("valor"))
        val redutor = item(painel, "temp_redutor")
        assertEquals("ABERTO", redutor.getString("status"))
        val alt = item(painel, "temp_redutor_alternativa")
        assertEquals("ABERTO", alt.getString("status"))
    }

    @Test fun byte10EBitSaoEstadosENivelNaoELinear() {
        val quadro = primeiroQuadro("amostras/noite-2120-2145-gas-acaba-gasolina/raw/mp48.ndjson")
        val (estado, _) = LeituraFisica.estadoInjecao(quadro.byte10)
        assertFalse(estado.all { it.isDigit() })
        val painel = SessaoDerivados().atualizar(quadro)
        val inj = item(painel, "byte10")
        assertFalse(inj.getString("valor").matches(Regex("^[0-9]+$")))
        val nivel = item(painel, "gnv_m3")
        assertEquals("INDICIO", nivel.getString("status"))
        assertTrue(nivel.getString("valor").contains("–") || nivel.getString("detalhe").contains("reserva") || nivel.getString("detalhe").contains("Medidor"))
        val saturado = LeituraFisica.nivel(252)
        assertTrue(saturado.reserva)
        assertTrue(saturado.minM3!! >= 4.0)
    }

    @Test fun modeloDeGasTemTermoFixoENaoGrava() {
        val pedido = 4.0
        val previsto = LeituraFisica.gasMs(pedido)!!
        assertEquals(ConstantesOmegas.gasA + ConstantesOmegas.gasB * pedido, previsto, 1e-9)
        val sessao = SessaoDerivados()
        sessao.atualizar(primeiroQuadro("amostras/madrugada-0221-0236-gas-gasolina-cortes/raw/mp48.ndjson"))
        assertFalse(sessao.podeGravar)
    }

    @Test fun tabelaVirtualIgnoraCelulaRara() {
        val valor = TabelaVirtual.consultar(TabelaVirtual.gas, 130.0, 3200.0)
        assertNotNull(valor)
        assertEquals(4.66688, valor!!, 0.0001)
        assertNull(TabelaVirtual.consultar(TabelaVirtual.gas, 10.0, 100.0))
    }

    @Test fun estimadorRuimFicaTracoEBomAparece() {
        val vazio = Mp48Telemetry(
            capturedAtElapsedMs = 0, rpm = 0, levelRaw = 0, gasRaw = 0, gasMsDiagnostic = null,
            petrolRaw = 0, petrolCounts = 0, petrolMs = 0.0, dynamicCorrection = 0,
            fuelByte = 0, fuel = com.omegas.prohub.ecu.Mp48Fuel.ENGINE_OFF, state = "",
            waterRaw = 0, waterC = 0, gasC = 0, gasPressureRaw = 0, gasPressureAbsBar = 0.0,
            mapRaw = 0, mapBar = 0.0, pressureDiffBar = 0.0, plausible = false,
            raw = ByteArray(0),
        )
        val painel = SessaoDerivados().atualizar(vazio, ObdPonto(rpm = 1800.0, mapKpa = 40.0))
        val rpm = item(painel, "est_rpm")
        assertEquals("1800", rpm.getString("valor"))
        assertEquals("MEDIDO", rpm.getString("status"))
        assertTrue(item(painel, "est_pressao").isNull("valor"))
        assertEquals("ABERTO", item(painel, "est_nivel").getString("status"))
    }

    @Test fun mp48SozinhaNaoInventaSonda() {
        val quadro = primeiroTsv("amostras/s20-2026-11-28_20-57-37-so-mp48/frames_48_01.0001.tsv")
        val painel = SessaoDerivados().atualizar(quadro, null)
        assertEquals("MEDIDO", item(painel, "obd_rpm").getString("status"))
        assertTrue(item(painel, "obd_sonda").isNull("valor"))
        assertEquals("ABERTO", item(painel, "obd_velocidade").getString("status"))
        assertTrue(item(painel, "vect_autocal_ee").isNull("valor"))
    }

    @Test fun caixaPretaRelêOMesmoHex() {
        val texto = recurso("amostras/noite-2156-2211-abastecido-volta-gas/raw/mp48.ndjson")
        val eventos = CaixaPreta.ler(texto)
        assertTrue(eventos.size >= 10)
        val deVolta = eventos.joinToString("\n") { CaixaPreta.linhaMp48(it.monoNs, it.hex!!) }
        val relido = CaixaPreta.ler(deVolta)
        assertEquals(eventos.map { it.hex }, relido.map { it.hex })
        assertEquals(eventos.map { it.monoNs }, relido.map { it.monoNs })
    }

    @Test fun escritaNoCaboEModo22FicamBloqueados() {
        assertTrue(EcuSomenteLeitura.bloqueia(byteArrayOf(0x14, 0x54, 0x00)))
        assertTrue(EcuSomenteLeitura.bloqueia(byteArrayOf(0x35, 0x03)))
        assertTrue(EcuSomenteLeitura.bloqueia(byteArrayOf(0x02, 0x24, 0x04, 0x04)))
        assertFalse(EcuSomenteLeitura.bloqueia(byteArrayOf(0x48, 0x01, 0x49)))
        assertFalse(EcuSomenteLeitura.bloqueia(byteArrayOf(0x29, 0x64, 0x01)))
        assertFalse(EcuSomenteLeitura.bloqueia(byteArrayOf(0x00, 0x02, 0x02)))
        assertTrue(EcuSomenteLeitura.comandoObdVetado("22F190"))
        assertTrue(EcuSomenteLeitura.comandoObdVetado("0902"))
        assertFalse(EcuSomenteLeitura.comandoObdVetado("010C"))
    }

    @Test fun leitura0164RecusadaNaoViraZero() {
        val items = EcuParameterSnapshot.run { e ->
            if (e.name == "VECT_AUTOCAL_EE") EcuParameterSnapshot.ReadOutcome.Nack(0xCA)
            else EcuParameterSnapshot.ReadOutcome.Nack(0xCA)
        }
        val item = items.first { it.entry.name == "VECT_AUTOCAL_EE" }
        assertEquals("NACK", item.state)
        assertNull(item.values)
        assertEquals(0x0164, item.entry.address)
    }

    private fun item(painel: JSONObject, id: String): JSONObject {
        val arr = painel.getJSONArray("itens")
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            if (o.getString("id") == id) return o
        }
        throw AssertionError("sem item $id")
    }

    private fun primeiroQuadro(caminho: String): Mp48Telemetry {
        val linha = recurso(caminho).lineSequence().first { it.contains("\"mp48\"") || it.contains("hex") }
        val hex = JSONObject(linha).getJSONObject("d").getString("hex")
        return Mp48Protocol.decodeTelemetry(hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray(), 1L)
    }

    private fun primeiroTsv(caminho: String): Mp48Telemetry {
        val linha = recurso(caminho).lineSequence().first { it.contains('\t') && !it.startsWith("#") }
        val hex = linha.substringAfter('\t').trim()
        val limpo = hex.filter { it.isDigit() || it.uppercaseChar() in 'A'..'F' }
        return Mp48Protocol.decodeTelemetry(limpo.chunked(2).map { it.toInt(16).toByte() }.toByteArray(), 1L)
    }

    private fun recurso(caminho: String): String =
        AmostrasDerivadosTest::class.java.classLoader!!.getResourceAsStream(caminho)!!
            .bufferedReader(Charsets.UTF_8).use { it.readText() }
}
