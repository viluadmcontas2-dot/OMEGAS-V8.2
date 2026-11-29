package com.omegas.prohub.autocal

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Aprende, de qualquer carro, a EQUIVALÊNCIA gás × gasolina só com dois sinais que toda central MP48 entrega:
 * tempo de injeção que a central pede (gasolina) e pressão do coletor (MAP), com a rotação para separar situações iguais.
 * Com o MESMO ar (mesma faixa de MAP e de rotação) a central pede um tempo; se no gás ela pede MENOS, o gás está mais rico do que ela espera.
 * q = tempo_gás ÷ tempo_gasolina. Nada é fixo para um carro: faixas vêm de constantes físicas gerais e os limites de qualidade são relativos.
 * Só PROPÕE: nunca grava na central. Confiança vem de duas metades independentes no tempo (reprodutibilidade), não de palpite.
 */
class EquivalenceLearner(private val file: File?) {
    private class Cell(var n: Long = 0, var mean: Double = 0.0, var m2: Double = 0.0) {
        fun add(x: Double) { n++; val d = x - mean; mean += d / n; m2 += d * (x - mean) }
        val variance: Double get() = if (n > 1) m2 / (n - 1) else 0.0
    }

    // chave: combustível(0 gasolina, 1 gás) | metade(0/1) | faixa de MAP | faixa de rotação
    private val cells = HashMap<String, Cell>()
    private var accepted = 0L
    private var lastPersistMs = 0L

    init { load() }

    @Synchronized
    fun offer(rpm: Int, mapBar: Double, petrolMs: Double, fuel: String, rpmPerCycle: Int, nowMs: Long) {
        val f = when (fuel) { "GASOLINA" -> 0; "GNV" -> 1; else -> return }          // corte, transição e desconhecido não entram
        if (rpm < MIN_RPM || petrolMs < MIN_PETROL_MS || mapBar <= 0.0) return
        if (abs(rpmPerCycle) > STEADY_FRACTION * rpm) return                          // só regime estável (queda/subida relativa à rotação)
        val half = ((nowMs / HALF_MS) % 2).toInt()
        val key = "$f|$half|${floor(mapBar / MAP_BIN).toInt()}|${rpm / RPM_BIN}"
        cells.getOrPut(key) { Cell() }.add(petrolMs)
        accepted++
        if (nowMs - lastPersistMs > PERSIST_MS) { lastPersistMs = nowMs; persist() }
    }

    private data class Band(var w: Double = 0.0, var q: Double = 0.0, var v: Double = 0.0, var t: Double = 0.0, var cells: Int = 0)

    private fun cell(f: Int, h: Int, m: Int, r: Int) = cells["$f|$h|$m|$r"]

    /** Une as duas metades de uma célula (para a estimativa total). */
    private fun merged(f: Int, m: Int, r: Int): Cell? {
        val a = cell(f, 0, m, r); val b = cell(f, 1, m, r)
        if (a == null && b == null) return null
        val out = Cell()
        for (c in listOfNotNull(a, b)) {
            val n = out.n + c.n; val d = c.mean - out.mean
            val m2 = out.m2 + c.m2 + d * d * out.n * c.n / n
            out.mean = (out.mean * out.n + c.mean * c.n) / n; out.m2 = m2; out.n = n
        }
        return out
    }

    private fun band(m: Int, half: Int?): Band {
        val bd = Band(); var num = 0.0; var vnum = 0.0; var tnum = 0.0
        val rpms = cells.keys.mapNotNull { it.split("|").getOrNull(3)?.toIntOrNull() }.toSet()
        for (r in rpms) {
            val g = if (half == null) merged(1, m, r) else cell(1, half, m, r)
            val p = if (half == null) merged(0, m, r) else cell(0, half, m, r)
            if (g == null || p == null || g.n < MIN_CELL || p.n < MIN_CELL || p.mean <= 0.0) continue
            val w = min(g.n, p.n).toDouble()
            val q = g.mean / p.mean
            val rel = g.variance / (g.n * g.mean * g.mean) + p.variance / (p.n * p.mean * p.mean)
            num += w * q; vnum += w * w * q * q * rel; tnum += w * p.mean; bd.w += w; bd.cells++
        }
        if (bd.w > 0) { bd.q = num / bd.w; bd.v = vnum / (bd.w * bd.w); bd.t = tnum / bd.w }
        return bd
    }

    /** Foto pronta para a tela: uma linha por faixa de MAP com q, margem de erro, reprodutibilidade e confiança. */
    @Synchronized
    fun snapshot(): JSONObject {
        val mapBins = cells.keys.mapNotNull { it.split("|").getOrNull(2)?.toIntOrNull() }.toSortedSet()
        val rows = JSONArray()
        for (m in mapBins) {
            val all = band(m, null)
            if (all.w < MIN_BAND_WEIGHT) continue
            val a = band(m, 0); val b = band(m, 1)
            val sd = sqrt(all.v); val lo = all.q - 1.96 * sd; val hi = all.q + 1.96 * sd
            val halfDiff = if (a.w > 0 && b.w > 0) abs(a.q - b.q) else Double.NaN
            val different = lo > 1.0 || hi < 1.0
            val conf = when {
                !different -> "SEM_DIFERENCA"
                !halfDiff.isNaN() && halfDiff <= 0.03 && all.w >= 150 -> "ALTA"
                !halfDiff.isNaN() && halfDiff <= 0.06 && all.w >= 100 -> "MEDIA"
                else -> "BAIXA"
            }
            rows.put(JSONObject().put("mapBar", (m + 0.5) * MAP_BIN).put("petrolMs", all.t).put("q", all.q)
                .put("lo", lo).put("hi", hi).put("samples", all.w.toLong()).put("cells", all.cells)
                .put("halfDiff", if (halfDiff.isNaN()) JSONObject.NULL else halfDiff).put("confidence", conf)
                .put("deltaPct", (all.q - 1.0) * 100.0))
        }
        var gnv = 0L; var gas = 0L
        for ((k, c) in cells) if (k.startsWith("1|")) gnv += c.n else gas += c.n
        return JSONObject().put("schema", "equivalence-v1").put("frames", accepted).put("gnvSamples", gnv).put("petrolSamples", gas)
            .put("rows", rows)
    }

    @Synchronized
    fun persist() {
        val f = file ?: return
        runCatching {
            val o = JSONObject()
            for ((k, c) in cells) o.put(k, JSONArray().put(c.n).put(c.mean).put(c.m2))
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(JSONObject().put("accepted", accepted).put("cells", o).toString())
            tmp.renameTo(f)
        }
    }

    private fun load() {
        val f = file ?: return
        runCatching {
            if (!f.exists()) return
            val root = JSONObject(f.readText()); accepted = root.optLong("accepted")
            val o = root.getJSONObject("cells")
            for (k in o.keys()) { val a = o.getJSONArray(k); cells[k] = Cell(a.getLong(0), a.getDouble(1), a.getDouble(2)) }
        }
    }

    companion object {
        const val MAP_BIN = 0.05            // bar
        const val RPM_BIN = 500             // rpm
        const val HALF_MS = 120_000L        // blocos alternados de 2 min para medir reprodutibilidade
        const val MIN_RPM = 500
        const val MIN_PETROL_MS = 0.3
        const val STEADY_FRACTION = 0.008   // |queda ou subida de rotação por ciclo| ≤ 0,8 % da rotação
        const val MIN_CELL = 25L
        const val MIN_BAND_WEIGHT = 50.0
        const val PERSIST_MS = 60_000L
    }
}
