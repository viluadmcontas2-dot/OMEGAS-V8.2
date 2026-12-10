package com.omegas.prohub.util

import com.omegas.prohub.session.DiarioStore
import com.omegas.prohub.storage.CorruptWriteJournalException
import com.omegas.prohub.storage.FileJournalStore
import com.omegas.prohub.storage.JournalStore
import com.omegas.prohub.storage.WriteJournal
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.NotDirectoryException

class AtomicJsonFileTest {
    private fun json(v: Int) = JSONObject().put("format", "teste").put("v", v).toString()

    @Test
    fun `grava sem criar reserva quando desativada`() {
        val dir = Files.createTempDirectory("atomic-json").toFile()
        try {
            val target = File(dir, "estado.json")
            AtomicJsonFile.write(target, json(1), keepBackup = false)
            AtomicJsonFile.write(target, json(2), keepBackup = false)
            assertEquals(json(2), target.readText())
            assertEquals(listOf(target), dir.listFiles()!!.toList())

            val backup = AtomicJsonFile.backupOf(target)
            backup.writeText(json(1))
            AtomicJsonFile.write(target, json(3), keepBackup = false)
            assertEquals(json(3), target.readText())
            assertEquals(json(1), backup.readText())
            assertEquals(setOf(target, backup), dir.listFiles()!!.toSet())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `arquivo corrompido ou vazio cai na reserva bak e nada e apagado`() {
        val dir = Files.createTempDirectory("atomic-json").toFile()
        val target = File(dir, "estado.json")
        val backup = AtomicJsonFile.backupOf(target)
        AtomicJsonFile.write(target, json(1))
        assertEquals(1, AtomicJsonFile.readJson(target)!!.getInt("v"))
        assertFalse("sem arquivo anterior não há reserva", backup.exists())
        AtomicJsonFile.write(target, json(2))
        assertEquals(2, AtomicJsonFile.readJson(target)!!.getInt("v"))
        assertEquals(json(1), AtomicJsonFile.read(backup))
        // A ignição cortou no meio: arquivo principal truncado ou vazio → vale a reserva.
        target.writeText("{\"format\":\"teste\",\"v\":")
        assertEquals(1, AtomicJsonFile.readJson(target)!!.getInt("v"))
        target.writeText("")
        assertEquals(1, AtomicJsonFile.readJson(target)!!.getInt("v"))
        // Lixo no principal nunca toma o lugar da reserva boa na gravação seguinte: vai para .corrupt.
        target.writeText("lixo")
        AtomicJsonFile.write(target, json(3))
        assertEquals(3, AtomicJsonFile.readJson(target)!!.getInt("v"))
        assertEquals("reserva boa preservada", 1, JSONObject(backup.readText()).getInt("v"))
        assertEquals("lixo", File(dir, "estado.json.corrupt").readText())
        assertFalse(File(dir, "estado.json.tmp").exists())
        // Nem o arquivo nem a reserva servem → null; quem chama registra o motivo, nada é apagado.
        target.writeText("x")
        backup.writeText("")
        assertNull(AtomicJsonFile.readJson(target))
        assertNull(AtomicJsonFile.read(target))
        assertTrue(target.exists() && backup.exists())
        dir.deleteRecursively()
    }

    @Test
    fun `gravar sem reserva substitui o arquivo e preserva a reserva existente`() {
        val dir = Files.createTempDirectory("atomic-json").toFile()
        try {
            val target = File(dir, "historico.json")
            val backup = AtomicJsonFile.backupOf(target)
            AtomicJsonFile.write(target, "[1]", keepBackup = false)
            AtomicJsonFile.write(target, "[2]", keepBackup = false)
            assertEquals("[2]", target.readText())
            assertFalse(backup.exists())

            backup.writeText(json(1))
            AtomicJsonFile.write(target, "[3]", keepBackup = false)
            assertEquals("[3]", target.readText())
            assertEquals(json(1), backup.readText())
            assertEquals(setOf(target, backup), dir.listFiles()!!.toSet())
        } finally {
            dir.deleteRecursively()
        }
    }
}

class WriteJournalHardeningTest {
    private class Mem(var text: String? = null) : JournalStore {
        override fun read() = text
        override fun write(text: String) { this.text = text }
    }

    private class Unreadable : JournalStore {
        var writes = 0
        override fun read(): String? = throw IOException("journal indisponível")
        override fun write(text: String) { writes += 1 }
    }

    @Test fun `abrir, marcar e fechar`() {
        val store = Mem(); val j = WriteJournal(store)
        j.open("g1", listOf("MAPA_K", "CURVA_K"), "plano 1")
        assertEquals(listOf("MAPA_K", "CURVA_K"), j.pending()!!.missing)
        assertTrue(j.mark("g1", "MAPA_K", readbackOk = true))
        assertEquals(listOf("CURVA_K"), j.pending()!!.missing)
        assertTrue(j.mark("g1", "CURVA_K", readbackOk = true))
        assertNull(j.pending())
        j.close("g1"); assertNull(WriteJournal(store).pending())
    }

    @Test fun `sem leitura de volta igual nao marca`() {
        val j = WriteJournal(Mem()); j.open("g1", listOf("A", "B"), "")
        assertFalse(j.mark("g1", "A", readbackOk = false))
        assertEquals(listOf("A", "B"), j.pending()!!.missing)
    }

    @Test fun `queda entre etapa 1 e 2 deixa a etapa 2 com o plano ao reabrir`() {
        val store = Mem(); val j = WriteJournal(store)
        j.open("g1", listOf("MAPA_K", "CURVA_K"), "nós|com,separadores")
        j.mark("g1", "MAPA_K", true)
        val depois = WriteJournal(store).pending()!!
        assertEquals(listOf("CURVA_K"), depois.missing)
        assertEquals("nós|com,separadores", depois.plan)
    }

    @Test fun `diario vazio significa nenhuma pendencia`() {
        assertNull(WriteJournal(Mem("")).pending())
        assertNull(WriteJournal(Mem(null)).pending())
    }

    @Test fun `nova abertura nao sobrescreve gravacao interrompida`() {
        val store = Mem()
        val journal = WriteJournal(store)
        journal.open("g1", listOf("MAPA_K", "CURVA_K"), "plano original")
        assertTrue(journal.mark("g1", "MAPA_K", readbackOk = true))
        val saved = store.text

        try {
            journal.open("g2", listOf("OUTRA_ETAPA"), "novo plano")
            fail("uma nova abertura nao pode substituir a gravacao interrompida")
        } catch (_: IllegalStateException) {
            // Falha fechada: a entrada original precisa continuar intacta.
        }

        assertEquals(saved, store.text)
        assertEquals("g1", journal.pending()!!.id)
        assertEquals(listOf("CURVA_K"), journal.pending()!!.missing)
    }

    @Test fun `fechar nao descarta etapas ainda nao conferidas`() {
        val store = Mem()
        val journal = WriteJournal(store)
        journal.open("g1", listOf("MAPA_K", "CURVA_K"), "plano original")
        assertTrue(journal.mark("g1", "MAPA_K", readbackOk = true))

        try {
            journal.close("g1")
            fail("uma gravacao incompleta nao pode ser fechada")
        } catch (_: IllegalStateException) {
            // A etapa ainda nao conferida deve permanecer recuperavel.
        }

        assertEquals("g1", journal.pending()!!.id)
        assertEquals(listOf("CURVA_K"), journal.pending()!!.missing)
    }

    @Test fun `falha de leitura nao vira ausencia de pendencia`() {
        val store = Unreadable()
        try {
            WriteJournal(store).pending()
            fail("falha de I/O nao pode ser interpretada como diario vazio")
        } catch (_: IOException) {
            // Fail-closed: o estado desconhecido nao pode liberar nova gravacao.
        }
    }

    @Test fun `falha de leitura impede abrir e nao sobrescreve armazenamento`() {
        val store = Unreadable()
        try {
            WriteJournal(store).open("g2", listOf("MAPA_K"), "novo plano")
            fail("nao pode abrir quando nao consegue ler a intencao anterior")
        } catch (_: IOException) {
            // A intencao anterior pode existir; nao sobrescrever.
        }
        assertEquals(0, store.writes)
    }

    @Test fun `diario nao vazio corrompido nao vira ausencia de pendencia`() {
        for (corrupt in listOf("lixo", "J1|g1|A", "J1|g1|A|||x", "J1|%ZZ|A|||END")) {
            val error = runCatching { WriteJournal(Mem(corrupt)).pending() }.exceptionOrNull()
            assertTrue("conteudo corrompido nao pode liberar nova gravacao: $corrupt", error is CorruptWriteJournalException)
        }
    }

    @Test fun `diario corrompido impede nova abertura sem alterar conteudo`() {
        val store = Mem("J1|incompleto")
        val error = runCatching {
            WriteJournal(store).open("g2", listOf("RESET"), "plano novo")
        }.exceptionOrNull()
        assertTrue("diario corrompido foi sobrescrito", error is CorruptWriteJournalException)
        assertEquals("J1|incompleto", store.text)
    }

    @Test fun `arquivo que nao pode ser lido nao e tratado como ausente`() {
        val root = Files.createTempDirectory("omegas-journal-read").toFile()
        try {
            val directoryAtJournalPath = File(root, "journal")
            assertTrue(directoryAtJournalPath.mkdir())
            try {
                FileJournalStore(directoryAtJournalPath).read()
                fail("um caminho existente que nao pode ser lido nao e um diario ausente")
            } catch (_: IOException) {
                // Erro de I/O deve chegar ao chamador.
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun `NoSuchFileException com pai ou ancestral arquivo nao vira diario ausente`() {
        val root = Files.createTempDirectory("omegas-journal-parent").toFile()
        try {
            val parent = File(root, "not-a-directory")
            parent.writeText("sou um arquivo")
            val directStore = FileJournalStore(File(parent, "journal"), openInputStream = { path ->
                throw NoSuchFileException(path.toString())
            })
            assertTrue(runCatching { directStore.read() }.exceptionOrNull() is NotDirectoryException)

            val nestedStore = FileJournalStore(File(File(parent, "nested"), "journal"), openInputStream = { path ->
                throw NoSuchFileException(path.toString())
            })
            val nestedError = runCatching { nestedStore.read() }.exceptionOrNull()
            assertTrue(
                "NoSuchFileException com ancestral arquivo foi confundida com ausência",
                nestedError is IOException && nestedError !is NoSuchFileException,
            )
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun `arquivo realmente ausente com pai valido continua sem pendencia`() {
        val root = Files.createTempDirectory("omegas-journal-missing").toFile()
        try {
            assertNull(FileJournalStore(File(root, "missing-journal")).read())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun `falha no rename atomico preserva diario anterior`() {
        val root = Files.createTempDirectory("omegas-journal-move").toFile()
        try {
            val journalFile = File(root, "journal")
            journalFile.writeText("diario anterior")
            var temporary: java.nio.file.Path? = null
            val store = FileJournalStore(journalFile, atomicMove = { source, target ->
                temporary = source
                assertTrue(Files.exists(source))
                assertEquals(journalFile.toPath().toAbsolutePath(), target)
                throw IOException("falha simulada no rename atomico")
            })

            try {
                store.write("diario novo")
                fail("a falha injetada no rename atomico precisa ser propagada")
            } catch (error: IOException) {
                assertEquals("falha simulada no rename atomico", error.message)
            }

            assertEquals("diario anterior", journalFile.readText())
            assertNotNull(temporary)
            assertFalse(Files.exists(temporary!!))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun `nova abertura apos todas as etapas conferidas nao fica bloqueada por diario concluido`() {
        val store = Mem()
        val first = WriteJournal(store)
        first.open("g1", listOf("MAPA_K", "CURVA_K"), "plano anterior")
        assertTrue(first.mark("g1", "MAPA_K", readbackOk = true))
        assertTrue(first.mark("g1", "CURVA_K", readbackOk = true))

        // Simula reinício depois do último readback e antes de close().
        val restarted = WriteJournal(store)
        assertNull(restarted.pending())
        restarted.open("g2", listOf("OUTRA_ETAPA"), "novo plano")

        assertEquals("g2", restarted.pending()!!.id)
        assertEquals(listOf("OUTRA_ETAPA"), restarted.pending()!!.missing)
    }
}

class DiarioStoreSafetyTest {
    @Test
    fun missing_file_is_an_empty_diary() {
        val directory = Files.createTempDirectory("omegas-diario-missing").toFile()
        try {
            assertTrue(DiarioStore(File(directory, "diario.jsonl")).load().isEmpty())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun inaccessible_parent_is_not_reported_as_an_empty_diary() {
        val directory = Files.createTempDirectory("omegas-diario-parent").toFile()
        try {
            val parentFile = File(directory, "not-a-directory")
            parentFile.writeText("sou um arquivo")
            val error = runCatching {
                DiarioStore(File(parentFile, "diario.jsonl")).load()
            }.exceptionOrNull()

            assertTrue(
                "Caminho inacessível foi confundido com diário ausente",
                error is IOException && error !is NoSuchFileException,
            )
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun one_corrupt_line_does_not_discard_other_valid_events() {
        val directory = Files.createTempDirectory("omegas-diario-lines").toFile()
        try {
            val file = File(directory, "diario.jsonl")
            file.writeText(
                "{\"seq\":1,\"leituras\":1}\n" +
                    "{linha corrompida}\n" +
                    "{\"seq\":2,\"leituras\":2}\n",
            )

            val events = DiarioStore(file).load()

            assertEquals(listOf(1, 2), events.map { it.getInt("seq") })
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun save_replaces_an_existing_file_with_the_complete_new_diary() {
        val directory = Files.createTempDirectory("omegas-diario-replace").toFile()
        try {
            val file = File(directory, "diario.jsonl")
            file.writeText("conteudo anterior\n")

            DiarioStore(file).save(listOf(JSONObject().put("seq", 7).put("leituras", 7)))

            val saved = JSONObject(file.readText().trim())
            assertEquals(7, saved.getInt("seq"))
            assertEquals(7, saved.getInt("leituras"))
            assertTrue(file.readText().endsWith("\n"))
            assertFalse(File(directory, ".diario.jsonl.tmp").exists())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun failed_replacement_keeps_existing_directory_contents() {
        val directory = Files.createTempDirectory("omegas-diario-preserve").toFile()
        try {
            val targetDirectory = File(directory, "diario.jsonl")
            assertTrue(targetDirectory.mkdir())
            val sentinel = File(targetDirectory, "preservar")
            sentinel.writeText("conteudo intacto")

            val error = runCatching {
                DiarioStore(targetDirectory).save(listOf(JSONObject().put("seq", 8).put("leituras", 8)))
            }.exceptionOrNull()

            assertNotNull("Falha de substituição foi ocultada", error)
            assertEquals("conteudo intacto", sentinel.readText())
            assertFalse(File(directory, ".diario.jsonl.tmp").exists())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun nested_ancestor_that_is_a_file_is_not_reported_as_an_empty_diary() {
        val directory = Files.createTempDirectory("omegas-diario-ancestor").toFile()
        try {
            val ancestor = File(directory, "not-a-directory")
            ancestor.writeText("sou um arquivo")
            val file = File(File(ancestor, "nested"), "diario.jsonl")
            val error = runCatching {
                DiarioStore(file).loadWith { path ->
                    throw NoSuchFileException(path.toString())
                }
            }.exceptionOrNull()

            assertTrue(
                "NoSuchFileException com ancestral arquivo foi confundida com diário vazio",
                error is IOException && error !is NoSuchFileException,
            )
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun saveJson_rejects_unknown_format_and_preserves_existing_diary() {
        val directory = Files.createTempDirectory("omegas-diario-json").toFile()
        try {
            val file = File(directory, "diario.jsonl")
            val store = DiarioStore(file)
            assertTrue(
                store.saveJson(
                    JSONObject()
                        .put("format", DiarioStore.FORMAT)
                        .put("eventos", org.json.JSONArray().put(JSONObject().put("seq", 3).put("leituras", 9)))
                        .toString(),
                ),
            )
            assertFalse(store.saveJson("{\"format\":\"desconhecido\",\"eventos\":[]}"))
            assertFalse(store.saveJson("{invalido"))

            val loaded = JSONObject(store.loadJson())
            assertEquals(DiarioStore.FORMAT, loaded.getString("format"))
            assertEquals(1, loaded.getJSONArray("eventos").length())
            assertEquals(3, loaded.getJSONArray("eventos").getJSONObject(0).getInt("seq"))
        } finally {
            directory.deleteRecursively()
        }
    }
}
