package com.omegas.prohub.diagnostico

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs

/**
 * Monitor de confiabilidade de fontes e alinhamento temporal (Adendo 3 §4):
 * - Calcula idade exata (`age_ms`) de cada fonte sem preencher para frente em silêncio.
 * - Detecta quedas (dropouts) de MP48 e OBD.
 * - Estima atraso (`lag_ms`) entre MP48 e OBD por correlação cruzada entre `rpm MP48` e `rpm OBD`.
 * - Atribui nota de qualidade (0..100) e observações por fonte.
 */
class DataReliabilityMonitor {
    companion object {
        const val MP48_DROPOUT_MS = 1_500L
        const val OBD_DROPOUT_MS = 4_000L
        private const val BUCKET_MS = 100L
        private const val MAX_BUCKETS = 600 // 60 s
        private const val MAX_LAG_BUCKETS = 10 // ±1.000 ms
    }

    private val lock = Any()
    private val mp48Buckets = LinkedHashMap<Long, Double>()
    private val obdBuckets = LinkedHashMap<Long, Double>()

    private var lastMp48ElapsedMs: Long? = null
    private var lastObdFastElapsedMs: Long? = null
    private var lastObdSlowElapsedMs: Long? = null
    private var lastGpsElapsedMs: Long? = null

    var mp48Frames: Long = 0L
        private set
    var obdSamples: Long = 0L
        private set
    var mp48Dropouts: Long = 0L
        private set
    var obdDropouts: Long = 0L
        private set
    var mp48MaxGapMs: Long = 0L
        private set
    var obdMaxGapMs: Long = 0L
        private set

    fun recordMp48(elapsedMs: Long, rpm: Double?) = synchronized(lock) {
        mp48Frames++
        val prev = lastMp48ElapsedMs
        if (prev != null && elapsedMs > prev) {
            val gap = elapsedMs - prev
            if (gap > mp48MaxGapMs) mp48MaxGapMs = gap
            if (gap > MP48_DROPOUT_MS) mp48Dropouts++
        }
        lastMp48ElapsedMs = elapsedMs
        if (rpm != null && rpm.isFinite() && rpm > 0.0) {
            putBucket(mp48Buckets, elapsedMs / BUCKET_MS, rpm)
        }
    }

    fun recordObd(elapsedMs: Long, isFast: Boolean, rpm: Double?) = synchronized(lock) {
        obdSamples++
        val prev = lastObdFastElapsedMs ?: lastObdSlowElapsedMs
        if (prev != null && elapsedMs > prev) {
            val gap = elapsedMs - prev
            if (gap > obdMaxGapMs) obdMaxGapMs = gap
            if (gap > OBD_DROPOUT_MS) obdDropouts++
        }
        if (isFast) lastObdFastElapsedMs = elapsedMs else lastObdSlowElapsedMs = elapsedMs
        if (rpm != null && rpm.isFinite() && rpm > 0.0) {
            putBucket(obdBuckets, elapsedMs / BUCKET_MS, rpm)
        }
    }

    fun recordGps(elapsedMs: Long) = synchronized(lock) {
        lastGpsElapsedMs = elapsedMs
    }

    fun agesAt(nowElapsedMs: Long): SourceAges = synchronized(lock) {
        val obdLatest = listOfNotNull(lastObdFastElapsedMs, lastObdSlowElapsedMs).maxOrNull()
        SourceAges(
            mp48AgeMs = lastMp48ElapsedMs?.let { (nowElapsedMs - it).coerceAtLeast(0L) },
            obdAgeMs = obdLatest?.let { (nowElapsedMs - it).coerceAtLeast(0L) },
            obdFastAgeMs = lastObdFastElapsedMs?.let { (nowElapsedMs - it).coerceAtLeast(0L) },
            obdSlowAgeMs = lastObdSlowElapsedMs?.let { (nowElapsedMs - it).coerceAtLeast(0L) },
            gpsAgeMs = lastGpsElapsedMs?.let { (nowElapsedMs - it).coerceAtLeast(0L) },
        )
    }

    data class AlignmentResult(
        val estimatedLagMs: Long?,
        val peakCorrelationR: Double?,
        val alignedPairs: Int,
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("estimatedLagMs", estimatedLagMs ?: JSONObject.NULL)
            .put("peakCorrelationR", peakCorrelationR ?: JSONObject.NULL)
            .put("alignedPairs", alignedPairs)
    }

    /**
     * Correlação cruzada entre `rpm MP48 (t)` e `rpm OBD (t + lag)` em passos de 100 ms (±1.000 ms).
     * Lag positivo significa que o dado OBD chegou `lag_ms` depois do MP48.
     */
    fun estimateRpmCrossCorrelationLag(): AlignmentResult = synchronized(lock) {
        if (mp48Buckets.size < 8 || obdBuckets.size < 8) {
            return@synchronized AlignmentResult(null, null, 0)
        }
        var bestLag: Long? = null
        var bestR = -2.0
        var bestPairs = 0

        for (lagSteps in -MAX_LAG_BUCKETS..MAX_LAG_BUCKETS) {
            val xs = ArrayList<Double>()
            val ys = ArrayList<Double>()
            for ((t, rMp) in mp48Buckets) {
                val rObd = obdBuckets[t + lagSteps] ?: obdBuckets[t + lagSteps - 1] ?: obdBuckets[t + lagSteps + 1]
                if (rObd != null) {
                    xs.add(rMp)
                    ys.add(rObd)
                }
            }
            if (xs.size < 8) continue
            val r = pearson(xs, ys) ?: continue
            if (r > bestR || (abs(r - bestR) < 1e-6 && bestLag != null && abs(lagSteps * BUCKET_MS) < abs(bestLag))) {
                bestR = r
                bestLag = lagSteps * BUCKET_MS
                bestPairs = xs.size
            }
        }
        if (bestLag == null) AlignmentResult(null, null, 0)
        else AlignmentResult(bestLag, bestR, bestPairs)
    }

    fun qualitySummaryJson(nowElapsedMs: Long? = null): JSONObject = synchronized(lock) {
        val align = estimateRpmCrossCorrelationLag()
        val ages = nowElapsedMs?.let { agesAt(it) }

        val mp48Score = when {
            mp48Frames == 0L -> 0
            else -> (100 - (mp48Dropouts * 8).toInt() - (if ((ages?.mp48AgeMs ?: 0L) > MP48_DROPOUT_MS) 25 else 0)).coerceIn(10, 100)
        }
        val obdScore = when {
            obdSamples == 0L -> 0
            else -> (100 - (obdDropouts * 6).toInt() - (if ((ages?.obdAgeMs ?: 0L) > OBD_DROPOUT_MS) 25 else 0)).coerceIn(10, 100)
        }

        val notes = JSONArray()
        if (mp48Frames == 0L) notes.put("MP48 sem quadros nesta sessão")
        if (obdSamples == 0L) notes.put("OBD sem amostras nesta sessão")
        if (mp48Dropouts > 0) notes.put("MP48 teve $mp48Dropouts quedas (gap máx ${mp48MaxGapMs} ms)")
        if (obdDropouts > 0) notes.put("OBD teve $obdDropouts quedas (gap máx ${obdMaxGapMs} ms)")
        align.estimatedLagMs?.let { lag ->
            notes.put("Atraso estimado MP48↔OBD: ${lag} ms (r=${"%.2f".format(java.util.Locale.US, align.peakCorrelationR ?: 0.0)}, n=${align.alignedPairs})")
        }

        JSONObject()
            .put("mp48Frames", mp48Frames)
            .put("obdSamples", obdSamples)
            .put("mp48Dropouts", mp48Dropouts)
            .put("obdDropouts", obdDropouts)
            .put("mp48MaxGapMs", mp48MaxGapMs)
            .put("obdMaxGapMs", obdMaxGapMs)
            .put("mp48QualityScore", mp48Score)
            .put("obdQualityScore", obdScore)
            .put("alignment", align.toJson())
            .put("notes", notes)
    }

    private fun putBucket(map: LinkedHashMap<Long, Double>, key: Long, value: Double) {
        map[key] = value
        while (map.size > MAX_BUCKETS) {
            val firstKey = map.keys.firstOrNull() ?: break
            map.remove(firstKey)
        }
    }

    private fun pearson(xs: List<Double>, ys: List<Double>): Double? {
        val n = xs.size
        if (n < 3) return null
        val mx = xs.average()
        val my = ys.average()
        var num = 0.0; var dx2 = 0.0; var dy2 = 0.0
        for (i in 0 until n) {
            val dx = xs[i] - mx
            val dy = ys[i] - my
            num += dx * dy
            dx2 += dx * dx
            dy2 += dy * dy
        }
        val den = kotlin.math.sqrt(dx2 * dy2)
        return if (den > 1e-6) (num / den).coerceIn(-1.0, 1.0) else null
    }
}
