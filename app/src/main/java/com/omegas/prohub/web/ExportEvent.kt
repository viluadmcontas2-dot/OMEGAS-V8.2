package com.omegas.prohub.web

import org.json.JSONObject

/** Aviso à tela de que uma exportação terminou. O detalhe é JSON montado pelo JSONObject, nunca por concatenação. */
internal fun exportEventScript(ok: Boolean, name: String, error: String): String {
    val detail = JSONObject().put("ok", ok).put("name", name).put("error", error)
    return "window.dispatchEvent(new CustomEvent('omegas-export',{detail:$detail}))"
}
