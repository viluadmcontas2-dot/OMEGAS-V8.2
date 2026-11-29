package com.omegas.prohub.obd

internal enum class ObdPid(val code: Int, val field: String, val bytes: Int = 1) {
    RPM(0x0C, "rpm", 2), SPEED(0x0D, "speed"), MAP(0x0B, "mapKpa"),
    FUEL_SYSTEM(0x03, "fuelSystemStatus", 2), TPS(0x11, "tps"), STFT(0x06, "stft"), LTFT(0x07, "ltft"), ECT(0x05, "ect"),
    LOAD(0x04, "loadPct"), MAF(0x10, "mafGps", 2),
    // 015E is ECU-reported liquid-fuel rate, not a measured GNV flow in m3.
    FUEL_RATE(0x5E, "ecuFuelRateLph", 2), ECU_VOLTAGE(0x42, "ecuVoltage", 2),
    FUEL_TYPE(0x51, "fuelTypeCode"), ETHANOL_PERCENT(0x52, "ethanolPercent");

    val command: String get() = "01" + code.toString(16).uppercase().padStart(2, '0')
}

internal object ObdProtocol {
    val adapterSetup = listOf("ATE0", "ATL0", "ATS1", "ATH0", "ATSP0")
    // One 32-PID support page at a time. Never assume later pages are available.
    val discoveryCommands = linkedMapOf(0 to "0100", 0x20 to "0120", 0x40 to "0140")
    private val hex = Regex("[0-9A-F]+")
    private val spaces = Regex("\\s+")

    fun bitmap(base: Int, response: String): Long? {
        require(base in discoveryCommands)
        val replies = responses(base, 4, response)
        return replies.takeIf { it.isNotEmpty() }?.fold(0L) { result, data ->
            result or data.fold(0L) { bits, byte -> (bits shl 8) or byte.toLong() }
        }
    }

    fun supports(bitmap: Long, offset: Int): Boolean =
        offset in 1..32 && bitmap and (1L shl (32 - offset)) != 0L

    /** A subsequent support page is queried only if the *previous* page advertises it. */
    fun canDiscover(base: Int, bitmaps: Map<Int, Long>): Boolean =
        base == 0 || (base in discoveryCommands && supports(bitmaps[base - 0x20] ?: 0L, 32))

    fun decode(pid: ObdPid, response: String): Double? {
        val data = responses(pid.code, pid.bytes, response).distinct().singleOrNull() ?: return null
        val a = data[0]
        return when (pid) {
            ObdPid.RPM -> (a * 256 + data[1]) / 4.0
            ObdPid.TPS -> a * 100.0 / 255
            ObdPid.STFT, ObdPid.LTFT -> (a - 128) * 100.0 / 128
            ObdPid.ECT -> (a - 40).toDouble()
            ObdPid.LOAD -> a * 100.0 / 255.0
            ObdPid.MAF -> (a * 256 + data[1]) / 100.0
            ObdPid.FUEL_RATE -> (a * 256 + data[1]) / 20.0
            ObdPid.ECU_VOLTAGE -> (a * 256 + data[1]) / 1000.0
            ObdPid.ETHANOL_PERCENT -> a * 100.0 / 255
            ObdPid.FUEL_SYSTEM, ObdPid.FUEL_TYPE, ObdPid.SPEED, ObdPid.MAP -> a.toDouble()
        }
    }

    private fun responses(pid: Int, size: Int, response: String): List<List<Int>> =
        response.substringBefore('>').lineSequence().mapNotNull { raw ->
            val line = raw.uppercase().substringAfter("SEARCHING...").trim().replace(spaces, "")
            if (!hex.matches(line)) return@mapNotNull null
            val count = size + 2
            val header = when {
                line.length == count * 2 -> 0
                line.length % 2 == 1 && line.length >= 3 + (count + 1) * 2 -> 3
                line.startsWith("18DA") && line.length >= 8 + (count + 1) * 2 -> 8
                line.length == (count + 4) * 2 -> 6
                else -> return@mapNotNull null
            }
            val bytes = line.drop(header).chunked(2).map { it.toInt(16) }
            val payload = if (header == 3 || header == 8) {
                if (bytes[0] != count) return@mapNotNull null
                bytes.drop(1)
            } else bytes
            if (payload.getOrNull(0) != 0x41 || payload.getOrNull(1) != pid) return@mapNotNull null
            payload.drop(2).take(size).takeIf { it.size == size }
        }.toList()
}

