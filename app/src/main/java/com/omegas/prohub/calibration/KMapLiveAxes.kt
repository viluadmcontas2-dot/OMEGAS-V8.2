package com.omegas.prohub.calibration

import org.json.JSONArray
import org.json.JSONObject

/**
 * Bins de RPM do mapa K LIDOS DA CENTRAL (GIRI_PER_K 0x003D), quando houver leitura válida nesta execução do app.
 * Sem leitura: cai no padrão KMapPhysicalAxes (que continua sendo o contrato imutável de fábrica).
 * A leitura vale só na sessão USB em que foi feita: cabo solto ou sessão nova = faixas desconhecidas.
 * Tela do mapa, histórico de células e sugestão de célula do Mapa K usam isto. Nunca escreve nada.
 */
object KMapLiveAxes {
    private class Live(val values: IntArray, val session: Long)
    @Volatile private var live: Live? = null
    /** Sessão USB vigente (0 = sem cabo). O serviço liga; nulo (testes puros) = a leitura não expira sozinha. */
    @Volatile var sessionProbe: (() -> Long)? = null

    fun update(values: IntArray, session: Long = 0L) {
        if (com.omegas.prohub.autocal.KRpmBinsCore.validateVector(values) == null) live = Live(values.copyOf(), session)
    }

    /** Retrato de parâmetros da conexão (GIRI_PER_K lido junto com o resto). Leitura ruim não apaga a que já existe. */
    fun fromSnapshot(snapshot: JSONObject, session: Long) {
        val item = snapshot.optJSONObject("params")?.optJSONObject("GIRI_PER_K") ?: return
        val values = item.optJSONArray("values") ?: return
        if (item.optString("state") == "OK") update(IntArray(values.length()) { values.optInt(it) }, session)
    }

    fun clear() { live = null }

    private fun current(): IntArray? = live?.let { l -> val probe = sessionProbe; if (probe == null || probe() == l.session) l.values else null }

    fun source(): String = if (current() != null) "CENTRAL" else "PADRAO"

    fun rpmBins(): IntArray = current()?.copyOf() ?: KMapPhysicalAxes.rpmBins()

    fun json(): JSONObject = KMapPhysicalAxes.json()
        .put("rpmBins", JSONArray(rpmBins().toList()))
        .put("rpmBinsSource", source())
        .put("factoryRpmBins", JSONArray(KMapPhysicalAxes.rpmBins().toList()))
}
