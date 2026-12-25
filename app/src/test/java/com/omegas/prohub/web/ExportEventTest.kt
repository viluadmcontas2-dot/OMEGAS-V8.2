package com.omegas.prohub.web

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Evento 'omegas-export': nome e erro com aspas, barra ou quebra de linha não quebram o JavaScript. */
class ExportEventTest {
    private fun detail(js: String) = JSONObject(js.substringAfter("{detail:").substringBeforeLast("}))"))

    @Test fun detalhe_sai_inteiro_mesmo_com_caracteres_especiais() {
        val name = "viagem \"boa\" / casa\n'2'.zip"
        val js = exportEventScript(true, name, "")
        assertTrue(js, js.startsWith("window.dispatchEvent(new CustomEvent('omegas-export',{detail:{"))
        assertFalse(js.contains('\n'))
        assertEquals(name, detail(js).getString("name"))
        assertTrue(detail(js).getBoolean("ok"))
        val failed = detail(exportEventScript(false, "", "sem \"espaço\"\n</script>"))
        assertFalse(failed.getBoolean("ok"))
        assertEquals("sem \"espaço\"\n</script>", failed.getString("error"))
    }
}
