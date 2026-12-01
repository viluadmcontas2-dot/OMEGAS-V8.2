package com.omegas.prohub.derivados

import org.json.JSONObject
import java.io.File
import kotlin.math.round

/**
 * Fonte única das constantes medidas (omegas-constants.json).
 * O arquivo no classpath é a autoridade; este objeto só lê.
 */
object ConstantesOmegas {
    val raiz: JSONObject by lazy { JSONObject(texto()) }

    fun texto(): String {
        val peloClasspath = ConstantesOmegas::class.java.classLoader
            ?.getResourceAsStream("omegas-constants.json")
        if (peloClasspath != null) return peloClasspath.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val candidatos = listOf(
            "app/src/main/resources/omegas-constants.json",
            "src/main/resources/omegas-constants.json",
        )
        for (caminho in candidatos) {
            val arquivo = File(caminho)
            if (arquivo.isFile) return arquivo.readText(Charsets.UTF_8)
        }
        error("omegas-constants.json não encontrado")
    }

    fun recurso(nome: String): String {
        val fluxo = ConstantesOmegas::class.java.classLoader?.getResourceAsStream(nome)
        if (fluxo != null) return fluxo.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val candidatos = listOf("app/src/main/resources/$nome", "src/main/resources/$nome")
        for (caminho in candidatos) {
            val arquivo = File(caminho)
            if (arquivo.isFile) return arquivo.readText(Charsets.UTF_8)
        }
        error("$nome não encontrado")
    }

    val ntcCrus: IntArray by lazy {
        val arr = raiz.getJSONObject("tabela_ntc_central").getJSONArray("ECU_TEMP_0x008B")
        IntArray(arr.length()) { arr.getInt(it) }
    }

    val ntcCelsius: DoubleArray by lazy {
        val arr = raiz.getJSONObject("tabela_ntc_central").getJSONArray("T_C")
        DoubleArray(arr.length()) { arr.getDouble(it) }
    }

    val gasA: Double by lazy { raiz.getJSONObject("gas_vs_pedido").getJSONObject("simples").getDouble("a") }
    val gasB: Double by lazy { raiz.getJSONObject("gas_vs_pedido").getJSONObject("simples").getDouble("b") }

    val gnvM3PorUnidade: Pair<Double, Double> by lazy {
        val arr = raiz.getJSONObject("gnv").getJSONArray("m3_por_unidade_b13_21_a_252")
        arr.getDouble(0) to arr.getDouble(1)
    }

    val gnvReservaM3: Pair<Double, Double> by lazy {
        val arr = raiz.getJSONObject("gnv").getJSONArray("reserva_m3_com_b13_saturado")
        arr.getDouble(0) to arr.getDouble(1)
    }

    /** R² mínimo nas duas direções. Abaixo de 0,75 o valor não é exibido. */
    fun statusCruzado(bloco: String, alvo: String): String {
        val item = raiz.getJSONObject(bloco).optJSONObject(alvo) ?: return "ABERTO"
        val dirs = item.keys()
        var menor = Double.POSITIVE_INFINITY
        var algum = false
        while (dirs.hasNext()) {
            val dir = item.getJSONObject(dirs.next())
            val r2 = when {
                dir.has("R2") && !dir.isNull("R2") -> dir.getDouble("R2")
                dir.has("arvore_R2") && !dir.isNull("arvore_R2") -> dir.getDouble("arvore_R2")
                else -> Double.NaN
            }
            if (!r2.isNaN()) {
                algum = true
                if (r2 < menor) menor = r2
            }
        }
        if (!algum) return "ABERTO"
        return when {
            menor >= 0.95 -> "MEDIDO"
            menor >= 0.75 -> "INDICIO"
            else -> "ABERTO"
        }
    }
}

/** Interpolação da tabela NTC da central (ECU_TEMP, decrescente). */
object TabelaNtc {
    fun celsius(cru: Int): Double {
        require(cru in 0..255) { "cru fora de 0..255: $cru" }
        val crus = ConstantesOmegas.ntcCrus
        val temps = ConstantesOmegas.ntcCelsius
        require(crus.size == temps.size && crus.size >= 2)
        if (cru >= crus.first()) return temps.first()
        if (cru <= crus.last()) return temps.last()
        for (i in 0 until crus.size - 1) {
            val alto = crus[i]
            val baixo = crus[i + 1]
            if (cru <= alto && cru >= baixo) {
                if (alto == baixo) return temps[i]
                val fracao = (alto - cru).toDouble() / (alto - baixo).toDouble()
                return temps[i] + fracao * (temps[i + 1] - temps[i])
            }
        }
        return temps.last()
    }

    fun celsiusArredondado(cru: Int): Int = round(celsius(cru)).toInt()
}
