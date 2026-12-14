package com.omegas.prohub.obd

/** Modo 01 padrão (SAE J1979). Fórmulas conferidas na norma; PID fora da tabela continua gravado cru. */
internal object ObdPids {
    class Def(val name: String, val size: Int, val fast: Boolean = false, val decode: (IntArray) -> Double)

    private fun u16(d: IntArray) = d[0] * 256 + d[1]
    private fun pct(d: IntArray) = d[0] * 100.0 / 255
    private fun trim(d: IntArray) = (d[0] - 128) * 100.0 / 128

    val table: Map<Int, Def> = mapOf(
        0x01 to Def("monitorStatus", 4) { it[0].toDouble() },
        0x03 to Def("fuelSysStatus", 2) { it[0].toDouble() },
        0x13 to Def("o2Present", 1) { it[0].toDouble() },
        0x1C to Def("obdStd", 1) { it[0].toDouble() },
        0x04 to Def("loadPct", 1, true, ::pct),
        0x05 to Def("ectC", 1) { it[0] - 40.0 },
        0x06 to Def("stftB1", 1, true, ::trim), 0x07 to Def("ltftB1", 1, true, ::trim),
        0x08 to Def("stftB2", 1, false, ::trim), 0x09 to Def("ltftB2", 1, false, ::trim),
        0x0A to Def("fuelPressKpa", 1) { it[0] * 3.0 },
        0x0B to Def("mapKpa", 1, true) { it[0].toDouble() },
        0x0C to Def("rpm", 2, true) { u16(it) / 4.0 },
        0x0D to Def("speedKmh", 1, true) { it[0].toDouble() },
        0x0E to Def("timingDeg", 1, true) { it[0] / 2.0 - 64 },
        0x0F to Def("iatC", 1) { it[0] - 40.0 },
        0x10 to Def("mafGs", 2, false) { u16(it) / 100.0 },
        0x11 to Def("tpsPct", 1, true, ::pct),
        0x14 to Def("o2B1S1V", 2, true) { it[0] / 200.0 }, 0x15 to Def("o2B1S2V", 2) { it[0] / 200.0 },
        0x18 to Def("o2B2S1V", 2) { it[0] / 200.0 }, 0x19 to Def("o2B2S2V", 2) { it[0] / 200.0 },
        0x1F to Def("runTimeS", 2) { u16(it).toDouble() },
        0x21 to Def("distMilKm", 2) { u16(it).toDouble() },
        0x22 to Def("fuelRailRelKpa", 2) { u16(it) * 0.079 },
        0x23 to Def("fuelRailKpa", 2) { u16(it) * 10.0 },
        0x2C to Def("egrCmdPct", 1, false, ::pct), 0x2D to Def("egrErrPct", 1, false, ::trim),
        0x2E to Def("purgeCmdPct", 1, false, ::pct),
        0x2F to Def("fuelLevelPct", 1, false, ::pct),
        0x30 to Def("warmupsSinceClear", 1) { it[0].toDouble() },
        0x31 to Def("distSinceClearKm", 2) { u16(it).toDouble() },
        0x32 to Def("evapVaporPa", 2) { ((u16(it) shl 16) shr 16) / 4.0 },
        0x33 to Def("baroKpa", 1) { it[0].toDouble() },
        0x34 to Def("lambdaB1S1", 4, false) { u16(it) * 2.0 / 65536 },
        0x35 to Def("lambdaB1S2", 4) { u16(it) * 2.0 / 65536 },
        0x3C to Def("catB1S1C", 2) { u16(it) / 10.0 - 40 }, 0x3D to Def("catB2S1C", 2) { u16(it) / 10.0 - 40 },
        0x3E to Def("catB1S2C", 2) { u16(it) / 10.0 - 40 }, 0x3F to Def("catB2S2C", 2) { u16(it) / 10.0 - 40 },
        0x42 to Def("ecuVolt", 2) { u16(it) / 1000.0 },
        0x43 to Def("absLoadPct", 2, false) { u16(it) * 100.0 / 255 },
        0x44 to Def("cmdLambda", 2, false) { u16(it) * 2.0 / 65536 },
        0x45 to Def("relTpsPct", 1, false, ::pct),
        0x46 to Def("ambientC", 1) { it[0] - 40.0 },
        0x47 to Def("tpsBPct", 1, false, ::pct), 0x49 to Def("pedalDPct", 1, true, ::pct),
        0x4A to Def("pedalEPct", 1, false, ::pct), 0x4C to Def("cmdThrottlePct", 1, false, ::pct),
        0x4D to Def("milMin", 2) { u16(it).toDouble() }, 0x4E to Def("sinceClearMin", 2) { u16(it).toDouble() },
        0x52 to Def("ethanolPct", 1, false, ::pct),
        0x5C to Def("oilC", 1) { it[0] - 40.0 },
        0x5E to Def("fuelRateLph", 2) { u16(it) / 20.0 },
    )

    /** Fila rápida: rpm, MAP, O2 B1S1, borboleta, pedal D/E, velocidade. */
    val FAST_PIDS: List<Int> = listOf(0x0C, 0x0B, 0x14, 0x11, 0x49, 0x4A, 0x0D)

    /** Fila lenta (1 a cada ~8 rápidos): carga, água, trims, avanço, ar, tensão, borboletas, O2 B1S2. */
    val SLOW_PIDS: List<Int> = listOf(0x04, 0x05, 0x06, 0x07, 0x0E, 0x0F, 0x42, 0x45, 0x47, 0x15)

    /** Trim (%) no segundo byte dos PIDs 0x14 e 0x15 (0xFF = não usado pela ECU). */
    fun decodeO2Trim(d: IntArray): Double? {
        if (d.size < 2) return null
        val b = d[1]
        if (b == 0xFF) return null
        return (b - 128) * 100.0 / 128.0
    }

    /** Bytes de dados de PIDs ausentes da tabela (tamanho vem da resposta). */
    fun sizeOf(code: Int): Int? = table[code]?.size
}
