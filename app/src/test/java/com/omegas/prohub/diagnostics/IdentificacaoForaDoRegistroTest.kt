package com.omegas.prohub.diagnostics

import com.omegas.prohub.autocal.EcuParameterSnapshot
import com.omegas.prohub.autocal.EcuParameterSnapshot.ReadOutcome
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Número de série e identificação do aparelho: a tela pode mostrar; sessão gravada, exportação e espelho, nunca. */
class IdentificacaoForaDoRegistroTest {
    @get:Rule val temporary = TemporaryFolder()
    private val privados = listOf("SERIAL_NUMBER", "IDENTIFICATIVO")

    private fun snapshot() = EcuParameterSnapshot.toJson(
        EcuParameterSnapshot.run { ReadOutcome.Ok(IntArray(it.width * it.count) { 0x41 }) },
        "AUTO_START",
    )

    @Test fun `param_snapshot gravado nao traz a identificacao e a tela continua trazendo`() {
        val lido = snapshot()
        val gravado = SessionRecorder.paraGravar("param_snapshot", lido)
        privados.forEach { assertFalse("$it foi para o registro", it in gravado.toString()) }
        assertTrue(gravado.getJSONObject("params").has("ANTI_STALLO"))
        assertEquals(gravado.getJSONObject("params").length(), gravado.getInt("okCount"))
        privados.forEach { assertTrue(lido.getJSONObject("params").has(it)) }
    }

    @Test fun `outros eventos passam como vieram`() {
        val data = JSONObject().put("SERIAL_NUMBER", 1)
        assertEquals(data.toString(), SessionRecorder.paraGravar("outro", data).toString())
    }

    @Test fun `a trilha bruta da serial nao grava o pedido nem a resposta da identificacao`() {
        val streams = RawStreams(File(temporary.root, "raw"), sessionKey = "S", bootId = "b")
        privados.plus("ANTI_STALLO").forEach { name ->
            val entry = EcuParameterSnapshot.CATALOG.first { it.name == name }
            streams.tx(1, "READ_ONLY", "leitura", EcuParameterSnapshot.request(entry), true, 0x53, ByteArray(entry.count) { 0x41 }, 1, "")
        }
        streams.close()
        val rows = File(temporary.root, "raw").listFiles { f -> f.name.startsWith("tx.") }!!.flatMap { it.readLines() }.filter { !it.startsWith("#") }
        assertEquals(1, rows.size)
        assertTrue(rows[0].contains("\t293301"))
    }
}
