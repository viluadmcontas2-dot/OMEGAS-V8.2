package com.omegas.prohub.diagnostico

import org.json.JSONArray
import org.json.JSONObject

/**
 * Modelos puros da inteligência embarcada somente-leitura (Peugeot 208 1.0 3 cil. 999 cc + MP48 + OBD).
 * Valores ausentes permanecem `null` ("—"), nunca convertidos em 0.
 */
data class VehicleConfig(
    val displacementLiters: Double = 0.999,
    val massKg: Double = 1140.0,
    val cdA: Double = 0.70,
    val crr: Double = 0.012,
    val airDensityKgM3: Double = 1.184,
    val afrGasoline: Double = 14.7,
    val gasolineDensityKgL: Double = 0.745,
    val nominalMaxTorqueKgfm: Double = 9.7,
    val priceGasolineBrl: Double = 6.20,
    val priceGnvBrl: Double = 4.60,
    val gnvInjectorFlowM3PerHourAt1Ms: Double = 0.0,
    val gnvEquivM3PerLiter: Double = 0.90,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("displacementLiters", displacementLiters)
        .put("massKg", massKg)
        .put("cdA", cdA)
        .put("crr", crr)
        .put("afrGasoline", afrGasoline)
        .put("gasolineDensityKgL", gasolineDensityKgL)
        .put("nominalMaxTorqueKgfm", nominalMaxTorqueKgfm)
        .put("priceGasolineBrl", priceGasolineBrl)
        .put("priceGnvBrl", priceGnvBrl)
        .put("gnvInjectorFlowM3PerHourAt1Ms", gnvInjectorFlowM3PerHourAt1Ms)
        .put("gnvEquivM3PerLiter", gnvEquivM3PerLiter)
}

data class ObdSnapshot(
    val connected: Boolean = false,
    val state: String = "desconectado",
    val deviceName: String = "",
    val deviceAddress: String = "",
    val protocol: String = "",
    val error: String? = null,
    val supportedPids: List<String> = emptyList(),
    val rpm: Double? = null,
    val mapKpa: Double? = null,
    val o2B1S1V: Double? = null,
    val o2B1S1TrimPct: Double? = null,
    val o2B1S2V: Double? = null,
    val o2B1S2TrimPct: Double? = null,
    val tpsPct: Double? = null,
    val relTpsPct: Double? = null,
    val tpsBPct: Double? = null,
    val pedalDPct: Double? = null,
    val pedalEPct: Double? = null,
    val speedKmh: Double? = null,
    val loadPct: Double? = null,
    val ectC: Double? = null,
    val stftPct: Double? = null,
    val ltftPct: Double? = null,
    val timingDeg: Double? = null,
    val iatC: Double? = null,
    val voltageV: Double? = null,
    val dtcCodes: List<String> = emptyList(),
    val lastSampleElapsedMs: Long = 0L,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("connected", connected)
        .put("state", state)
        .put("deviceName", deviceName)
        .put("deviceAddress", deviceAddress)
        .put("protocol", protocol)
        .put("error", error ?: JSONObject.NULL)
        .put("supportedPids", JSONArray(supportedPids))
        .put("rpm", rpm ?: JSONObject.NULL)
        .put("mapKpa", mapKpa ?: JSONObject.NULL)
        .put("o2B1S1V", o2B1S1V ?: JSONObject.NULL)
        .put("o2B1S1TrimPct", o2B1S1TrimPct ?: JSONObject.NULL)
        .put("o2B1S2V", o2B1S2V ?: JSONObject.NULL)
        .put("o2B1S2TrimPct", o2B1S2TrimPct ?: JSONObject.NULL)
        .put("tpsPct", tpsPct ?: JSONObject.NULL)
        .put("relTpsPct", relTpsPct ?: JSONObject.NULL)
        .put("tpsBPct", tpsBPct ?: JSONObject.NULL)
        .put("pedalDPct", pedalDPct ?: JSONObject.NULL)
        .put("pedalEPct", pedalEPct ?: JSONObject.NULL)
        .put("speedKmh", speedKmh ?: JSONObject.NULL)
        .put("loadPct", loadPct ?: JSONObject.NULL)
        .put("ectC", ectC ?: JSONObject.NULL)
        .put("stftPct", stftPct ?: JSONObject.NULL)
        .put("ltftPct", ltftPct ?: JSONObject.NULL)
        .put("timingDeg", timingDeg ?: JSONObject.NULL)
        .put("iatC", iatC ?: JSONObject.NULL)
        .put("voltageV", voltageV ?: JSONObject.NULL)
        .put("dtcCodes", JSONArray(dtcCodes))
}

data class DiagnosticoFrame(
    val wallMs: Long,
    val elapsedMs: Long,
    val hasMp48: Boolean,
    val rpm: Int = 0,
    val rpmPerCycle: Int = 0,
    val mapBar: Double = 0.0,
    val petrolMs: Double = 0.0,
    val gasMs: Double? = null,
    val petrolRaw: Int = 0,
    val gasRaw: Int = 0,
    val gasPressureAbsBar: Double = 0.0,
    val pressureDiffBar: Double = 0.0,
    val waterC: Int? = null,
    val gasC: Int? = null,
    val ecuVoltageV: Double? = null,
    val fuelState: String = "DESCONHECIDO",
    val stateRaw: String = "",
    val fuelByte: Int = 0,
    val byte10: Int = 0,
    val levelRaw: Int? = null,
    val plausible: Boolean = true,
    val activeK: Double? = null,
    val obdConnected: Boolean = false,
    val obdRpm: Double? = null,
    val obdMapKpa: Double? = null,
    val obdO2B1S1V: Double? = null,
    val obdO2B1S1TrimPct: Double? = null,
    val obdO2B1S2V: Double? = null,
    val obdTpsPct: Double? = null,
    val obdRelTpsPct: Double? = null,
    val obdTpsBPct: Double? = null,
    val obdPedalDPct: Double? = null,
    val obdPedalEPct: Double? = null,
    val obdSpeedKmh: Double? = null,
    val obdLoadPct: Double? = null,
    val obdEctC: Double? = null,
    val obdStftPct: Double? = null,
    val obdLtftPct: Double? = null,
    val obdTimingDeg: Double? = null,
    val obdIatC: Double? = null,
    val obdVoltageV: Double? = null,
    val obdDtcCodes: List<String> = emptyList(),
    val gpsSpeedKmh: Double? = null,
) {
    val effectiveRpm: Double?
        get() = when {
            hasMp48 -> rpm.toDouble()
            obdRpm != null -> obdRpm
            else -> null
        }

    val effectiveMapKpa: Double?
        get() = when {
            hasMp48 && mapBar > 0.0 -> mapBar * 100.0
            obdMapKpa != null && obdMapKpa > 0.0 -> obdMapKpa
            else -> null
        }

    val effectiveMapBar: Double?
        get() = effectiveMapKpa?.div(100.0)

    val effectiveIatC: Double?
        get() = obdIatC ?: gasC?.toDouble()

    val effectiveSpeedKmh: Double?
        get() = obdSpeedKmh ?: gpsSpeedKmh

    val effectiveVoltageV: Double?
        get() = obdVoltageV ?: ecuVoltageV?.takeIf { it > 1.0 }

    val effectiveWaterC: Double?
        get() = obdEctC ?: waterC?.toDouble()

    val effectivePedalPct: Double?
        get() = obdPedalDPct ?: obdPedalEPct
}

data class SourceAges(
    val mp48AgeMs: Long? = null,
    val obdAgeMs: Long? = null,
    val obdFastAgeMs: Long? = null,
    val obdSlowAgeMs: Long? = null,
    val gpsAgeMs: Long? = null,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("mp48AgeMs", mp48AgeMs ?: JSONObject.NULL)
        .put("obdAgeMs", obdAgeMs ?: JSONObject.NULL)
        .put("obdFastAgeMs", obdFastAgeMs ?: JSONObject.NULL)
        .put("obdSlowAgeMs", obdSlowAgeMs ?: JSONObject.NULL)
        .put("gpsAgeMs", gpsAgeMs ?: JSONObject.NULL)
}

data class GasolineLineReference(
    val cellKey: String,
    val n: Long,
    val petrolRefMs: Double?,
    val o2RefV: Double?,
    val stftRefPct: Double?,
    val ltftRefPct: Double?,
    val torqueRefNm: Double?,
    val rpmStdRef: Double?,
    val equivEffective: Double?,
    val kApplied: Double?,
    val kDeviationPct: Double?,
    val kOffFlag: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("cellKey", cellKey)
        .put("n", n)
        .put("petrolRefMs", petrolRefMs ?: JSONObject.NULL)
        .put("o2RefV", o2RefV ?: JSONObject.NULL)
        .put("stftRefPct", stftRefPct ?: JSONObject.NULL)
        .put("ltftRefPct", ltftRefPct ?: JSONObject.NULL)
        .put("torqueRefNm", torqueRefNm ?: JSONObject.NULL)
        .put("rpmStdRef", rpmStdRef ?: JSONObject.NULL)
        .put("equivEffective", equivEffective ?: JSONObject.NULL)
        .put("kApplied", kApplied ?: JSONObject.NULL)
        .put("kDeviationPct", kDeviationPct ?: JSONObject.NULL)
        .put("kOffFlag", kOffFlag)
}

data class VirtualObdEstimate(
    val o2EstV: Double? = null,
    val o2StateEst: String? = null,
    val stftEstPct: Double? = null,
    val ltftEstPct: Double? = null,
    val loadEstPct: Double? = null,
    val tpsEstPct: Double? = null,
    val speedEstKmh: Double? = null,
    val torqueEstNm: Double? = null,
    val confidence: Double? = null,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("o2EstV", o2EstV ?: JSONObject.NULL)
        .put("o2StateEst", o2StateEst ?: JSONObject.NULL)
        .put("stftEstPct", stftEstPct ?: JSONObject.NULL)
        .put("ltftEstPct", ltftEstPct ?: JSONObject.NULL)
        .put("loadEstPct", loadEstPct ?: JSONObject.NULL)
        .put("tpsEstPct", tpsEstPct ?: JSONObject.NULL)
        .put("speedEstKmh", speedEstKmh ?: JSONObject.NULL)
        .put("torqueEstNm", torqueEstNm ?: JSONObject.NULL)
        .put("confidence", confidence ?: JSONObject.NULL)
}

data class EcuReadOnlyParams(
    val antiStallo: IntArray? = null,
    val rifPressDiff0Mbar: Int? = null,
    val tempoRitornoBenzinaS: Int? = null,
    val tempRidCambioC: Int? = null,
    val kMapGrid: Array<IntArray>? = null,
    val rpmBins: IntArray? = null,
    val petrolBins: DoubleArray? = null,
    val kCurveAvg: Double? = null,
    val kCurveFactors: DoubleArray? = null,
    val kCurvePetrolAxis: DoubleArray? = null,
    val extraInj0: Int? = null,
    val giriMinCambio: Int? = null,
    val flatParams: Map<String, String> = emptyMap(),
) {
    fun lookupKCell(rpm: Double, petrolMs: Double): Pair<Pair<Int, Int>, Int>? {
        val grid = kMapGrid ?: return null
        val rpms = rpmBins ?: return null
        val pBins = petrolBins ?: return null
        if (grid.isEmpty() || rpms.isEmpty() || pBins.isEmpty()) return null
        val row = pBins.indices.minByOrNull { kotlin.math.abs(pBins[it] - petrolMs) } ?: return null
        val col = rpms.indices.minByOrNull { kotlin.math.abs(rpms[it] - rpm) } ?: return null
        val value = grid.getOrNull(row)?.getOrNull(col) ?: return null
        return (row to col) to value
    }

    fun interpolateKMap(rpm: Double, petrolMs: Double): Double? =
        KInterpolation.interpolateKMap(kMapGrid, rpmBins, petrolBins, rpm, petrolMs)

    fun interpolateKCurve(petrolMs: Double): Double? =
        KInterpolation.interpolateKCurve(kCurveFactors, kCurvePetrolAxis, petrolMs)

    fun effectiveAppliedK(rpm: Double, petrolMs: Double): Double? =
        KInterpolation.effectiveAppliedK(interpolateKMap(rpm, petrolMs), interpolateKCurve(petrolMs))
}

data class DerivedMetrics(
    val vePct: Double? = null,
    val gasolineLh: Double? = null,
    val gasolineLPer100km: Double? = null,
    val gasolineKmPerL: Double? = null,
    val gnvM3h: Double? = null,
    val gnvM3Per100km: Double? = null,
    val gnvKmPerM3: Double? = null,
    val gnvMethod: String = "indisponivel",
    val costPerKmBrl: Double? = null,
    val powerDynKw: Double? = null,
    val powerDynCv: Double? = null,
    val torqueDynNm: Double? = null,
    val torqueDynKgfm: Double? = null,
    val gear: Int? = null,
    val accelMs2: Double? = null,
    val torqueLoadKgfm: Double? = null,
    val torqueLoadNm: Double? = null,
    val powerLoadKw: Double? = null,
    val mixtureStatus: String = "DESCONHECIDO",
    val mixtureLabel: String = "—",
    val timingStatus: String = "DESCONHECIDO",
    val timingDeg: Double? = null,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("vePct", vePct ?: JSONObject.NULL)
        .put("gasolineLh", gasolineLh ?: JSONObject.NULL)
        .put("gasolineLPer100km", gasolineLPer100km ?: JSONObject.NULL)
        .put("gasolineKmPerL", gasolineKmPerL ?: JSONObject.NULL)
        .put("gnvM3h", gnvM3h ?: JSONObject.NULL)
        .put("gnvM3Per100km", gnvM3Per100km ?: JSONObject.NULL)
        .put("gnvKmPerM3", gnvKmPerM3 ?: JSONObject.NULL)
        .put("gnvMethod", gnvMethod)
        .put("costPerKmBrl", costPerKmBrl ?: JSONObject.NULL)
        .put("powerDynKw", powerDynKw ?: JSONObject.NULL)
        .put("powerDynCv", powerDynCv ?: JSONObject.NULL)
        .put("torqueDynNm", torqueDynNm ?: JSONObject.NULL)
        .put("torqueDynKgfm", torqueDynKgfm ?: JSONObject.NULL)
        .put("gear", gear ?: JSONObject.NULL)
        .put("accelMs2", accelMs2 ?: JSONObject.NULL)
        .put("torqueLoadKgfm", torqueLoadKgfm ?: JSONObject.NULL)
        .put("torqueLoadNm", torqueLoadNm ?: JSONObject.NULL)
        .put("powerLoadKw", powerLoadKw ?: JSONObject.NULL)
        .put("mixtureStatus", mixtureStatus)
        .put("mixtureLabel", mixtureLabel)
        .put("timingStatus", timingStatus)
        .put("timingDeg", timingDeg ?: JSONObject.NULL)
}

enum class DiagnosticoEventType(val wireName: String, val labelPt: String) {
    APAGOU("apagou", "Motor apagou"),
    QUASE_APAGOU("quase_apagou", "Quase apagou (tropeço)"),
    SAIDA_EMBREAGEM("saida_embreagem", "Saída só na embreagem"),
    RETOMADA_BAIXA("retomada_baixa", "Retomada em baixa"),
    SAIDA_CORTE("saida_corte", "Saída do corte"),
    ACAO_ANTI_APAGAO("acao_anti_apagao", "Ação do anti-apagão"),
    TROCA_COMBUSTIVEL("troca_combustivel", "Troca de combustível"),
    VOLTA_AUTOMATICA_GASOLINA("volta_automatica_gasolina", "Volta automática à gasolina"),
}

enum class VoltaGasolinaTrigger {
    PRESSAO_ABAIXO_DO_LIMIAR,
    TANQUE_BAIXO,
    REDUTOR_FRIO,
    ANTI_APAGAO,
    FALHA_CENTRAL,
    INDETERMINADO,
}

data class RpmTrajectoryPoint(
    val offsetMs: Long,
    val rpm: Double,
) {
    fun toJson(): JSONObject = JSONObject().put("offsetMs", offsetMs).put("rpm", rpm)
}

data class DiagnosticoEvent(
    val id: String,
    val type: DiagnosticoEventType,
    val wallMs: Long,
    val elapsedMs: Long,
    val windowStartWallMs: Long,
    val windowEndWallMs: Long,
    val fuel: String,
    val rpmStart: Double,
    val rpmMin: Double,
    val dRpmDt: Double,
    val mapBar: Double,
    val petrolMs: Double,
    val gasMs: Double?,
    val gasPetrolRatio: Double?,
    val kCellRow: Int?,
    val kCellCol: Int?,
    val kCellValue: Int?,
    val antiStalloEnteredBeforeMin: Boolean,
    val gasPressureAbsBar: Double?,
    val pressureDiffBar: Double?,
    val waterC: Double?,
    val gasC: Double?,
    val levelRaw: Int?,
    val voltageV: Double?,
    val obdO2V: Double?,
    val obdPedalPct: Double?,
    val obdTpsPct: Double?,
    val obdSpeedKmh: Double?,
    val obdTimingDeg: Double?,
    val obdStftPct: Double?,
    val obdLtftPct: Double?,
    val obdLoadPct: Double?,
    val obdTorqueKgfm: Double?,
    val voltaGasolinaTrigger: VoltaGasolinaTrigger? = null,
    val causeCode: String,
    val causeText: String,
    val baselineComparison: JSONObject? = null,
    val trajectory: List<RpmTrajectoryPoint> = emptyList(),
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("type", type.wireName)
        .put("label", type.labelPt)
        .put("wallMs", wallMs)
        .put("elapsedMs", elapsedMs)
        .put("windowStartWallMs", windowStartWallMs)
        .put("windowEndWallMs", windowEndWallMs)
        .put("fuel", fuel)
        .put("rpmStart", rpmStart)
        .put("rpmMin", rpmMin)
        .put("dRpmDt", dRpmDt)
        .put("mapBar", mapBar)
        .put("petrolMs", petrolMs)
        .put("gasMs", gasMs ?: JSONObject.NULL)
        .put("gasPetrolRatio", gasPetrolRatio ?: JSONObject.NULL)
        .put("kCellRow", kCellRow ?: JSONObject.NULL)
        .put("kCellCol", kCellCol ?: JSONObject.NULL)
        .put("kCellValue", kCellValue ?: JSONObject.NULL)
        .put("antiStalloBeforeMin", antiStalloEnteredBeforeMin)
        .put("gasPressureAbsBar", gasPressureAbsBar ?: JSONObject.NULL)
        .put("pressureDiffBar", pressureDiffBar ?: JSONObject.NULL)
        .put("waterC", waterC ?: JSONObject.NULL)
        .put("gasC", gasC ?: JSONObject.NULL)
        .put("levelRaw", levelRaw ?: JSONObject.NULL)
        .put("voltageV", voltageV ?: JSONObject.NULL)
        .put("obdO2V", obdO2V ?: JSONObject.NULL)
        .put("obdPedalPct", obdPedalPct ?: JSONObject.NULL)
        .put("obdTpsPct", obdTpsPct ?: JSONObject.NULL)
        .put("obdSpeedKmh", obdSpeedKmh ?: JSONObject.NULL)
        .put("obdTimingDeg", obdTimingDeg ?: JSONObject.NULL)
        .put("obdStftPct", obdStftPct ?: JSONObject.NULL)
        .put("obdLtftPct", obdLtftPct ?: JSONObject.NULL)
        .put("obdLoadPct", obdLoadPct ?: JSONObject.NULL)
        .put("obdTorqueKgfm", obdTorqueKgfm ?: JSONObject.NULL)
        .put("voltaGasolinaTrigger", voltaGasolinaTrigger?.name ?: JSONObject.NULL)
        .put("causeCode", causeCode)
        .put("causeText", causeText)
        .put("baselineComparison", baselineComparison ?: JSONObject.NULL)
        .put("trajectory", JSONArray(trajectory.map { it.toJson() }))
}

data class DiagnosticoSuggestion(
    val id: String,
    val targetType: String,
    val parameter: String,
    val currentValue: String,
    val suggestedValue: String,
    val deltaPct: Double? = null,
    val evidenceCount: Int,
    val infoWeight: Double = evidenceCount.toDouble(),
    val confidencePct: Int = 50,
    val confidenceLabel: String = "MEDIA",
    val evidenceSummary: String,
    val reason: String,
    val readOnly: Boolean = true,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("targetType", targetType)
        .put("parameter", parameter)
        .put("currentValue", currentValue)
        .put("suggestedValue", suggestedValue)
        .put("deltaPct", deltaPct ?: JSONObject.NULL)
        .put("evidenceCount", evidenceCount)
        .put("infoWeight", infoWeight)
        .put("confidencePct", confidencePct)
        .put("confidenceLabel", confidenceLabel)
        .put("evidenceSummary", evidenceSummary)
        .put("reason", reason)
        .put("readOnly", true)
}

data class ParameterChangeEntry(
    val id: String,
    val wallMs: Long,
    val parameter: String,
    val oldValue: String,
    val newValue: String,
    val epochBeforeId: String,
    val epochAfterId: String,
    val unit: String = "",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("wallMs", wallMs)
        .put("parameter", parameter)
        .put("oldValue", oldValue)
        .put("newValue", newValue)
        .put("epochBeforeId", epochBeforeId)
        .put("epochAfterId", epochAfterId)
        .put("unit", unit)

    companion object {
        fun fromJson(o: JSONObject): ParameterChangeEntry = ParameterChangeEntry(
            id = o.optString("id"),
            wallMs = o.optLong("wallMs"),
            parameter = o.optString("parameter"),
            oldValue = o.optString("oldValue"),
            newValue = o.optString("newValue"),
            epochBeforeId = o.optString("epochBeforeId"),
            epochAfterId = o.optString("epochAfterId"),
            unit = o.optString("unit"),
        )
    }
}

data class ChangeEffectVerdict(
    val change: ParameterChangeEntry,
    val comparableCells: Int,
    val samplesBefore: Long,
    val samplesAfter: Long,
    val hoursBefore: Double,
    val hoursAfter: Double,
    val sufficientData: Boolean,
    val voltaGasolinaRateBefore: Double?,
    val voltaGasolinaRateAfter: Double?,
    val antiApagaoRateBefore: Double?,
    val antiApagaoRateAfter: Double?,
    val quaseApagouRateBefore: Double?,
    val quaseApagouRateAfter: Double?,
    val apagouRateBefore: Double?,
    val apagouRateAfter: Double?,
    val o2PoorPctDelta: Double?,
    val o2RichPctDelta: Double?,
    val stftDeltaPct: Double?,
    val ltftDeltaPct: Double?,
    val gasPetrolRatioDelta: Double?,
    val pickupTorqueDeltaKgfm: Double?,
    val consumptionDelta: Double?,
    val verdict: String,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("change", change.toJson())
        .put("comparableCells", comparableCells)
        .put("samplesBefore", samplesBefore)
        .put("samplesAfter", samplesAfter)
        .put("hoursBefore", hoursBefore)
        .put("hoursAfter", hoursAfter)
        .put("sufficientData", sufficientData)
        .put("voltaGasolinaRateBefore", voltaGasolinaRateBefore ?: JSONObject.NULL)
        .put("voltaGasolinaRateAfter", voltaGasolinaRateAfter ?: JSONObject.NULL)
        .put("antiApagaoRateBefore", antiApagaoRateBefore ?: JSONObject.NULL)
        .put("antiApagaoRateAfter", antiApagaoRateAfter ?: JSONObject.NULL)
        .put("quaseApagouRateBefore", quaseApagouRateBefore ?: JSONObject.NULL)
        .put("quaseApagouRateAfter", quaseApagouRateAfter ?: JSONObject.NULL)
        .put("apagouRateBefore", apagouRateBefore ?: JSONObject.NULL)
        .put("apagouRateAfter", apagouRateAfter ?: JSONObject.NULL)
        .put("o2PoorPctDelta", o2PoorPctDelta ?: JSONObject.NULL)
        .put("o2RichPctDelta", o2RichPctDelta ?: JSONObject.NULL)
        .put("stftDeltaPct", stftDeltaPct ?: JSONObject.NULL)
        .put("ltftDeltaPct", ltftDeltaPct ?: JSONObject.NULL)
        .put("gasPetrolRatioDelta", gasPetrolRatioDelta ?: JSONObject.NULL)
        .put("pickupTorqueDeltaKgfm", pickupTorqueDeltaKgfm ?: JSONObject.NULL)
        .put("consumptionDelta", consumptionDelta ?: JSONObject.NULL)
        .put("verdict", verdict)
}
