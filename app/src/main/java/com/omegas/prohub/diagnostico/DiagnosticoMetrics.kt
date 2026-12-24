package com.omegas.prohub.diagnostico

import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.abs

/**
 * Cálculos derivados em tempo real (somente leitura), estilo Car Scanner, calibrados para
 * Peugeot 208 1.0 3 cilindros (999 cc, massa 1.140 kg com motorista, Cd·A 0,70 m², Crr 0,012,
 * torque máximo nominal 9,7 kgfm).
 */
object DiagnosticoMetrics {
    private const val GRAVITY = 9.80665
    private const val R_SPECIFIC_AIR = 287.05
    private const val KG_M3_PER_L = 1.0 // referência usada abaixo via densidade

    private val VE_RPM_BINS = doubleArrayOf(800.0, 1500.0, 2500.0, 3500.0, 4500.0, 5500.0)
    private val VE_MAP_BINS = doubleArrayOf(30.0, 50.0, 70.0, 90.0, 100.0)

    // Mapa VE estimado (fração 0..1) por RPM × MAP (kPa) para motor 1.0 3 cil. aspirado
    private val VE_TABLE = arrayOf(
        doubleArrayOf(0.62, 0.70, 0.76, 0.80, 0.81), // 800 rpm
        doubleArrayOf(0.66, 0.75, 0.82, 0.86, 0.88), // 1500 rpm
        doubleArrayOf(0.69, 0.78, 0.85, 0.90, 0.92), // 2500 rpm
        doubleArrayOf(0.70, 0.79, 0.86, 0.91, 0.93), // 3500 rpm
        doubleArrayOf(0.68, 0.76, 0.84, 0.88, 0.90), // 4500 rpm
        doubleArrayOf(0.64, 0.72, 0.79, 0.84, 0.86), // 5500 rpm
    )

    // Velocidade (km/h) a 1.000 rpm por marcha para Peugeot 208 1.0 Firefly 5M
    private val GEAR_KMH_PER_1000_RPM = doubleArrayOf(7.5, 13.8, 20.5, 27.5, 34.5)

    fun estimateVe(rpm: Double, mapKpa: Double): Double {
        if (!rpm.isFinite() || !mapKpa.isFinite()) return 0.80
        val r = rpm.coerceIn(VE_RPM_BINS.first(), VE_RPM_BINS.last())
        val m = mapKpa.coerceIn(VE_MAP_BINS.first(), VE_MAP_BINS.last())
        val ri = findBracket(VE_RPM_BINS, r)
        val mi = findBracket(VE_MAP_BINS, m)
        val r0 = VE_RPM_BINS[ri]; val r1 = VE_RPM_BINS[ri + 1]
        val m0 = VE_MAP_BINS[mi]; val m1 = VE_MAP_BINS[mi + 1]
        val fr = if (r1 > r0) (r - r0) / (r1 - r0) else 0.0
        val fm = if (m1 > m0) (m - m0) / (m1 - m0) else 0.0
        val v00 = VE_TABLE[ri][mi]
        val v10 = VE_TABLE[ri + 1][mi]
        val v01 = VE_TABLE[ri][mi + 1]
        val v11 = VE_TABLE[ri + 1][mi + 1]
        val v0 = v00 + (v10 - v00) * fr
        val v1 = v01 + (v11 - v01) * fr
        return (v0 + (v1 - v0) * fm).coerceIn(0.40, 1.05)
    }

    private fun findBracket(bins: DoubleArray, value: Double): Int {
        for (i in 0 until bins.size - 1) {
            if (value <= bins[i + 1]) return i
        }
        return bins.size - 2
    }

    /**
     * Vazão instantânea de gasolina (L/h) por Speed-Density (motor 4 tempos):
     *   ṁ_ar (kg/s) = (MAP_kPa × Vd_L × VE × RPM) / (120 × R_ar × T_K)
     *   ṁ_comb (kg/s) = ṁ_ar / AFR
     *   V̇_gasolina (L/h) = (ṁ_comb / ρ_gasolina) × 3600
     */
    fun gasolineFlowLh(
        rpm: Double?,
        mapKpa: Double?,
        iatC: Double?,
        ve: Double?,
        config: VehicleConfig,
        fuelCut: Boolean,
    ): Double? {
        if (rpm == null || mapKpa == null || !rpm.isFinite() || !mapKpa.isFinite()) return null
        if (rpm <= 0.0 || mapKpa <= 0.0) return 0.0
        if (fuelCut) return 0.0
        val tKelvin = (iatC ?: 30.0) + 273.15
        if (tKelvin <= 0.0) return null
        val effVe = ve ?: estimateVe(rpm, mapKpa)
        val airKgS = (mapKpa * config.displacementLiters * effVe * rpm) / (120.0 * R_SPECIFIC_AIR * tKelvin)
        val fuelKgS = airKgS / config.afrGasoline
        return (fuelKgS / config.gasolineDensityKgL) * 3600.0
    }

    /**
     * Vazão instantânea de GNV (m³/h):
     * 1) Se `gnvInjectorFlowM3PerHourAt1Ms > 0` e `gas_ms > 0`: usa `gas_ms × (rpm / 1000) × vazao_1ms`.
     * 2) Caso contrário: usa equivalente-gasolina × K (`equivalente_gasolina_x_k`).
     */
    fun gnvFlowM3h(
        gasMs: Double?,
        petrolMs: Double,
        rpm: Double?,
        gasolineEquivLh: Double?,
        activeK: Double?,
        config: VehicleConfig,
        fuelCut: Boolean,
    ): Pair<Double?, String> {
        if (fuelCut) return 0.0 to if (config.gnvInjectorFlowM3PerHourAt1Ms > 0.0) "injetor_gas_ms" else "equivalente_gasolina_x_k"
        if (config.gnvInjectorFlowM3PerHourAt1Ms > 0.0 && gasMs != null && gasMs > 0.0 && rpm != null && rpm > 0.0) {
            val m3h = gasMs * (rpm / 1000.0) * config.gnvInjectorFlowM3PerHourAt1Ms
            return m3h to "injetor_gas_ms"
        }
        if (gasolineEquivLh != null && gasolineEquivLh >= 0.0) {
            val kFactor = when {
                gasMs != null && gasMs > 0.0 && petrolMs > 0.3 -> (gasMs / petrolMs).coerceIn(0.6, 2.2)
                activeK != null && activeK in 0.6..2.2 -> activeK
                else -> 1.0
            }
            val m3h = gasolineEquivLh * config.gnvEquivM3PerLiter * kFactor
            return m3h to "equivalente_gasolina_x_k"
        }
        return null to "indisponivel"
    }

    fun detectGear(speedKmh: Double?, rpm: Double?): Int? {
        if (speedKmh == null || rpm == null || !speedKmh.isFinite() || !rpm.isFinite()) return null
        if (speedKmh < 3.0 || rpm < 600.0) return null
        val ratio = speedKmh / (rpm / 1000.0)
        var bestGear: Int? = null
        var bestErr = Double.MAX_VALUE
        for (i in GEAR_KMH_PER_1000_RPM.indices) {
            val ref = GEAR_KMH_PER_1000_RPM[i]
            val relErr = abs(ratio - ref) / ref
            if (relErr <= 0.22 && relErr < bestErr) {
                bestErr = relErr
                bestGear = i + 1
            }
        }
        return bestGear
    }

    data class DynamicPowerResult(
        val powerKw: Double,
        val powerCv: Double,
        val torqueNm: Double?,
        val torqueKgfm: Double?,
    )

    /**
     * Potência e torque por dinâmica longitudinal:
     *   F_total = Crr·m·g + 0,5·ρ·CdA·v² + m·a
     *   P (kW) = max(0, F_total · v) / 1000
     *   T (Nm) = P_W / (rpm · 2π / 60)
     */
    fun dynamicPowerTorque(
        speedKmh: Double?,
        accelMs2: Double?,
        rpm: Double?,
        config: VehicleConfig,
    ): DynamicPowerResult? {
        if (speedKmh == null || accelMs2 == null || !speedKmh.isFinite() || !accelMs2.isFinite()) return null
        if (speedKmh < 2.0) return null
        val v = speedKmh / 3.6
        val rollingN = config.crr * config.massKg * GRAVITY
        val aeroN = 0.5 * config.airDensityKgM3 * config.cdA * v * v
        val accelN = config.massKg * accelMs2
        val totalForceN = (rollingN + aeroN + accelN).coerceAtLeast(0.0)
        val powerKw = (totalForceN * v) / 1000.0
        val powerCv = powerKw * 1.35962
        val omega = if (rpm != null && rpm > 100.0) rpm * 2.0 * PI / 60.0 else null
        val torqueNm = omega?.let { (powerKw * 1000.0) / it }
        val torqueKgfm = torqueNm?.div(GRAVITY)
        return DynamicPowerResult(powerKw, powerCv, torqueNm, torqueKgfm)
    }

    data class LoadPowerResult(
        val torqueKgfm: Double,
        val torqueNm: Double,
        val powerKw: Double?,
    )

    fun loadPowerTorque(loadPct: Double?, rpm: Double?, config: VehicleConfig): LoadPowerResult? {
        if (loadPct == null || !loadPct.isFinite() || loadPct < 0.0) return null
        val torqueKgfm = (loadPct.coerceIn(0.0, 100.0) / 100.0) * config.nominalMaxTorqueKgfm
        val torqueNm = torqueKgfm * GRAVITY
        val powerKw = if (rpm != null && rpm > 0.0) torqueNm * (rpm * 2.0 * PI / 60.0) / 1000.0 else null
        return LoadPowerResult(torqueKgfm, torqueNm, powerKw)
    }

    fun classifyMixture(o2Window: List<Double>, latestO2: Double?): Pair<String, String> {
        if (latestO2 == null || !latestO2.isFinite()) return "DESCONHECIDO" to "—"
        if (o2Window.size >= 3) {
            val minV = o2Window.minOrNull() ?: latestO2
            val maxV = o2Window.maxOrNull() ?: latestO2
            if (minV < 0.35 && maxV > 0.60) {
                return "OK_OSCILANDO" to "OK (ciclando 0,1–0,8 V)"
            }
        }
        return when {
            latestO2 < 0.20 -> "POBRE" to "Pobre (<0,20 V)"
            latestO2 > 0.75 -> "RICA" to "Rica (>0,75 V)"
            else -> "ESTAVEL_INTERMEDIARIA" to "Estável"
        }
    }

    fun analyzeTiming(timingDeg: Double?, prevTimingDeg: Double?, mapKpa: Double?): String {
        if (timingDeg == null || !timingDeg.isFinite()) return "DESCONHECIDO"
        if (prevTimingDeg != null && prevTimingDeg.isFinite() && mapKpa != null && mapKpa >= 65.0) {
            if (prevTimingDeg - timingDeg >= 6.0) return "RETARDO_CARGA"
        }
        return "NORMAL"
    }

    fun compute(
        frame: DiagnosticoFrame,
        config: VehicleConfig,
        accelMs2: Double?,
        o2Window: List<Double>,
        prevTimingDeg: Double?,
    ): DerivedMetrics {
        val rpm = frame.effectiveRpm
        val mapKpa = frame.effectiveMapKpa
        val speed = frame.effectiveSpeedKmh
        val fuelCut = frame.fuelState == "CUTOFF" ||
            (rpm != null && rpm >= 1200.0 && frame.hasMp48 && frame.petrolMs < 0.70 && frame.gasRaw == 0)

        val ve = if (rpm != null && mapKpa != null && rpm > 0.0 && mapKpa > 0.0) estimateVe(rpm, mapKpa) else null
        val gasLh = gasolineFlowLh(rpm, mapKpa, frame.effectiveIatC, ve, config, fuelCut)
        val gasL100 = if (gasLh != null && speed != null && speed >= 3.0) (100.0 * gasLh / speed) else null
        val gasKmL = if (gasLh != null && gasLh > 0.01 && speed != null && speed >= 3.0) (speed / gasLh) else null

        val isGnv = frame.fuelState == "GNV"
        val (gnvM3h, gnvMethod) = if (isGnv || (frame.gasMs != null && frame.gasMs > 0.0)) {
            gnvFlowM3h(frame.gasMs, frame.petrolMs, rpm, gasLh, frame.activeK, config, fuelCut)
        } else {
            null to "indisponivel"
        }
        val gnvM3100 = if (gnvM3h != null && speed != null && speed >= 3.0) (100.0 * gnvM3h / speed) else null
        val gnvKmM3 = if (gnvM3h != null && gnvM3h > 0.01 && speed != null && speed >= 3.0) (speed / gnvM3h) else null

        val costPerKm = when {
            isGnv && gnvM3100 != null -> (gnvM3100 / 100.0) * config.priceGnvBrl
            !isGnv && !fuelCut && gasL100 != null -> (gasL100 / 100.0) * config.priceGasolineBrl
            fuelCut && speed != null && speed >= 3.0 -> 0.0
            else -> null
        }

        val dyn = dynamicPowerTorque(speed, accelMs2, rpm, config)
        val load = loadPowerTorque(frame.obdLoadPct, rpm, config)
        val gear = detectGear(speed, rpm)
        val (mixStatus, mixLabel) = classifyMixture(o2Window, frame.obdO2B1S1V)
        val timingStatus = analyzeTiming(frame.obdTimingDeg, prevTimingDeg, mapKpa)

        return DerivedMetrics(
            vePct = ve?.times(100.0),
            gasolineLh = gasLh,
            gasolineLPer100km = gasL100,
            gasolineKmPerL = gasKmL,
            gnvM3h = gnvM3h,
            gnvM3Per100km = gnvM3100,
            gnvKmPerM3 = gnvKmM3,
            gnvMethod = gnvMethod,
            costPerKmBrl = costPerKm,
            powerDynKw = dyn?.powerKw,
            powerDynCv = dyn?.powerCv,
            torqueDynNm = dyn?.torqueNm,
            torqueDynKgfm = dyn?.torqueKgfm,
            gear = gear,
            accelMs2 = accelMs2,
            torqueLoadKgfm = load?.torqueKgfm,
            torqueLoadNm = load?.torqueNm,
            powerLoadKw = load?.powerKw,
            mixtureStatus = mixStatus,
            mixtureLabel = mixLabel,
            timingStatus = timingStatus,
            timingDeg = frame.obdTimingDeg,
        )
    }
}

class TripStatsAccumulator {
    var totalSeconds: Double = 0.0
        private set
    var gnvSeconds: Double = 0.0
        private set
    var petrolSeconds: Double = 0.0
        private set
    var idleSeconds: Double = 0.0
        private set
    var distanceKm: Double = 0.0
        private set
    var gasolineUsedLiters: Double = 0.0
        private set
    var gnvUsedM3: Double = 0.0
        private set
    var totalCostBrl: Double = 0.0
        private set
    var maxSpeedKmh: Double = 0.0
        private set
    var maxPowerKw: Double = 0.0
        private set
    var maxTorqueKgfm: Double = 0.0
        private set
    var o2PoorSamples: Long = 0L
        private set
    var o2RichSamples: Long = 0L
        private set
    var o2OkSamples: Long = 0L
        private set
    var timingRetardCount: Long = 0L
        private set
    var samplesCount: Long = 0L
        private set

    private var lastElapsedMs: Long? = null
    private var lastTimingStatus: String = "DESCONHECIDO"

    fun accept(frame: DiagnosticoFrame, metrics: DerivedMetrics, config: VehicleConfig) {
        samplesCount++
        val prev = lastElapsedMs
        lastElapsedMs = frame.elapsedMs
        val dtSec = if (prev != null && frame.elapsedMs > prev) {
            ((frame.elapsedMs - prev) / 1000.0).coerceAtMost(2.5)
        } else 0.0

        if (dtSec > 0.0) {
            totalSeconds += dtSec
            when (frame.fuelState) {
                "GNV" -> gnvSeconds += dtSec
                "GASOLINA" -> petrolSeconds += dtSec
            }
            val speed = frame.effectiveSpeedKmh
            if ((speed == null || speed < 2.0) && (frame.effectiveRpm ?: 0.0) in 400.0..1200.0) {
                idleSeconds += dtSec
            }
            if (speed != null && speed.isFinite() && speed >= 0.0) {
                distanceKm += speed * dtSec / 3600.0
                if (speed > maxSpeedKmh) maxSpeedKmh = speed
            }
            if (frame.fuelState == "GNV") {
                val m3h = metrics.gnvM3h ?: 0.0
                val dm3 = m3h * dtSec / 3600.0
                gnvUsedM3 += dm3
                totalCostBrl += dm3 * config.priceGnvBrl
            } else if (frame.fuelState == "GASOLINA") {
                val lh = metrics.gasolineLh ?: 0.0
                val dl = lh * dtSec / 3600.0
                gasolineUsedLiters += dl
                totalCostBrl += dl * config.priceGasolineBrl
            }
        }

        val p = metrics.powerDynKw ?: metrics.powerLoadKw
        if (p != null && p > maxPowerKw) maxPowerKw = p
        val t = metrics.torqueDynKgfm ?: metrics.torqueLoadKgfm
        if (t != null && t > maxTorqueKgfm) maxTorqueKgfm = t

        when (metrics.mixtureStatus) {
            "POBRE" -> o2PoorSamples++
            "RICA" -> o2RichSamples++
            "OK_OSCILANDO" -> o2OkSamples++
        }
        if (metrics.timingStatus == "RETARDO_CARGA" && lastTimingStatus != "RETARDO_CARGA") {
            timingRetardCount++
        }
        lastTimingStatus = metrics.timingStatus
    }

    val avgSpeedKmh: Double?
        get() = if (totalSeconds > 1.0 && distanceKm > 0.0) 3600.0 * distanceKm / totalSeconds else null

    val avgGasolineL100: Double?
        get() = if (distanceKm >= 0.05 && gasolineUsedLiters > 0.0) 100.0 * gasolineUsedLiters / distanceKm else null

    val avgGasolineKmL: Double?
        get() = if (distanceKm >= 0.05 && gasolineUsedLiters > 0.001) distanceKm / gasolineUsedLiters else null

    val avgGnvM3100: Double?
        get() = if (distanceKm >= 0.05 && gnvUsedM3 > 0.0) 100.0 * gnvUsedM3 / distanceKm else null

    val avgGnvKmM3: Double?
        get() = if (distanceKm >= 0.05 && gnvUsedM3 > 0.001) distanceKm / gnvUsedM3 else null

    val avgCostPerKmBrl: Double?
        get() = if (distanceKm >= 0.05) totalCostBrl / distanceKm else null

    fun toJson(): JSONObject = JSONObject()
        .put("samplesCount", samplesCount)
        .put("totalSeconds", totalSeconds)
        .put("gnvSeconds", gnvSeconds)
        .put("petrolSeconds", petrolSeconds)
        .put("idleSeconds", idleSeconds)
        .put("distanceKm", distanceKm)
        .put("gasolineUsedLiters", gasolineUsedLiters)
        .put("gnvUsedM3", gnvUsedM3)
        .put("totalCostBrl", totalCostBrl)
        .put("avgSpeedKmh", avgSpeedKmh ?: JSONObject.NULL)
        .put("maxSpeedKmh", if (maxSpeedKmh > 0.0) maxSpeedKmh else JSONObject.NULL)
        .put("maxPowerKw", if (maxPowerKw > 0.0) maxPowerKw else JSONObject.NULL)
        .put("maxTorqueKgfm", if (maxTorqueKgfm > 0.0) maxTorqueKgfm else JSONObject.NULL)
        .put("avgGasolineL100", avgGasolineL100 ?: JSONObject.NULL)
        .put("avgGasolineKmL", avgGasolineKmL ?: JSONObject.NULL)
        .put("avgGnvM3100", avgGnvM3100 ?: JSONObject.NULL)
        .put("avgGnvKmM3", avgGnvKmM3 ?: JSONObject.NULL)
        .put("avgCostPerKmBrl", avgCostPerKmBrl ?: JSONObject.NULL)
        .put("o2PoorSamples", o2PoorSamples)
        .put("o2RichSamples", o2RichSamples)
        .put("o2OkSamples", o2OkSamples)
        .put("timingRetardCount", timingRetardCount)
}
