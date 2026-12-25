package com.omegas.prohub.calibration

import com.omegas.prohub.ecu.Mp48Protocol
import com.omegas.prohub.util.RingLog
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.nio.file.Files

/** Regra do dono: Mapa K > 200 ⇒ Curva K ≤ 1,5. Vale também para a gravação manual do mapa. */
class KWriteManagerHighMapTest {
    private val dir = Files.createTempDirectory("kwrite-alto").toFile()
    private val ecu = FakeKEcuScheduler()
    private var curveMax: Int? = null
    private lateinit var writer: KWriteManager
    private val enter = Mp48Protocol.kInsertionMode(true)

    @Before fun setUp() {
        writer = KWriteManager(dir, ecu, RingLog(), { false }, { true }, { true }, {}, curveMaxRaw = { curveMax })
        assertTrue(writer.readFullMap().optBoolean("ok"))
    }

    @After fun tearDown() { writer.close(); dir.deleteRecursively() }

    private fun cell(column: Int, current: Int, target: Int) =
        JSONObject().put("row", 0).put("column", column).put("current", current).put("target", target)

    private fun refused(result: JSONObject) {
        assertFalse(result.optBoolean("ok"))
        assertTrue(result.getString("error"), result.getString("error").contains("Curva K"))
        assertEquals("nenhum quadro de escrita", 0, ecu.count(enter))
        assertFalse(writer.isBusy())
    }

    private fun allowed(result: JSONObject) {
        assertTrue(result.toString(), result.optBoolean("ok"))
        val end = System.nanoTime() + 5_000_000_000L
        while (writer.isBusy()) { check(System.nanoTime() < end); Thread.sleep(5) }
    }

    @Test fun acima_de_200_com_curva_acima_de_1_5_e_recusado() {
        curveMax = 26_214 // 1,6
        refused(writer.startWrite(0, 0, 195, 207))
    }

    @Test fun acima_de_200_sem_curva_lida_e_recusado() {
        curveMax = null
        refused(writer.startWrite(0, 0, 195, 207))
    }

    @Test fun uma_celula_proibida_recusa_o_lote_inteiro() {
        curveMax = 24_577 // um degrau acima de 1,5
        refused(writer.startBatchWrite(JSONArray().put(cell(0, 120, 130)).put(cell(1, 199, 201))))
    }

    @Test fun limites_permitidos() {
        curveMax = 24_576 // 1,5 exato
        allowed(writer.startWrite(0, 0, 120, 207))
    }

    @Test fun ate_200_nao_depende_da_curva() {
        curveMax = null
        allowed(writer.startWrite(0, 0, 120, 200))
    }

    @Test fun baixar_celula_e_sempre_permitido() {
        curveMax = 29_000
        // a central falsa não tem célula alta: o lote é aceito aqui e conferido contra o mapa lido na execução
        allowed(writer.startWrite(0, 0, 230, 210))
    }

    @Test fun curva_da_sessao_vira_o_maior_ponto_e_curva_velha_vira_desconhecida() {
        val cache = JSONObject().put("complete", true).put("sessionConfirmed", true).put("sessionId", 7L)
            .put("factorsRaw", JSONArray(listOf(16_384, 26_000, 17_000)))
        assertEquals(26_000, KWriteManager.maiorPontoDaCurva(cache, 7L))
        assertNull("outra sessão", KWriteManager.maiorPontoDaCurva(cache, 8L))
        assertNull("não confirmada", KWriteManager.maiorPontoDaCurva(cache.put("sessionConfirmed", false), 7L))
    }

    private fun semEscrita() {
        assertTrue(writer.startWrite(0, 0, 120, 207).optBoolean("ok"))
        val end = System.nanoTime() + 5_000_000_000L
        while (writer.isBusy()) { check(System.nanoTime() < end); Thread.sleep(5) }
        assertEquals("nem liga o modo de escrita", 0, ecu.count(enter))
    }

    @Test fun curva_que_subiu_na_central_e_relida_antes_de_escrever() {
        curveMax = 23_756 // 1,45 guardada
        ecu.factors[3] = 26_542 // 1,62 na central (ajuste automático)
        semEscrita()
    }

    @Test fun releitura_da_curva_que_falha_nao_deixa_escrever() {
        curveMax = 23_756
        ecu.forced[FakeKEcuScheduler.key(com.omegas.prohub.ecu.KFactorProtocol.readFactors())] = FakeKEcuScheduler.TIMEOUT
        semEscrita()
    }

    @Test fun ate_200_nao_rele_a_curva() {
        curveMax = 23_756
        allowed(writer.startWrite(0, 0, 120, 200))
        assertEquals(0, ecu.count(com.omegas.prohub.ecu.KFactorProtocol.readFactors()))
    }
}
