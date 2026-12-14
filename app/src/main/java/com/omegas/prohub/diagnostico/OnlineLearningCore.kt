package com.omegas.prohub.diagnostico

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Regressão linear recursiva online (RLS com fator de esquecimento `lambda` ~0,999 e regularização ridge).
 * Determinística, de passo único, com suporte a fusão matemática (`merge`) entre aparelhos.
 */
class OnlineRlsRegressor(
    val dim: Int,
    val lambda: Double = 0.999,
    val ridgeAlpha: Double = 1.0,
) {
    val weights = DoubleArray(dim)
    val pMatrix = Array(dim) { i -> DoubleArray(dim) { j -> if (i == j) 1.0 / ridgeAlpha else 0.0 } }
    var n: Long = 0L
        private set

    fun predict(x: DoubleArray): Double {
        require(x.size == dim) { "Dimensão esperada=$dim, recebida=${x.size}" }
        var sum = 0.0
        for (i in 0 until dim) sum += weights[i] * x[i]
        return sum
    }

    /** Atualiza os pesos online com uma observação (x, y) e devolve o erro pré-atualização (y - ŷ). */
    fun update(x: DoubleArray, y: Double): Double {
        require(x.size == dim)
        if (!y.isFinite() || x.any { !it.isFinite() }) return 0.0
        val yHat = predict(x)
        val err = y - yHat

        // Px = P * x
        val px = DoubleArray(dim)
        var xPx = 0.0
        for (i in 0 until dim) {
            var s = 0.0
            for (j in 0 until dim) s += pMatrix[i][j] * x[j]
            px[i] = s
            xPx += x[i] * s
        }
        val denom = (lambda + xPx).coerceAtLeast(1e-9)
        val gain = DoubleArray(dim) { px[it] / denom }

        for (i in 0 until dim) {
            weights[i] += gain[i] * err
        }

        // P_next = (P - k * (Px)^T) / lambda, simetrizada e limitada
        val invLambda = 1.0 / lambda
        for (i in 0 until dim) {
            for (j in i until dim) {
                val next = ((pMatrix[i][j] - gain[i] * px[j]) * invLambda).coerceIn(-1e6, 1e6)
                pMatrix[i][j] = next
                pMatrix[j][i] = next
            }
            if (pMatrix[i][i] < 1e-9) pMatrix[i][i] = 1e-9
        }
        n++
        return err
    }

    /**
     * Mescla dois modelos RLS (ex.: dois aparelhos) via fusão exata das matrizes de informação:
     *   I_A = P_A^{-1}, I_B = P_B^{-1}, P_m = (I_A + I_B)^{-1}, w_m = P_m (I_A w_A + I_B w_B).
     * Se alguma matriz for mal-condicionada, usa média ponderada por `n`.
     */
    fun merge(other: OnlineRlsRegressor): OnlineRlsRegressor {
        require(other.dim == dim)
        if (n == 0L) return other.copy()
        if (other.n == 0L) return copy()

        val invA = invertMatrix(pMatrix)
        val invB = invertMatrix(other.pMatrix)
        if (invA != null && invB != null) {
            val infoSum = Array(dim) { i -> DoubleArray(dim) { j -> invA[i][j] + invB[i][j] } }
            val pMerged = invertMatrix(infoSum)
            if (pMerged != null) {
                val rhs = DoubleArray(dim)
                for (i in 0 until dim) {
                    var s = 0.0
                    for (j in 0 until dim) {
                        s += invA[i][j] * weights[j] + invB[i][j] * other.weights[j]
                    }
                    rhs[i] = s
                }
                val out = OnlineRlsRegressor(dim, lambda, ridgeAlpha)
                for (i in 0 until dim) {
                    var wi = 0.0
                    for (j in 0 until dim) {
                        wi += pMerged[i][j] * rhs[j]
                        out.pMatrix[i][j] = pMerged[i][j]
                    }
                    out.weights[i] = wi
                }
                out.n = n + other.n
                return out
            }
        }

        // Fallback ponderado
        val out = OnlineRlsRegressor(dim, lambda, ridgeAlpha)
        val tot = (n + other.n).toDouble()
        val wa = n / tot
        val wb = other.n / tot
        for (i in 0 until dim) {
            out.weights[i] = weights[i] * wa + other.weights[i] * wb
            for (j in 0 until dim) {
                out.pMatrix[i][j] = pMatrix[i][j] * wa + other.pMatrix[i][j] * wb
            }
        }
        out.n = n + other.n
        return out
    }

    fun copy(): OnlineRlsRegressor {
        val c = OnlineRlsRegressor(dim, lambda, ridgeAlpha)
        for (i in 0 until dim) {
            c.weights[i] = weights[i]
            for (j in 0 until dim) c.pMatrix[i][j] = pMatrix[i][j]
        }
        c.n = n
        return c
    }

    fun toJson(): JSONObject {
        val wArr = JSONArray()
        for (v in weights) wArr.put(v)
        val pArr = JSONArray()
        for (row in pMatrix) {
            val rArr = JSONArray()
            for (v in row) rArr.put(v)
            pArr.put(rArr)
        }
        return JSONObject()
            .put("dim", dim)
            .put("lambda", lambda)
            .put("ridgeAlpha", ridgeAlpha)
            .put("n", n)
            .put("weights", wArr)
            .put("pMatrix", pArr)
    }

    companion object {
        fun fromJson(o: JSONObject?): OnlineRlsRegressor? {
            if (o == null) return null
            val dim = o.optInt("dim", 0)
            if (dim <= 0) return null
            val lambda = o.optDouble("lambda", 0.999)
            val ridge = o.optDouble("ridgeAlpha", 1.0)
            val reg = OnlineRlsRegressor(dim, lambda, ridge)
            reg.n = o.optLong("n", 0L)
            val wArr = o.optJSONArray("weights")
            if (wArr != null && wArr.length() == dim) {
                for (i in 0 until dim) reg.weights[i] = wArr.optDouble(i, 0.0)
            }
            val pArr = o.optJSONArray("pMatrix")
            if (pArr != null && pArr.length() == dim) {
                for (i in 0 until dim) {
                    val row = pArr.optJSONArray(i) ?: continue
                    if (row.length() == dim) {
                        for (j in 0 until dim) reg.pMatrix[i][j] = row.optDouble(j, reg.pMatrix[i][j])
                    }
                }
            }
            return reg
        }

        private fun invertMatrix(a: Array<DoubleArray>): Array<DoubleArray>? {
            val n = a.size
            val aug = Array(n) { i ->
                DoubleArray(2 * n) { j ->
                    if (j < n) a[i][j] else if (j - n == i) 1.0 else 0.0
                }
            }
            for (col in 0 until n) {
                var pivotRow = col
                var best = abs(aug[col][col])
                for (r in col + 1 until n) {
                    val v = abs(aug[r][col])
                    if (v > best) {
                        best = v
                        pivotRow = r
                    }
                }
                if (best < 1e-12 || !best.isFinite()) return null
                if (pivotRow != col) {
                    val tmp = aug[col]; aug[col] = aug[pivotRow]; aug[pivotRow] = tmp
                }
                val div = aug[col][col]
                for (j in 0 until 2 * n) aug[col][j] /= div
                for (r in 0 until n) {
                    if (r == col) continue
                    val factor = aug[r][col]
                    if (factor != 0.0) {
                        for (j in 0 until 2 * n) {
                            aug[r][j] -= factor * aug[col][j]
                        }
                    }
                }
            }
            return Array(n) { i -> DoubleArray(n) { j -> aug[i][n + j] } }
        }
    }
}

/**
 * Detector de deriva Page-Hinkley sobre a magnitude do resíduo `|y - ŷ|`.
 * Dispara quando o erro sustentado ultrapassa `threshold`.
 */
class PageHinkleyDetector(
    val delta: Double = 0.02,
    val threshold: Double = 1.5,
    val minSamples: Long = 20L,
) {
    var n: Long = 0L
        private set
    var mean: Double = 0.0
        private set
    var cumulativeSum: Double = 0.0
        private set
    var minSum: Double = 0.0
        private set

    fun update(residual: Double): Boolean {
        val x = abs(residual)
        if (!x.isFinite()) return false
        n++
        mean += (x - mean) / n
        cumulativeSum += (x - mean - delta)
        if (cumulativeSum < minSum) minSum = cumulativeSum
        return n >= minSamples && (cumulativeSum - minSum) > threshold
    }

    fun reset() {
        n = 0L
        mean = 0.0
        cumulativeSum = 0.0
        minSum = 0.0
    }

    fun toJson(): JSONObject = JSONObject()
        .put("delta", delta)
        .put("threshold", threshold)
        .put("minSamples", minSamples)
        .put("n", n)
        .put("mean", mean)
        .put("cumulativeSum", cumulativeSum)
        .put("minSum", minSum)

    companion object {
        fun fromJson(o: JSONObject?): PageHinkleyDetector {
            if (o == null) return PageHinkleyDetector()
            return PageHinkleyDetector(
                delta = o.optDouble("delta", 0.02),
                threshold = o.optDouble("threshold", 1.5),
                minSamples = o.optLong("minSamples", 20L),
            ).apply {
                n = o.optLong("n", 0L)
                mean = o.optDouble("mean", 0.0)
                cumulativeSum = o.optDouble("cumulativeSum", 0.0)
                minSum = o.optDouble("minSum", 0.0)
            }
        }
    }
}

/** Métricas incrementais de validação holdout (sem vazamento). */
class HoldoutMetrics(
    var n: Long = 0L,
    var sumAbsErr: Double = 0.0,
    var sumSqErr: Double = 0.0,
    val yStat: WelfordStat = WelfordStat(),
) {
    fun observe(yTrue: Double, yPred: Double) {
        if (!yTrue.isFinite() || !yPred.isFinite()) return
        val err = yTrue - yPred
        n++
        sumAbsErr += abs(err)
        sumSqErr += err * err
        yStat.add(yTrue)
    }

    fun mae(): Double? = if (n > 0L) sumAbsErr / n else null

    fun rmse(): Double? = if (n > 0L) sqrt(sumSqErr / n) else null

    fun r2(): Double? {
        if (n < 3L) return null
        val sst = yStat.m2
        if (sst < 1e-9) return null
        return (1.0 - sumSqErr / sst).coerceIn(-10.0, 1.0)
    }

    fun confidence(): Double? {
        val r = rmse() ?: return null
        val sd = yStat.stdDev()
        if (sd < 1e-6) return if (r < 1e-3) 1.0 else 0.2
        return (1.0 - r / (sd * 1.5)).coerceIn(0.0, 1.0)
    }

    fun merge(other: HoldoutMetrics): HoldoutMetrics = HoldoutMetrics(
        n = n + other.n,
        sumAbsErr = sumAbsErr + other.sumAbsErr,
        sumSqErr = sumSqErr + other.sumSqErr,
        yStat = yStat.merge(other.yStat),
    )

    fun toJson(): JSONObject = JSONObject()
        .put("n", n)
        .put("sumAbsErr", sumAbsErr)
        .put("sumSqErr", sumSqErr)
        .put("yStat", yStat.toJson())
        .put("mae", mae() ?: JSONObject.NULL)
        .put("rmse", rmse() ?: JSONObject.NULL)
        .put("r2", r2() ?: JSONObject.NULL)
        .put("confidence", confidence() ?: JSONObject.NULL)

    companion object {
        fun fromJson(o: JSONObject?): HoldoutMetrics {
            if (o == null) return HoldoutMetrics()
            return HoldoutMetrics(
                n = o.optLong("n", 0L),
                sumAbsErr = o.optDouble("sumAbsErr", 0.0),
                sumSqErr = o.optDouble("sumSqErr", 0.0),
                yStat = WelfordStat.fromJson(o.optJSONObject("yStat")),
            )
        }
    }
}
