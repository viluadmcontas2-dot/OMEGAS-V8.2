package com.omegas.prohub.diagnostico

import org.json.JSONObject
import java.io.File
import kotlin.math.floor
import kotlin.math.sqrt

/**
 * Estatística incremental de Welford (média, variância amostral e desvio padrão em uma passada).
 */
class WelfordStat(
    var n: Long = 0L,
    var mean: Double = 0.0,
    var m2: Double = 0.0,
) {
    fun add(x: Double) {
        if (!x.isFinite()) return
        n += 1L
        val delta = x - mean
        mean += delta / n
        val delta2 = x - mean
        m2 += delta * delta2
    }

    fun variance(): Double = if (n > 1L) m2 / (n - 1L) else 0.0

    fun stdDev(): Double = sqrt(variance().coerceAtLeast(0.0))

    fun zScore(x: Double): Double? {
        if (n < 5L || !x.isFinite()) return null
        val sd = stdDev()
        if (sd < 1e-6) return null
        return (x - mean) / sd
    }

    fun toJson(): JSONObject = JSONObject()
        .put("n", n)
        .put("mean", mean)
        .put("m2", m2)

    companion object {
        fun fromJson(o: JSONObject?): WelfordStat {
            if (o == null) return WelfordStat()
            return WelfordStat(
                n = o.optLong("n", 0L),
                mean = o.optDouble("mean", 0.0),
                m2 = o.optDouble("m2", 0.0),
            )
        }
    }
}

/**
 * Linha de base da GASOLINA aprendida das próprias sessões do aparelho (algoritmo de Welford
 * por célula `rpm × MAP`, passos de 250 rpm × 0,05 bar). Salva em disco e recarregada entre sessões.
 */
class GasolineBaselineStore(private val file: File? = null) {
    class Cell(
        val rpmDrop: WelfordStat = WelfordStat(),
        val o2V: WelfordStat = WelfordStat(),
        val petrolMs: WelfordStat = WelfordStat(),
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("rpmDrop", rpmDrop.toJson())
            .put("o2V", o2V.toJson())
            .put("petrolMs", petrolMs.toJson())

        companion object {
            fun fromJson(o: JSONObject?): Cell {
                if (o == null) return Cell()
                return Cell(
                    rpmDrop = WelfordStat.fromJson(o.optJSONObject("rpmDrop")),
                    o2V = WelfordStat.fromJson(o.optJSONObject("o2V")),
                    petrolMs = WelfordStat.fromJson(o.optJSONObject("petrolMs")),
                )
            }
        }
    }

    private val lock = Any()
    private val cells = LinkedHashMap<String, Cell>()
    private var totalObservations = 0L

    init {
        load()
    }

    fun cellKey(rpm: Double, mapBar: Double): String {
        val rBin = ((rpm / RPM_STEP).toInt().coerceAtLeast(0)) * RPM_STEP
        val mBin = (floor(mapBar / MAP_STEP_BAR).toInt().coerceAtLeast(0)) * 5
        return "$rBin|$mBin"
    }

    fun observe(frame: DiagnosticoFrame) {
        if (frame.fuelState != "GASOLINA") return
        val rpm = frame.effectiveRpm ?: return
        val mapBar = frame.effectiveMapBar ?: return
        if (rpm < 500.0 || mapBar <= 0.10) return
        val water = frame.effectiveWaterC
        if (water != null && water < 60.0) return

        val key = cellKey(rpm, mapBar)
        synchronized(lock) {
            val c = cells.getOrPut(key) { Cell() }
            if (frame.hasMp48) {
                c.rpmDrop.add(frame.rpmPerCycle.toDouble())
                if (frame.petrolMs > 0.2) {
                    c.petrolMs.add(frame.petrolMs)
                }
            }
            frame.obdO2B1S1V?.let { o2 -> c.o2V.add(o2) }
            totalObservations++
        }
    }

    fun compare(
        rpm: Double,
        mapBar: Double,
        rpmDrop: Double? = null,
        o2V: Double? = null,
        petrolMs: Double? = null,
    ): JSONObject? {
        val key = cellKey(rpm, mapBar)
        val cell = synchronized(lock) { cells[key] } ?: return null
        if (cell.petrolMs.n < 3L && cell.o2V.n < 3L && cell.rpmDrop.n < 3L) return null

        val out = JSONObject()
            .put("cellKey", key)
            .put("gasolineSamples", maxOf(cell.petrolMs.n, cell.o2V.n, cell.rpmDrop.n))

        if (petrolMs != null && cell.petrolMs.n >= 3L) {
            out.put("gasolinePetrolMsMean", cell.petrolMs.mean)
                .put("gasolinePetrolMsStd", cell.petrolMs.stdDev())
                .put("petrolMsDelta", petrolMs - cell.petrolMs.mean)
                .put("petrolMsZ", cell.petrolMs.zScore(petrolMs) ?: JSONObject.NULL)
        }
        if (o2V != null && cell.o2V.n >= 3L) {
            out.put("gasolineO2Mean", cell.o2V.mean)
                .put("gasolineO2Std", cell.o2V.stdDev())
                .put("o2Delta", o2V - cell.o2V.mean)
                .put("o2Z", cell.o2V.zScore(o2V) ?: JSONObject.NULL)
        }
        if (rpmDrop != null && cell.rpmDrop.n >= 3L) {
            out.put("gasolineRpmDropMean", cell.rpmDrop.mean)
                .put("gasolineRpmDropStd", cell.rpmDrop.stdDev())
                .put("rpmDropDelta", rpmDrop - cell.rpmDrop.mean)
                .put("rpmDropZ", cell.rpmDrop.zScore(rpmDrop) ?: JSONObject.NULL)
        }
        return out
    }

    fun summaryJson(): JSONObject = synchronized(lock) {
        JSONObject()
            .put("schema", "omegas-gasoline-baseline-v1")
            .put("cellCount", cells.size)
            .put("totalObservations", totalObservations)
    }

    fun toFullJson(): JSONObject = synchronized(lock) {
        val cellsObj = JSONObject()
        for ((k, v) in cells) {
            cellsObj.put(k, v.toJson())
        }
        JSONObject()
            .put("schema", "omegas-gasoline-baseline-v1")
            .put("totalObservations", totalObservations)
            .put("cells", cellsObj)
    }

    fun save(targetFile: File? = file) {
        val f = targetFile ?: return
        val payload = toFullJson().toString()
        runCatching {
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, ".${f.name}.tmp")
            tmp.writeText(payload, Charsets.UTF_8)
            if (!tmp.renameTo(f)) {
                tmp.copyTo(f, overwrite = true)
                tmp.delete()
            }
        }
    }

    fun load(sourceFile: File? = file) {
        val f = sourceFile ?: return
        if (!f.isFile) return
        runCatching {
            val root = JSONObject(f.readText(Charsets.UTF_8))
            synchronized(lock) {
                totalObservations = root.optLong("totalObservations", 0L)
                cells.clear()
                val cellsObj = root.optJSONObject("cells") ?: return@synchronized
                for (k in cellsObj.keys()) {
                    cells[k] = Cell.fromJson(cellsObj.optJSONObject(k))
                }
            }
        }
    }

    companion object {
        const val RPM_STEP = 250
        const val MAP_STEP_BAR = 0.05
    }
}
