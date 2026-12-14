package com.omegas.prohub.diagnostico

import com.omegas.prohub.obd.ObdCommandGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DiagnosticoObdGuardTest {

    @Test
    fun obdCommandGuardAllowsOnlyInitAtAndMode01SinglePidAndMode03() {
        val allowed = listOf(
            "ATZ", "ATE0", "ATL0", "ATS0", "ATH0", "ATSP6", "ATSP0", "ATDPN",
            "atz", " 0100 ", "010C", "010B", "0114", "0111", "0149", "014A", "010D",
            "0104", "0105", "0106", "0107", "010E", "010F", "0142", "0145", "0147", "0115",
            "03", " 03 ",
        )
        for (cmd in allowed) {
            assertTrue("Deveria permitir '$cmd'", ObdCommandGuard.isAllowed(cmd))
            ObdCommandGuard.requireAllowed(cmd)
        }

        val forbidden = listOf(
            "", "   ",
            "04", "0400", "0401", // proibido modo 04 (apagar DTC)
            "0902", "0900", // proibido modo 09 (VIN)
            "22F190", "221234", // proibido modo 22 (UDS)
            "010C0D", "010C 0D", "010C010B", // proibido multi-PID
            "010", "010CZ",
            "0202", "0501", "0601", "0701", "0800", "0A00",
            "ATPP", "ATBRD", "ATSH7E0", "ATFCSH", "AT@1",
        )
        for (cmd in forbidden) {
            assertFalse("Deveria bloquear '$cmd'", ObdCommandGuard.isAllowed(cmd))
            assertThrows(SecurityException::class.java) {
                ObdCommandGuard.requireAllowed(cmd)
            }
        }
    }

    @Test
    fun staticAuditObdModuleContainsNoUncheckedOrWriteCommands() {
        val obdDir = locateDir("app/src/main/java/com/omegas/prohub/obd")
        val files = obdDir.listFiles { f -> f.isFile && f.name.endsWith(".kt") }.orEmpty().toList()
        assertTrue("Arquivos OBD não encontrados em ${obdDir.absolutePath}", files.isNotEmpty())

        val cmdLikeLiteral = Regex("\"([A-Za-z0-9 ]{2,16})\"")
        val looksLikeObdHexOrAt = Regex("^(AT[A-Z0-9@]{1,8}|0[0-9A-F]{1,7}|2[0-9A-F]{3,7})$")

        for (file in files) {
            val text = file.readText(Charsets.UTF_8)
            // Todo envio no socket Bluetooth deve passar pela trava ObdCommandGuard.requireAllowed
            if (text.contains(".write(")) {
                assertTrue(
                    "${file.name} escreve no stream sem ObdCommandGuard.requireAllowed",
                    text.contains("ObdCommandGuard.requireAllowed("),
                )
            }
            for ((lineNo, rawLine) in text.lines().withIndex()) {
                val codeLine = rawLine.substringBefore("//").trim()
                if (codeLine.isEmpty() || codeLine.startsWith("*")) continue
                for (m in cmdLikeLiteral.findAll(codeLine)) {
                    val lit = m.groupValues[1].trim().uppercase()
                    if (lit == "00001101" || lit == "18DA") continue
                    if (lit == "01" && codeLine.contains("\"01\" +")) continue
                    if (looksLikeObdHexOrAt.matches(lit)) {
                        assertTrue(
                            "Comando OBD proibido em ${file.name}:${lineNo + 1}: \"$lit\"",
                            ObdCommandGuard.isAllowed(lit),
                        )
                    }
                }
            }
        }
    }

    @Test
    fun staticAuditDiagnosticoModuleHasZeroEcuWriters() {
        val diagDir = locateDir("app/src/main/java/com/omegas/prohub/diagnostico")
        val ktFiles = diagDir.listFiles { f -> f.isFile && f.name.endsWith(".kt") }.orEmpty().toList()
        assertTrue("Arquivos diagnostico não encontrados", ktFiles.isNotEmpty())

        val jsFile = File(locateDir("app/src/main/assets/ui/screens"), "diagnostico.js")
        assertTrue("diagnostico.js não encontrado", jsFile.isFile)

        val forbiddenRefs = listOf(
            "writeParameter", "KWriteManager", "KFactorManager",
            "AntiStalloFlagWriter", "AntiStalloParamsWriter", "VoltaGasolinaWriter",
            "KRpmBinsWriter", "AutoCalPreferenceWriter", "startKWrite",
            "startKBatchWrite", "startKFactorWrite", "writeMap(", "writeCurve(",
        )

        for (file in ktFiles + jsFile) {
            val content = file.readText(Charsets.UTF_8)
            for (ref in forbiddenRefs) {
                assertFalse(
                    "Referência proibida a escritor '$ref' encontrada em ${file.name}",
                    content.contains(ref),
                )
            }
        }
    }

    @Test
    fun parsesSupportBitmapAndMode03Dtcs() {
        val bmp = ObdCommandGuard.parseSupportBitmap(0x00, "41 00 BE 1F A8 13\r\n>")!!
        assertTrue(ObdCommandGuard.supportsPid(bmp, 0x01))
        assertTrue(ObdCommandGuard.supportsPid(bmp, 0x0C))
        assertTrue(ObdCommandGuard.supportsPid(bmp, 0x0D))
        assertFalse(ObdCommandGuard.supportsPid(bmp, 0x02))

        val dtcs = ObdCommandGuard.decodeDtcMode03("43 02 01 33 03 00\r\n>")
        assertEquals(listOf("P0133", "P0300"), dtcs)
    }

    private fun locateDir(rel: String): File {
        val candidates = listOf(File(rel), File("..", rel), File("../..", rel))
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Diretório não encontrado: $rel (cwd=${File(".").absolutePath})")
    }
}
