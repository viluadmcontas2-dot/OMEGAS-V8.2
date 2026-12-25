package com.omegas.prohub.autocal

import org.json.JSONObject
import kotlin.math.abs

/**
 * Próximo melhor passo: UMA condição de gasolina que destrava o maior número de leituras de GNV já guardadas e ainda
 * sem comparação própria. Só leitura: não fala com a ECU e não grava nada. Desconhecido é null (nunca 0).
 * Nunca pede acelerar forte, velocidade nem toque na tela: MAP > 0,60 bar e giros >= 3000 ficam de fora.
 * Prova no replay: tools/sessoes/prova_proximo_passo.py (mesmas zonas).
 */
object NextLearningStep {
    private data class Zone(
        val id: String, val rpmFrom: Double, val rpmTo: Double, val mapFrom: Double, val mapTo: Double, val how: String,
    ) {
        fun has(o: EquivalenceLedger.Obs) = o.rpm >= rpmFrom && o.rpm < rpmTo && o.map >= mapFrom && o.map < mapTo
    }

    private val zones: List<Zone> =
        listOf(Zone("LENTA", 0.0, 1200.0, 0.20, 0.60, "Carro parado, em ponto morto, na gasolina, motor quente.")) +
            listOf(1500, 2100, 2700).flatMap { rpm ->
                listOf(Triple("LEVE", 0.30 to 0.45, "pé bem leve"), Triple("NORMAL", 0.45 to 0.60, "pé normal"))
                    .map { (name, map, foot) ->
                        Zone("G${rpm}_$name", rpm - 300.0, rpm + 300.0, map.first, map.second,
                            "Rode na gasolina, motor quente, giros do motor perto de $rpm, $foot.")
                    }
            }

    fun next(petrol: Collection<EquivalenceLedger.Obs>, gas: Collection<EquivalenceLedger.Obs>): JSONObject {
        if (gas.isEmpty()) return none("SEM_GNV_GUARDADO")
        val grid = petrol.groupBy { EquivalenceLedger.cellKey(it.rpm, it.map) }
        // Leituras de GNV com menos de 2 gasolinas próprias na janela de casamento, com quantas faltam para cada uma.
        val open = gas.mapNotNull { g ->
            var matches = 0
            for (dr in -1..1) for (dm in -1..1) {
                val key = EquivalenceLedger.cellKey(g.rpm + dr * EquivalenceLedger.MATCH_RPM, g.map + dm * EquivalenceLedger.MATCH_MAP)
                grid[key]?.forEach {
                    if (abs(it.rpm - g.rpm) <= EquivalenceLedger.MATCH_RPM && abs(it.map - g.map) <= EquivalenceLedger.MATCH_MAP) matches++
                }
            }
            if (matches >= 2) null else g to 2 - matches
        }
        if (open.isEmpty()) return none("TUDO_COMPARADO")
        val (zone, readings) = zones.map { z -> z to open.filter { z.has(it.first) } }
            .filter { it.second.isNotEmpty() }
            .sortedWith(compareByDescending<Pair<Zone, List<Pair<EquivalenceLedger.Obs, Int>>>> { it.second.size }.thenBy { it.first.id })
            .firstOrNull() ?: return none("SEM_CONDICAO_SEGURA")
        // "Até": leituras vizinhas podem servir a mais de uma região e reduzir a conta.
        val missing = readings.groupBy { EquivalenceLedger.cellKey(it.first.rpm, it.first.map) }
            .values.sumOf { cell -> cell.maxOf { it.second } }
        return JSONObject()
            .put("condition", zone.id)
            .put("fuel", "GASOLINA")
            .put("rpmFrom", zone.rpmFrom).put("rpmTo", zone.rpmTo)
            .put("mapFrom", zone.mapFrom).put("mapTo", zone.mapTo)
            .put("missingReadings", missing)
            .put("gnvReadings", readings.size)
            .put("text", "${zone.how} Faltam até $missing leituras.")
            .put("reason", "GNV_SEM_GASOLINA")
    }

    private fun none(reason: String) = JSONObject()
        .put("condition", JSONObject.NULL)
        .put("missingReadings", JSONObject.NULL)
        .put("gnvReadings", JSONObject.NULL)
        .put("text", JSONObject.NULL)
        .put("reason", reason)
}
