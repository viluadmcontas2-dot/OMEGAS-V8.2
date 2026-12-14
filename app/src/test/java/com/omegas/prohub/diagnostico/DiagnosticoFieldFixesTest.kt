package com.omegas.prohub.diagnostico

import com.omegas.prohub.ecu.Mp48Protocol
import com.omegas.prohub.obd.ObdLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticoFieldFixesTest {

    @Test
    fun mp48VoltageReturnsRealVoltageInGnvAndNullWhenZero() {
        val payload = ByteArray(Mp48Protocol.TELEMETRY_PAYLOAD_SIZE)
        // RPM = 2000 (little-endian: 0xD0, 0x07)
        payload[0] = 0xD0.toByte()
        payload[1] = 0x07.toByte()
        // fuelByte = 0x90 (GNV), byte 19 = 220 (220 / 16 = 13.75 V)
        payload[11] = 0x90.toByte()
        payload[19] = 220.toByte()
        val gnvTel = Mp48Protocol.decodeTelemetry(payload, 1_000L)
        val gnvJson = gnvTel.toJson()
        assertEquals(13.75, gnvJson.getDouble("ecu_voltage_v"), 1e-6)

        // Quando byte 19 = 0 (gasolina/desligado): ecu_voltage_v é NULL, nunca 0.00
        payload[11] = 0x80.toByte()
        payload[19] = 0
        val gasTel = Mp48Protocol.decodeTelemetry(payload, 2_000L)
        val gasJson = gasTel.toJson()
        assertTrue(gasJson.isNull("ecu_voltage_v"))
    }

    @Test
    fun mediaStoreUsesOctetStreamAndAppendModeWaWithoutDuplicates() {
        val (mimeEvents, modeEventsAppend) = ExternalSessionStorage.mediaStoreSpec("events.jsonl", append = true)
        assertEquals("application/octet-stream", mimeEvents)
        assertEquals("wa", modeEventsAppend)

        val (mimeCsv, modeCsvAppend) = ExternalSessionStorage.mediaStoreSpec("telemetria.csv", append = true)
        assertEquals("text/csv", mimeCsv)
        assertEquals("wa", modeCsvAppend)

        val (mimeSummary, modeSummary) = ExternalSessionStorage.mediaStoreSpec("session_summary.json", append = false)
        assertEquals("application/octet-stream", mimeSummary)
        assertEquals("wt", modeSummary)
    }

    @Test
    fun obdBusyClassifierDetectsExternalTermuxLockForSilentBackoff() {
        assertTrue(ObdLink.isBusyOrExternalLockError("read failed, socket might closed or timeout"))
        assertTrue(ObdLink.isBusyOrExternalLockError("Device or resource busy"))
        assertTrue(ObdLink.isBusyOrExternalLockError("Connection refused"))
        assertFalse(ObdLink.isBusyOrExternalLockError("Adaptador OBD pareado não encontrado"))
        assertFalse(ObdLink.isBusyOrExternalLockError(null))
    }
}
