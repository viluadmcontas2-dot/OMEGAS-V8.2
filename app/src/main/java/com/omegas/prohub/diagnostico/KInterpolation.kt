package com.omegas.prohub.diagnostico

/**
 * Interpolação exata (SOMENTE LEITURA) do Mapa K (12×12) e da Curva K (30 pontos)
 * para o par `(rpm, petrol_ms)` vigente em cada linha da linha do tempo unificada.
 */
object KInterpolation {

    /**
     * Interpolação bilinear na grade do Mapa K [linha = petrolMs][coluna = rpm].
     * Retorna o valor interpolado na mesma escala do Mapa K (ex.: 100..250).
     */
    fun interpolateKMap(
        grid: Array<IntArray>?,
        rpmBins: IntArray?,
        petrolBins: DoubleArray?,
        rpm: Double?,
        petrolMs: Double?,
    ): Double? {
        if (grid == null || rpmBins == null || petrolBins == null) return null
        if (rpm == null || petrolMs == null || !rpm.isFinite() || !petrolMs.isFinite()) return null
        if (grid.size < 2 || rpmBins.size < 2 || petrolBins.size < 2) return null
        val rows = minOf(grid.size, petrolBins.size)
        val cols = minOf(grid[0].size, rpmBins.size)
        if (rows < 2 || cols < 2) return null

        val p = petrolMs.coerceIn(petrolBins[0], petrolBins[rows - 1])
        val r = rpm.coerceIn(rpmBins[0].toDouble(), rpmBins[cols - 1].toDouble())

        var ri = 0
        for (i in 0 until rows - 1) {
            if (p <= petrolBins[i + 1]) { ri = i; break }
            ri = i
        }
        var ci = 0
        for (j in 0 until cols - 1) {
            if (r <= rpmBins[j + 1].toDouble()) { ci = j; break }
            ci = j
        }

        val p0 = petrolBins[ri]; val p1 = petrolBins[ri + 1]
        val r0 = rpmBins[ci].toDouble(); val r1 = rpmBins[ci + 1].toDouble()
        val fp = if (p1 > p0) (p - p0) / (p1 - p0) else 0.0
        val fr = if (r1 > r0) (r - r0) / (r1 - r0) else 0.0

        val q00 = grid[ri][ci].toDouble()
        val q01 = grid[ri][ci + 1].toDouble()
        val q10 = grid[ri + 1][ci].toDouble()
        val q11 = grid[ri + 1][ci + 1].toDouble()

        val v0 = q00 + (q01 - q00) * fr
        val v1 = q10 + (q11 - q10) * fr
        return v0 + (v1 - v0) * fp
    }

    /**
     * Interpolação linear da Curva K (`MUL_ACT` em fator ~0,6..2,0 × eixo `PETR_INJ_TBP` em ms).
     */
    fun interpolateKCurve(
        factors: DoubleArray?,
        petrolAxis: DoubleArray?,
        petrolMs: Double?,
    ): Double? {
        if (factors == null || petrolAxis == null || petrolMs == null || !petrolMs.isFinite()) return null
        val n = minOf(factors.size, petrolAxis.size)
        if (n == 0) return null
        if (n == 1) return factors[0]

        val p = petrolMs.coerceIn(petrolAxis[0], petrolAxis[n - 1])
        var idx = 0
        for (i in 0 until n - 1) {
            if (p <= petrolAxis[i + 1]) { idx = i; break }
            idx = i
        }
        val x0 = petrolAxis[idx]
        val x1 = petrolAxis[idx + 1]
        val f = if (x1 > x0) (p - x0) / (x1 - x0) else 0.0
        return factors[idx] + (factors[idx + 1] - factors[idx]) * f
    }

    /**
     * Fator multiplicativo combinado aplicado pela central (escala ~1,0 = neutro).
     * No MP48, o Mapa K (nominal 100 = 1,00 ou ~200 = 2,00) e a Curva K atuam juntos;
     * aqui expomos `mapKInterp / 100.0` × `curveFactorInterp` quando ambos existem, ou o disponível.
     */
    fun effectiveAppliedK(mapKInterp: Double?, curveFactorInterp: Double?): Double? = when {
        mapKInterp != null && curveFactorInterp != null -> (mapKInterp / 100.0) * curveFactorInterp
        mapKInterp != null -> mapKInterp / 100.0
        curveFactorInterp != null -> curveFactorInterp
        else -> null
    }
}
