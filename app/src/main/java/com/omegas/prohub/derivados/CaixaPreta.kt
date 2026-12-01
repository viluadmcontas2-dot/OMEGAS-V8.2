package com.omegas.prohub.derivados

import org.json.JSONObject

/**
 * Caixa-preta reproduzível: uma linha JSON por evento, MP48 e OBD no mesmo relógio (monoNs).
 * O mesmo formato das capturas ao vivo. Relê e devolve os bytes; não inventa valor ausente.
 */
object CaixaPreta {
    fun linha(tipo: String, detalhe: JSONObject): String =
        JSONObject().put("k", tipo).put("d", detalhe).toString()

    fun linhaMp48(monoNs: Long, hex: String): String =
        linha("mp48", JSONObject().put("monoNs", monoNs).put("hex", hex))

    fun linhaObd(monoNs: Long, pid: String, valor: Double?, cru: String): String {
        val d = JSONObject().put("monoNs", monoNs).put("pid", pid).put("raw", cru)
        if (valor == null || !valor.isFinite()) d.put("value", JSONObject.NULL) else d.put("value", valor)
        return linha("obd", d)
    }

    data class Evento(val tipo: String, val monoNs: Long, val hex: String?, val pid: String?, val valor: Double?)

    fun ler(texto: String): List<Evento> = texto.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .map { linha ->
            val j = JSONObject(linha)
            val d = j.getJSONObject("d")
            val valor = if (!d.has("value") || d.isNull("value")) null else d.getDouble("value")
            Evento(
                tipo = j.getString("k"),
                monoNs = d.optLong("monoNs"),
                hex = d.optString("hex").takeIf { it.isNotBlank() },
                pid = d.optString("pid").takeIf { it.isNotBlank() },
                valor = valor,
            )
        }
        .toList()
}
