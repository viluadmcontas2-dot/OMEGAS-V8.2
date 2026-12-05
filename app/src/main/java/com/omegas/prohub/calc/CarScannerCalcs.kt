package com.omegas.prohub.calc

import kotlin.math.PI
import kotlin.math.round

/** Cálculos puros para as unidades do relatório CALCULOS-CAR-SCANNER.json. */
object CarScannerCalcs {
    data class TimedConsumption(val timeSeconds: Double, val litersPer100Km: Double)

    /**
     * ID 229. O estado especial precisa vir do sistema de combustível.
     * Com vazão positiva e sem informação sobre esse estado, o candidato retorna 1.
     */
    fun economizer(fuelLitersPerHour: Double, specialState: Boolean = false): Int? = when {
        !fuelLitersPerHour.isFinite() || fuelLitersPerHour < 0.0 -> null
        fuelLitersPerHour == 0.0 -> 0
        specialState -> 2
        else -> 1
    }

    /** Estimativa empírica do corte para os IDs 229 e 230, calibrada por limiares explícitos. */
    fun estimatedFuelCut(
        mapKpa: Double,
        rpm: Double,
        speedKmh: Double,
        throttlePercent: Double,
        maxMapKpa: Double,
        minRpm: Double,
        minSpeedKmh: Double,
        maxThrottlePercent: Double
    ): Boolean =
        mapKpa <= maxMapKpa && rpm >= minRpm &&
            speedKmh >= minSpeedKmh && throttlePercent <= maxThrottlePercent

    /**
     * ID 230. Motor de quatro tempos, eficiência volumétrica (VE) em fração.
     * Use a última IAT válida ou 0 °C antes da primeira leitura para reproduzir o BRC.
     */
    fun fuelRateLitersPerHour(
        mapKpa: Double,
        rpm: Double,
        intakeAirCelsius: Double,
        lowRpmVolumetricEfficiency: Double,
        highRpmVolumetricEfficiency: Double,
        airFuelRatio: Double,
        fuelDensityKgPerLiter: Double,
        fuelCut: Boolean,
        displacementLiters: Double = 0.999,
        rpmSplit: Double = 1000.0
    ): Double? {
        val kelvin = intakeAirCelsius + 273.15
        if (!positive(kelvin) || !positive(airFuelRatio) || !positive(fuelDensityKgPerLiter)) {
            return null
        }
        val denominator = 287.05 * kelvin * airFuelRatio * fuelDensityKgPerLiter
        if (!positive(denominator)) return null
        val ve = if (rpm <= rpmSplit) lowRpmVolumetricEfficiency else highRpmVolumetricEfficiency
        if (fuelCut) return 0.0
        return 30.0 * displacementLiters * ve * mapKpa * rpm / denominator
    }

    /** ID 231. Zero de vazão é válido com o veículo em movimento. */
    fun instantConsumptionLitersPer100Km(fuelLitersPerHour: Double, speedKmh: Double): Double? =
        if (positive(speedKmh)) 100.0 * fuelLitersPerHour / speedKmh else null

    /** ID 232. Integração à direita com a vazão da amostra atual. */
    fun fuelUsedLiters(previousLiters: Double, currentLitersPerHour: Double, elapsedSeconds: Double): Double? =
        integrateRate(previousLiters, currentLitersPerHour, elapsedSeconds)

    /** ID 233. O tempo da sessão inclui as paradas. */
    fun averageSpeedKmh(distanceKm: Double, elapsedSeconds: Double): Double? =
        if (positive(elapsedSeconds)) 3600.0 * distanceKm / elapsedSeconds else null

    /** IDs 234, 632, 916 e 920. Passe os acumulados da sessão ou do período correspondente. */
    fun averageConsumptionLitersPer100Km(fuelLiters: Double, distanceKm: Double): Double? =
        if (positive(distanceKm)) 100.0 * fuelLiters / distanceKm else null

    /** ID 235. Integração à direita com a velocidade da amostra atual. */
    fun distanceKm(previousKm: Double, currentSpeedKmh: Double, elapsedSeconds: Double): Double? =
        integrateRate(previousKm, currentSpeedKmh, elapsedSeconds)

    /** ID 236. Use a amostra atual e a amostra de quatro intervalos atrás. */
    fun accelerationMetersPerSecondSquared(
        currentSpeedKmh: Double,
        olderSpeedKmh: Double,
        elapsedSeconds: Double
    ): Double? =
        if (positive(elapsedSeconds)) (currentSpeedKmh - olderSpeedKmh) / (3.6 * elapsedSeconds) else null

    /** ID 237. Passe o último barômetro válido ou use o padrão inicial observado. */
    fun boostBar(mapKpa: Double, barometricKpa: Double = 101.325): Double =
        (mapKpa - barometricKpa) / 100.0

    /** ID 238. Em kW, reproduz a escala do BRC com os parâmetros de exemplo do relatório. */
    fun powerKw(
        fuelLitersPerHour: Double,
        fuelDensityKgPerLiter: Double,
        lowerHeatingValueMjPerKg: Double,
        efficiency: Double
    ): Double =
        fuelLitersPerHour * fuelDensityKgPerLiter * lowerHeatingValueMjPerKg * efficiency / 3.6

    /**
     * ID 240. Use 1000 W/kW para potência física em kW ou o fator medido para reproduzir o BRC.
     */
    fun torqueNewtonMeters(power: Double, rpm: Double, wattsPerPowerUnit: Double): Double? {
        val radiansPerSecond = rpm * (2.0 * PI / 60.0)
        return if (positive(radiansPerSecond)) power * wattsPerPowerUnit / radiansPerSecond else null
    }

    /** IDs 630, 913 e 917. Cada período fornece seu próprio saldo. */
    fun distanceWithBalanceKm(priorDistanceKm: Double, sessionDistanceKm: Double): Double =
        priorDistanceKm + sessionDistanceKm

    /** IDs 631, 914 e 918. Cada período fornece seu próprio saldo. */
    fun fuelWithBalanceLiters(priorFuelLiters: Double, sessionFuelLiters: Double): Double =
        priorFuelLiters + sessionFuelLiters

    /** IDs 633, 634, 915 e 919. Custo na moeda do preço por litro. */
    fun fuelCost(fuelLiters: Double, pricePerLiter: Double): Double =
        fuelLiters * pricePerLiter

    /** ID 804. Média simples das amostras de consumo médio da sessão na janela inclusiva. */
    fun tenSecondAverageConsumption(
        samples: Iterable<TimedConsumption>,
        nowSeconds: Double
    ): Double? {
        var sum = 0.0
        var count = 0
        val start = nowSeconds - 10.0
        for (sample in samples) {
            if (sample.timeSeconds in start..nowSeconds) {
                sum += sample.litersPer100Km
                count++
            }
        }
        return if (count == 0) null else sum / count
    }

    /** ID 900. Uma casa decimal, com empates arredondados para o par. */
    fun rpmThousands(rpm: Double): Double = round(rpm / 100.0) / 10.0

    private fun integrateRate(previous: Double, currentPerHour: Double, elapsedSeconds: Double): Double? =
        if (positive(elapsedSeconds)) previous + currentPerHour * elapsedSeconds / 3600.0 else null

    private fun positive(value: Double): Boolean = value.isFinite() && value > 0.0
}
