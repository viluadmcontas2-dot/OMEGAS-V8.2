package com.omegas.prohub.diagnostico

import org.json.JSONObject
import java.io.File
import kotlin.math.abs

/**
 * OBD Virtual (Adendo 3 §3 + Adendo 4):
 * - Treina online (RLS com fator de esquecimento 0,999 + Welford por célula rpm×MAP) nas sessões que têm MP48 + OBD.
 * - Validação holdout determinística (1 a cada 5 amostras NÃO treina o RLS, só mede MAE/RMSE/R²/confiança).
 * - Detecta deriva por Page-Hinkley ao trocar regime de configuração, abrindo novo estado sem apagar o anterior.
 * - Quando o OBD falta, prevê O2 (e estado pobre/ok/rica), STFT, LTFT, carga, borboleta, velocidade e torque (*_est).
 */
class VirtualObdModel(private val file: File? = null) {
    companion object {
        const val SCHEMA = "omegas-virtual-obd-v1"
        const val FEATURE_DIM = 9
        const val MIN_TRAIN_SAMPLES = 20L
        val TARGETS = listOf("o2_v", "stft_pct", "ltft_pct", "load_pct", "tps_pct", "speed_kmh", "torque_nm")
    }

    class TargetState(
        var rls: OnlineRlsRegressor = OnlineRlsRegressor(FEATURE_DIM, lambda = 0.999, ridgeAlpha = 1.0),
        val holdout: HoldoutMetrics = HoldoutMetrics(),
        val drift: PageHinkleyDetector = PageHinkleyDetector(delta = 0.05, threshold = 2.0, minSamples = 25L),
        var seenCount: Long = 0L,
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("rls", rls.toJson())
            .put("holdout", holdout.toJson())
            .put("drift", drift.toJson())
            .put("seenCount", seenCount)

        fun merge(other: TargetState): TargetState = TargetState(
            rls = rls.merge(other.rls),
            holdout = holdout.merge(other.holdout),
            drift = PageHinkleyDetector(),
            seenCount = seenCount + other.seenCount,
        )

        companion object {
            fun fromJson(o: JSONObject?): TargetState {
                if (o == null) return TargetState()
                return TargetState(
                    rls = OnlineRlsRegressor.fromJson(o.optJSONObject("rls")) ?: OnlineRlsRegressor(FEATURE_DIM),
                    holdout = HoldoutMetrics.fromJson(o.optJSONObject("holdout")),
                    drift = PageHinkleyDetector.fromJson(o.optJSONObject("drift")),
                    seenCount = o.optLong("seenCount", 0L),
                )
            }
        }
    }

    private val lock = Any()
    private val regimeModels = LinkedHashMap<String, MutableMap<String, TargetState>>()
    private val driftEpochByRegime = HashMap<String, Int>()
    private val cellMeans = LinkedHashMap<String, MutableMap<String, WelfordStat>>()

    init {
        load()
    }

    fun extractFeatures(frame: DiagnosticoFrame): DoubleArray {
        val rpm = (frame.effectiveRpm ?: frame.rpm.toDouble()) / 6000.0
        val map = (frame.effectiveMapBar ?: frame.mapBar) / 1.5
        val pet = frame.petrolMs / 15.0
        val gas = (frame.gasMs ?: 0.0) / 15.0
        val water = (frame.effectiveWaterC ?: 80.0) / 100.0
        val gasT = (frame.gasC?.toDouble() ?: 35.0) / 80.0
        val diff = frame.pressureDiffBar / 2.5
        val dRpm = frame.rpmPerCycle / 200.0
        return doubleArrayOf(1.0, rpm, map, pet, gas, water, gasT, diff, dRpm)
    }

    private fun activeKey(regimeId: String): String {
        val d = driftEpochByRegime[regimeId] ?: 0
        return if (d == 0) regimeId else "${regimeId}_d$d"
    }

    fun observePaired(frame: DiagnosticoFrame, torqueNm: Double?, regimeId: String) {
        if (!frame.hasMp48 || !frame.obdConnected) return
        val rpm = frame.rpm.toDouble()
        if (rpm < 450.0) return
        val x = extractFeatures(frame)
        val cKey = cellKey(rpm, frame.mapBar)

        val obs = mapOf(
            "o2_v" to frame.obdO2B1S1V,
            "stft_pct" to frame.obdStftPct,
            "ltft_pct" to frame.obdLtftPct,
            "load_pct" to frame.obdLoadPct,
            "tps_pct" to frame.obdTpsPct,
            "speed_kmh" to frame.obdSpeedKmh,
            "torque_nm" to torqueNm,
        )

        synchronized(lock) {
            val key = activeKey(regimeId)
            val targets = regimeModels.getOrPut(key) { LinkedHashMap() }
            val cells = cellMeans.getOrPut(cKey) { LinkedHashMap() }
            var driftTriggered = false

            for ((name, yVal) in obs) {
                if (yVal == null || !yVal.isFinite()) continue
                cells.getOrPut(name) { WelfordStat() }.add(yVal)

                val st = targets.getOrPut(name) { TargetState() }
                st.seenCount++
                val pred = st.rls.predict(x)

                // Holdout determinístico 20% sem vazamento (every 5th observation evaluates holdout only)
                if (st.seenCount % 5L == 0L && st.rls.n >= 5L) {
                    st.holdout.observe(yVal, pred)
                } else {
                    val err = st.rls.update(x, yVal)
                    if (st.rls.n >= 25L && st.drift.update(err / scaleOf(name))) {
                        driftTriggered = true
                    }
                }
            }

            if (driftTriggered) {
                val nextEpoch = (driftEpochByRegime[regimeId] ?: 0) + 1
                driftEpochByRegime[regimeId] = nextEpoch
                val newKey = "${regimeId}_d$nextEpoch"
                regimeModels.putIfAbsent(newKey, LinkedHashMap())
            }
        }
    }

    fun predictWhenMissing(frame: DiagnosticoFrame, regimeId: String): VirtualObdEstimate {
        if (!frame.hasMp48 || frame.rpm < 400) return VirtualObdEstimate()
        val x = extractFeatures(frame)
        val cKey = cellKey(frame.rpm.toDouble(), frame.mapBar)

        fun predictOne(target: String, min: Double, max: Double): Pair<Double?, Double?> = synchronized(lock) {
            val key = activeKey(regimeId)
            val map = regimeModels[key] ?: regimeModels.values.lastOrNull()
            val st = map?.get(target)
            val rlsPred = if (st != null && st.rls.n >= MIN_TRAIN_SAMPLES) {
                st.rls.predict(x).coerceIn(min, max)
            } else null
            val cellPred = cellMeans[cKey]?.get(target)?.takeIf { it.n >= 5L }?.mean
            val valOut = rlsPred ?: cellPred
            val conf = st?.holdout?.confidence()
            valOut to conf
        }

        val (o2Est, o2Conf) = if (frame.obdO2B1S1V == null) predictOne("o2_v", 0.0, 1.0) else null to null
        val o2StateEst = o2Est?.let {
            when {
                it < 0.25 -> "POBRE"
                it > 0.75 -> "RICA"
                else -> "OK"
            }
        }
        val (stftEst, stftConf) = if (frame.obdStftPct == null) predictOne("stft_pct", -35.0, 35.0) else null to null
        val (ltftEst, _) = if (frame.obdLtftPct == null) predictOne("ltft_pct", -35.0, 35.0) else null to null
        val (loadEst, _) = if (frame.obdLoadPct == null) predictOne("load_pct", 0.0, 100.0) else null to null
        val (tpsEst, _) = if (frame.obdTpsPct == null) predictOne("tps_pct", 0.0, 100.0) else null to null
        val (speedEst, _) = if (frame.obdSpeedKmh == null) predictOne("speed_kmh", 0.0, 220.0) else null to null
        val (torqueEst, torqueConf) = predictOne("torque_nm", 0.0, 150.0)

        val overallConf = listOfNotNull(o2Conf, stftConf, torqueConf).takeIf { it.isNotEmpty() }?.average()
        return VirtualObdEstimate(
            o2EstV = o2Est,
            o2StateEst = o2StateEst,
            stftEstPct = stftEst,
            ltftEstPct = ltftEst,
            loadEstPct = loadEst,
            tpsEstPct = tpsEst,
            speedEstKmh = speedEst,
            torqueEstNm = torqueEst,
            confidence = overallConf,
        )
    }

    fun holdoutSummaryJson(): JSONObject = synchronized(lock) {
        val out = JSONObject()
        val regimesObj = JSONObject()
        for ((regKey, map) in regimeModels) {
            val tObj = JSONObject()
            for ((tName, st) in map) {
                tObj.put(
                    tName,
                    JSONObject()
                        .put("trainSamples", st.rls.n)
                        .put("holdout", st.holdout.toJson()),
                )
            }
            regimesObj.put(regKey, tObj)
        }
        out.put("schema", SCHEMA)
            .put("regimes", regimesObj)
            .put("cellCount", cellMeans.size)
    }

    fun merge(other: VirtualObdModel) {
        val otherSnap = other.toFullJson()
        val otherReg = otherSnap.optJSONObject("regimes") ?: JSONObject()
        val otherCells = otherSnap.optJSONObject("cellMeans") ?: JSONObject()
        synchronized(lock) {
            for (rk in otherReg.keys()) {
                val srcTargets = otherReg.optJSONObject(rk) ?: continue
                val dstTargets = regimeModels.getOrPut(rk) { LinkedHashMap() }
                for (tk in srcTargets.keys()) {
                    val parsed = TargetState.fromJson(srcTargets.optJSONObject(tk))
                    val existing = dstTargets[tk]
                    dstTargets[tk] = existing?.merge(parsed) ?: parsed
                }
            }
            for (ck in otherCells.keys()) {
                val srcC = otherCells.optJSONObject(ck) ?: continue
                val dstC = cellMeans.getOrPut(ck) { LinkedHashMap() }
                for (tk in srcC.keys()) {
                    val parsed = WelfordStat.fromJson(srcC.optJSONObject(tk))
                    val existing = dstC[tk]
                    dstC[tk] = existing?.merge(parsed) ?: parsed
                }
            }
        }
    }

    fun toFullJson(): JSONObject = synchronized(lock) {
        val regObj = JSONObject()
        for ((rk, map) in regimeModels) {
            val tObj = JSONObject()
            for ((tk, st) in map) tObj.put(tk, st.toJson())
            regObj.put(rk, tObj)
        }
        val cObj = JSONObject()
        for ((ck, map) in cellMeans) {
            val tObj = JSONObject()
            for ((tk, w) in map) tObj.put(tk, w.toJson())
            cObj.put(ck, tObj)
        }
        val dObj = JSONObject()
        for ((k, v) in driftEpochByRegime) dObj.put(k, v)
        JSONObject()
            .put("schema", SCHEMA)
            .put("regimes", regObj)
            .put("driftEpochs", dObj)
            .put("cellMeans", cObj)
    }

    fun save(target: File? = file) {
        val f = target ?: return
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

    fun load(source: File? = file) {
        val f = source ?: return
        if (!f.isFile) return
        runCatching {
            val root = JSONObject(f.readText(Charsets.UTF_8))
            synchronized(lock) {
                regimeModels.clear()
                driftEpochByRegime.clear()
                cellMeans.clear()
                val regObj = root.optJSONObject("regimes")
                if (regObj != null) {
                    for (rk in regObj.keys()) {
                        val tObj = regObj.optJSONObject(rk) ?: continue
                        val map = LinkedHashMap<String, TargetState>()
                        for (tk in tObj.keys()) {
                            map[tk] = TargetState.fromJson(tObj.optJSONObject(tk))
                        }
                        regimeModels[rk] = map
                    }
                }
                val dObj = root.optJSONObject("driftEpochs")
                if (dObj != null) {
                    for (k in dObj.keys()) driftEpochByRegime[k] = dObj.optInt(k, 0)
                }
                val cObj = root.optJSONObject("cellMeans")
                if (cObj != null) {
                    for (ck in cObj.keys()) {
                        val tObj = cObj.optJSONObject(ck) ?: continue
                        val map = LinkedHashMap<String, WelfordStat>()
                        for (tk in tObj.keys()) map[tk] = WelfordStat.fromJson(tObj.optJSONObject(tk))
                        cellMeans[ck] = map
                    }
                }
            }
        }
    }

    private fun cellKey(rpm: Double, mapBar: Double): String {
        val r = ((rpm / 250.0).toInt().coerceAtLeast(0)) * 250
        val m = (kotlin.math.floor(mapBar / 0.05).toInt().coerceAtLeast(0)) * 5
        return "$r|$m"
    }

    private fun scaleOf(target: String): Double = when (target) {
        "o2_v" -> 0.4
        "stft_pct", "ltft_pct" -> 10.0
        "load_pct", "tps_pct" -> 25.0
        "speed_kmh" -> 40.0
        "torque_nm" -> 30.0
        else -> 1.0
    }
}
