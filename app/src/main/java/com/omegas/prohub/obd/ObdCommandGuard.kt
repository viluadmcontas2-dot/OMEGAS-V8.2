package com.omegas.prohub.obd

/**
 * Trava absoluta de comandos OBD (ELM327) somente-leitura.
 *
 * Permite APENAS:
 * - Comandos AT de inicialização: ATZ, ATE0, ATL0, ATS0, ATH0, ATSP6, ATSP0, ATDPN
 * - Leituras Modo 01 (um PID por pedido): "01XX" (4 caracteres hexadecimais)
 * - Leitura Modo 03 (códigos de falha): "03"
 *
 * Proibido Modo 04 (limpar falhas/reset), Modo 02/05/06/07/08/09/0A/22 e multi-PID.
 */
object ObdCommandGuard {
    val ALLOWED_AT_INIT: List<String> = listOf(
        "ATZ",
        "ATE0",
        "ATL0",
        "ATS0",
        "ATH0",
        "ATSP6",
        "ATSP0",
        "ATDPN",
    )

    private val ALLOWED_AT_SET: Set<String> = ALLOWED_AT_INIT.toSet()
    private val MODE_01_SINGLE_PID = Regex("^01[0-9A-F]{2}$")
    private val HEX_ONLY = Regex("^[0-9A-F]+$")

    fun isAllowed(rawCommand: String): Boolean {
        val cmd = rawCommand.trim().uppercase()
        if (cmd.isEmpty()) return false
        if (cmd in ALLOWED_AT_SET) return true
        if (cmd == "03") return true
        if (MODE_01_SINGLE_PID.matches(cmd)) return true
        return false
    }

    fun requireAllowed(rawCommand: String): String {
        val cmd = rawCommand.trim().uppercase()
        if (!isAllowed(cmd)) {
            throw SecurityException("Comando OBD bloqueado (somente leitura): $rawCommand")
        }
        return cmd
    }

    /** Extrai bitmap 32-bit da resposta de suporte `41 <basePid> AA BB CC DD`. */
    fun parseSupportBitmap(basePid: Int, response: String): Long? {
        val tag = "41" + "%02X".format(basePid)
        var combined = 0L
        var found = false
        for (rawLine in response.substringBefore('>').lineSequence()) {
            val line = rawLine.uppercase().substringAfter("SEARCHING...").replace(" ", "").trim()
            if (line.isEmpty() || !HEX_ONLY.matches(line)) continue
            val idx = line.indexOf(tag)
            if (idx < 0) continue
            val body = line.substring(idx + 4)
            if (body.length < 8) continue
            val bits = body.substring(0, 8).toLongOrNull(16) ?: continue
            combined = combined or bits
            found = true
        }
        return if (found) combined else null
    }

    fun supportsPid(bitmap: Long, offset1To32: Int): Boolean =
        offset1To32 in 1..32 && (bitmap and (1L shl (32 - offset1To32))) != 0L

    /** Decodifica resposta Modo 03 (`43 ...`) em códigos SAE (`P0300`, etc.), ignorando `0000`. */
    fun decodeDtcMode03(response: String): List<String> {
        val out = LinkedHashSet<String>()
        val letters = charArrayOf('P', 'C', 'B', 'U')
        for (rawLine in response.substringBefore('>').lineSequence()) {
            val line = rawLine.uppercase().substringAfter("SEARCHING...").replace(" ", "").trim()
            if (line.isEmpty() || !HEX_ONLY.matches(line)) continue
            val clean = if (line.contains(':')) line.substringAfter(':') else line
            val idx = clean.indexOf("43")
            if (idx < 0) continue
            var pos = idx + 2
            // Em respostas CAN com contagem (ex.: 43 02 01 33 03 00) ou sem contagem (43 01 33 00 00)
            val rest = clean.substring(pos)
            if (rest.length < 4) continue
            val bytes = rest.chunked(2).filter { it.length == 2 }.map { it.toInt(16) }
            val startIdx = if (bytes.size % 2 == 1) 1 else 0
            var i = startIdx
            while (i + 1 < bytes.size) {
                val b1 = bytes[i]
                val b2 = bytes[i + 1]
                i += 2
                if (b1 == 0 && b2 == 0) continue
                val typeChar = letters[(b1 ushr 6) and 0x03]
                val code = "%c%X%X%02X".format(typeChar, (b1 ushr 4) and 0x03, b1 and 0x0F, b2)
                out += code
            }
        }
        return out.toList()
    }
}
