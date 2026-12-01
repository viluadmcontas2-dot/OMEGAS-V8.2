package com.omegas.prohub.derivados

import org.json.JSONObject

/** Nomes dos grupos de leitura que os catálogos tinham e o código ainda não nomeava. */
object CatalogoLeitura {
    data class Grupo(val tipo: String, val addr: String, val idx: Double?, val nome: String)

    val grupos: List<Grupo> by lazy {
        val raiz = JSONObject(ConstantesOmegas.recurso("catalogo-leitura.json"))
        val arr = raiz.getJSONArray("grupos")
        List(arr.length()) { i ->
            val g = arr.getJSONObject(i)
            Grupo(
                tipo = g.getString("tipo"),
                addr = g.getString("addr"),
                idx = if (g.isNull("idx")) null else g.getDouble("idx"),
                nome = g.getString("nome"),
            )
        }
    }
}
