package com.omegas.prohub.derivados

/**
 * Trava de produção: a central MP48 e a ECU do carro só são lidas.
 * Os montadores de quadro continuam no código para os testes de formato;
 * o cabo (UsbSerialManager) recusa estes opcodes antes de escrever.
 *
 * Bloqueados: SetNumber 0x12–0x15, SetVector 0x31–0x37 e a ação 0x02
 * (reset, automatch e atuação). Mode 22 (UDS) é recusado no OBD.
 */
object EcuSomenteLeitura {
    const val MOTIVO = "somente leitura: escrita na central bloqueada"

    fun bloqueia(quadro: ByteArray): Boolean {
        if (quadro.isEmpty()) return false
        val op = quadro[0].toInt() and 0xFF
        if (op == 0x02) return true
        if (op in 0x12..0x15) return true
        if (op in 0x31..0x37) return true
        return false
    }

    /** Comando OBD vetado: Mode 22 (UDS) e Mode 09 (inclui o VIN). */
    fun comandoObdVetado(comando: String): Boolean {
        val c = comando.trim().uppercase()
        return c.startsWith("22") || c.startsWith("09")
    }
}
