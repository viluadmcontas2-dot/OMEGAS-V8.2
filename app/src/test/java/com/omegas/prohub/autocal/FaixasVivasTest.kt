package com.omegas.prohub.autocal

import com.omegas.prohub.calibration.KMapLiveAxes
import com.omegas.prohub.calibration.KMapPhysicalAxes
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.ln

/** As colunas do Mapa K são as faixas LIDAS da central nesta sessão; sem leitura não há sugestão de célula. */
class FaixasVivasTest {
    private val preset = intArrayOf(500, 700, 850, 1050, 1300, 1600, 2000, 2500, 3000, 3600, 4500, 6000)

    @After fun limpa() { KMapLiveAxes.sessionProbe = null; KMapLiveAxes.clear() }

    @Test fun cabo_solto_ou_sessao_nova_esquece_as_faixas() {
        var agora = 7L
        KMapLiveAxes.sessionProbe = { agora }
        KMapLiveAxes.update(preset, 7L)
        assertEquals("CENTRAL", KMapLiveAxes.source())
        agora = 0L // cabo solto
        assertEquals("PADRAO", KMapLiveAxes.source())
        agora = 8L
        assertEquals("PADRAO", KMapLiveAxes.source())
        assertEquals(KMapPhysicalAxes.rpmBins().toList(), KMapLiveAxes.rpmBins().toList())
    }

    @Test fun coluna_da_sugestao_segue_a_faixa_lida() {
        assertEquals(0, EquivalenceAttribution.column(1050.0))
        KMapLiveAxes.update(preset)
        assertEquals(3, EquivalenceAttribution.column(1050.0))
    }

    @Test fun leitura_da_central_vem_do_retrato_de_parametros() {
        KMapLiveAxes.fromSnapshot(
            JSONObject().put("params", JSONObject().put("GIRI_PER_K", JSONObject().put("state", "OK").put("values", JSONArray(preset.toList())))),
            0L,
        )
        assertEquals(preset.toList(), KMapLiveAxes.rpmBins().toList())
    }

    @Test fun faixas_novas_refazem_as_colunas_pelo_rpm_guardado() {
        val ledger = EquivalenceLedger(null) { 0L }
        var t = 0L
        for ((fuel, ms) in listOf("GASOLINA" to 5.0, "GNV" to 5.6)) {
            repeat(30) { ledger.accept(EquivalenceLedger.Frame(t, fuel, 1050.0, 0.45, ms)); t += 280 }
            t += 5_000
        }
        assertEquals(listOf(0), ledger.attribution().map { it.key.column }.distinct()) // fábrica: 1050 rpm cai na coluna 1
        KMapLiveAxes.update(preset) // nenhuma leitura nova
        assertEquals(listOf(3), ledger.attribution().map { it.key.column }.distinct())
    }

    @Test fun sem_faixas_lidas_nao_ha_celula_sugerida_e_o_motivo_aparece() {
        val grupo = EquivalenceAttribution.Group(EquivalenceAttribution.Key(0, 1), 9, 3, 5.0, 5.6, ln(1.12), 12, 0.0, ln(1.12), true, EquivalenceAttribution.LOCAL)
        val mapa = JSONObject().put("sessionConfirmed", true).put("complete", true).put("sessionId", 7L)
            .put("rows", JSONArray(List(12) { List(12) { 150 } }))
        val sem = MapSuggestionPolicy.decide(listOf(grupo), mapa, 7L, faixasLidas = false)
        assertEquals("SEM_EVIDENCIA", sem.getString("verdict"))
        assertEquals("FAIXAS_DE_GIRO_NAO_LIDAS", sem.getString("reason"))
        assertEquals(0, sem.getJSONArray("cells").length())
        assertEquals("SUGERIR", MapSuggestionPolicy.decide(listOf(grupo), mapa, 7L, faixasLidas = true).getString("verdict"))
    }
}
