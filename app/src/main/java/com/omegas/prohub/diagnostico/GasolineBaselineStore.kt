package com.omegas.prohub.diagnostico

import org.json.JSONObject
import java.io.File
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sqrt

/**
 * Estatística incremental de Welford (média, variância amostral e desvio padrão em uma passada),
 * com fusão exata (Chan/Pébay) para combinar sessões/aparelhos sem perder precisão.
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

    fun copy(): WelfordStat = WelfordStat(n, mean, m2)

    fun merge(other: WelfordStat): WelfordStat {
        if (n == 0L) return other.copy()
        if (other.n == 0L) return copy()
        val total = n + other.n
        val delta = other.mean - mean
        val newMean = mean + delta * (other.n.toDouble() / total.toDouble())
        val newM2 = m2 + other.m2 + delta * delta * (n.toDouble() * other.n.toDouble() / total.toDouble())
        return WelfordStat(total, newMean, newM2)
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
 * Linha de base da GASOLINA aprendida online por Welford em células `rpm × MAP × faixa de temperatura`
 * (250 rpm × 0,05 bar). Alimenta cada linha de GNV com `petrol_ms` esperado, O2, trims, torque,
 * estabilidade de RPM e equivalência efetiva (`gas_ms / petrol_ref_ms`) vs K aplicado.
 */
class GasolineBaselineStore(private val file: File? = null) {
    class Cell(
        val rpmDrop: WelfordStat = WelfordStat(),
        val o2V: WelfordStat = WelfordStat(),
        val petrolMs: WelfordStat = WelfordStat(),
        val stftPct: WelfordStat = WelfordStat(),
        val ltftPct: WelfordStat = WelfordStat(),
        val torqueNm: WelfordStat = WelfordStat(),
        val rpmValue: WelfordStat = WelfordStat(),
        var o2Poor: Long = 0L,
        var o2Rich: Long = 0L,
        var o2Total: Long = 0L,
    ) {
        fun merge(other: Cell): Cell = Cell(
            rpmDrop = rpmDrop.merge(other.rpmDrop),
            o2V = o2V.merge(other.o2V),
            petrolMs = petrolMs.merge(other.petrolMs),
            stftPct = stftPct.merge(other.stftPct),
            ltftPct = ltftPct.merge(other.ltftPct),
            torqueNm = torqueNm.merge(other.torqueNm),
            rpmValue = rpmValue.merge(other.rpmValue),
            o2Poor = o2Poor + other.o2Poor,
            o2Rich = o2Rich + other.o2Rich,
            o2Total = o2Total + other.o2Total,
        )

        fun toJson(): JSONObject = JSONObject()
            .put("rpmDrop", rpmDrop.toJson())
            .put("o2V", o2V.toJson())
            .put("petrolMs", petrolMs.toJson())
            .put("stftPct", stftPct.toJson())
            .put("ltftPct", ltftPct.toJson())
            .put("torqueNm", torqueNm.toJson())
            .put("rpmValue", rpmValue.toJson())
            .put("o2Poor", o2Poor)
            .put("o2Rich", o2Rich)
            .put("o2Total", o2Total)

        companion object {
            fun fromJson(o: JSONObject?): Cell {
                if (o == null) return Cell()
                return Cell(
                    rpmDrop = WelfordStat.fromJson(o.optJSONObject("rpmDrop")),
                    o2V = WelfordStat.fromJson(o.optJSONObject("o2V")),
                    petrolMs = WelfordStat.fromJson(o.optJSONObject("petrolMs")),
                    stftPct = WelfordStat.fromJson(o.optJSONObject("stftPct")),
                    ltftPct = WelfordStat.fromJson(o.optJSONObject("ltftPct")),
                    torqueNm = WelfordStat.fromJson(o.optJSONObject("torqueNm")),
                    rpmValue = WelfordStat.fromJson(o.optJSONObject("rpmValue")),
                    o2Poor = o.optLong("o2Poor", 0L),
                    o2Rich = o.optLong("o2Rich", 0L),
                    o2Total = o.optLong("o2Total", 0L),
                )
            }
        }
    }

    private val lock = Any()
    private val cells = LinkedHashMap<String, Cell>()
    private val tempCells = LinkedHashMap<String, Cell>()
    private var totalObservations = 0L

    init {
        load()
    }

    fun cellKey(rpm: Double, mapBar: Double): String {
        val rBin = ((rpm / RPM_STEP).toInt().coerceAtLeast(0)) * RPM_STEP
        val mBin = (floor(mapBar / MAP_STEP_BAR).toInt().coerceAtLeast(0)) * 5
        return "$rBin|$mBin"
    }

    fun tempBand(waterC: Double?): String = when {
        waterC == null || !waterC.isFinite() -> "DESC"
        waterC < 65.0 -> "FRIO"
        waterC < 80.0 -> "MORNO"
        else -> "QUENTE"
    }

    fun tempCellKey(rpm: Double, mapBar: Double, waterC: Double?): String =
        "${cellKey(rpm, mapBar)}|${tempBand(waterC)}"

    fun observe(frame: DiagnosticoFrame) = observe(frame, torqueNm = null)

    fun observe(frame: DiagnosticoFrame, torqueNm: Double? = null) {
        if (frame.fuelState != "GASOLINA") return
        val rpm = frame.effectiveRpm ?: return
        val mapBar = frame.effectiveMapBar ?: return
        if (rpm < 500.0 || mapBar <= 0.10) return
        val water = frame.effectiveWaterC
        if (water != null && water < 60.0) return

        val key = cellKey(rpm, mapBar)
        val tKey = tempCellKey(rpm, mapBar, water)

        fun updateCell(c: Cell) {
            c.rpmValue.add(rpm)
            if (frame.hasMp48) {
                c.rpmDrop.add(frame.rpmPerCycle.toDouble())
                if (frame.petrolMs > 0.2) c.petrolMs.add(frame.petrolMs)
            }
            frame.obdO2B1S1V?.let { o2 ->
                c.o2V.add(o2)
                c.o2Total++
                if (o2 < 0.20) c.o2Poor++
                else if (o2 > 0.80) c.o2Rich++
            }
            frame.obdStftPct?.let { c.stftPct.add(it) }
            frame.obdLtftPct?.let { c.ltftPct.add(it) }
            torqueNm?.let { if (it.isFinite()) c.torqueNm.add(it) }
        }

        synchronized(lock) {
            updateCell(cells.getOrPut(key) { Cell() })
            updateCell(tempCells.getOrPut(tKey) { Cell() })
            totalObservations++
        }
    }

    fun evaluateGnvLine(
        frame: DiagnosticoFrame,
        kApplied: Double?,
        @Suppress("UNUSED_PARAMETER") torqueNm: Double? = null,
    ): GasolineLineReference? {
        if (frame.fuelState != "GNV") return null
        val rpm = frame.effectiveRpm ?: return null
        val mapBar = frame.effectiveMapBar ?: return null
        if (rpm < 500.0 || mapBar <= 0.10) return null

        val key = cellKey(rpm, mapBar)
        val tKey = tempCellKey(rpm, mapBar, frame.effectiveWaterC)
        val (usedKey, cell) = synchronized(lock) {
            val tc = tempCells[tKey]
            if (tc != null && tc.petrolMs.n >= 5L) tKey to tc
            else (cells[key]?.let { key to it }) ?: return null
        }

        val refN = maxOf(cell.petrolMs.n, cell.o2V.n, cell.torqueNm.n)
        if (refN == 0L) return null

        val refPetrol = if (cell.petrolMs.n >= 3L) cell.petrolMs.mean else null
        val equivEff = if (frame.gasMs != null && frame.gasMs > 0.0 && refPetrol != null && refPetrol > 0.2) {
            frame.gasMs / refPetrol
        } else null

        val kDevPct = if (refPetrol != null && refPetrol > 0.2 && frame.petrolMs > 0.2) {
            ((frame.petrolMs / refPetrol) - 1.0) * 100.0
        } else null
        val kOff = refN >= 10L && kDevPct != null && abs(kDevPct) >= 5.0

        return GasolineLineReference(
            cellKey = usedKey,
            n = refN,
            petrolRefMs = refPetrol,
            o2RefV = if (cell.o2V.n >= 3L) cell.o2V.mean else null,
            stftRefPct = if (cell.stftPct.n >= 3L) cell.stftPct.mean else null,
            ltftRefPct = if (cell.ltftPct.n >= 3L) cell.ltftPct.mean else null,
            torqueRefNm = if (cell.torqueNm.n >= 3L) cell.torqueNm.mean else null,
            rpmStdRef = if (cell.rpmValue.n >= 3L) cell.rpmValue.stdDev() else null,
            equivEffective = equivEff,
            kApplied = kApplied,
            kDeviationPct = kDevPct,
            kOffFlag = kOff,
        )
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

    fun merge(other: GasolineBaselineStore) {
        val otherRoot = other.toFullJson()
        val otherCells = otherRoot.optJSONObject("cells") ?: JSONObject()
        val otherTemp = otherRoot.optJSONObject("tempCells") ?: JSONObject()
        val otherObs = otherRoot.optLong("totalObservations", 0L)
        synchronized(lock) {
            for (k in otherCells.keys()) {
                val parsed = Cell.fromJson(otherCells.optJSONObject(k))
                val existing = cells[k]
                cells[k] = existing?.merge(parsed) ?: parsed
            }
            for (k in otherTemp.keys()) {
                val parsed = Cell.fromJson(otherTemp.optJSONObject(k))
                val existing = tempCells[k]
                tempCells[k] = existing?.merge(parsed) ?: parsed
            }
            totalObservations += otherObs
        }
    }

    fun summaryJson(): JSONObject = synchronized(lock) {
        JSONObject()
            .put("schema", SCHEMA_V2)
            .put("cellCount", cells.size)
            .put("tempCellCount", tempCells.size)
            .put("totalObservations", totalObservations)
    }

    fun toFullJson(): JSONObject = synchronized(lock) {
        val cellsObj = JSONObject()
        for ((k, v) in cells) cellsObj.put(k, v.toJson())
        val tempObj = JSONObject()
        for ((k, v) in tempCells) tempObj.put(k, v.toJson())
        JSONObject()
            .put("schema", SCHEMA_V2)
            .put("totalObservations", totalObservations)
            .put("cells", cellsObj)
            .put("tempCells", tempObj)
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
                tempCells.clear()
                root.optJSONObject("cells")?.let { cObj ->
                    for (k in cObj.keys()) cells[k] = Cell.fromJson(cObj.optJSONObject(k))
                }
                root.optJSONObject("tempCells")?.let { tObj ->
                    for (k in tObj.keys()) tempCells[k] = Cell.fromJson(tObj.optJSONObject(k))
                }
            }
        }
    }

    companion object {
        const val SCHEMA_V2 = "omegas-gasoline-baseline-v2"
        const val RPM_STEP = 250
        const val MAP_STEP_BAR = 0.05
    }
}
