package com.omegas.prohub.calibration

import org.json.JSONArray
import org.json.JSONObject

/**
 * Bins de RPM do mapa K LIDOS DA CENTRAL (GIRI_PER_K 0x003D), quando houver leitura válida nesta execução do app.
 * Sem leitura: cai no padrão KMapPhysicalAxes (que continua sendo o contrato imutável de fábrica).
 * Só a tela do mapa e o histórico de células usam isto; aprendizado e sugestões continuam no padrão (lacuna documentada
 * em docs/omegas_raio_x.md). Nunca escreve nada.
 */
object KMapLiveAxes {
    @Volatile private var live: IntArray? = null

    fun update(values: IntArray) {
        if (com.omegas.prohub.autocal.KRpmBinsCore.validateVector(values) == null) live = values.copyOf()
    }

    fun clear() { live = null }

    fun source(): String = if (live != null) "CENTRAL" else "PADRAO"

    fun rpmBins(): IntArray = live?.copyOf() ?: KMapPhysicalAxes.rpmBins()

    fun json(): JSONObject = KMapPhysicalAxes.json()
        .put("rpmBins", JSONArray(rpmBins().toList()))
        .put("rpmBinsSource", source())
        .put("factoryRpmBins", JSONArray(KMapPhysicalAxes.rpmBins().toList()))
}
