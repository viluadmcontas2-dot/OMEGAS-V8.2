package com.omegas.prohub.session

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.NotDirectoryException
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes

/**
 * Diário de eventos em arquivo (uma linha JSON por evento), sem relógio e sem rede.
 * Escrita atômica (arquivo temporário + troca) e poda nos últimos [MAX_EVENTS] eventos.
 * Leitura fail-closed para I/O/caminho inválido e tolerante linha a linha:
 * só arquivo realmente ausente com ancestrais válidos vira lista vazia; uma linha corrompida
 * é descartada sem perder os demais eventos válidos.
 */
class DiarioStore(
    private val file: File,
) {
    companion object {
        const val MAX_EVENTS = 2000
        const val FORMAT = "omegas-diario-v1"
    }

    /** Eventos válidos, na ordem do arquivo. Só arquivo realmente ausente significa lista vazia. */
    fun load(): List<JSONObject> = loadWith { Files.newInputStream(it) }

    /** Injeção interna do leitor para reproduzir diferenças de NoSuchFileException entre provedores. */
    internal fun loadWith(openInputStream: (java.nio.file.Path) -> java.io.InputStream): List<JSONObject> {
        val path = file.absoluteFile.toPath()
        val text = try {
            openInputStream(path).bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (_: NoSuchFileException) {
            ensureDirectoryAncestors(path)
            return emptyList()
        }
        return text.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { line ->
                try {
                    JSONObject(line).takeIf { it.has("seq") && it.has("leituras") }
                } catch (_: Exception) {
                    null
                }
            }
            .toList()
            .takeLast(MAX_EVENTS)
    }

    private fun ensureDirectoryAncestors(path: java.nio.file.Path) {
        var ancestor = path.parent
        while (ancestor != null) {
            try {
                val attributes = Files.readAttributes(ancestor, BasicFileAttributes::class.java)
                if (!attributes.isDirectory) throw NotDirectoryException(ancestor.toString())
                return
            } catch (_: NoSuchFileException) {
                ancestor = ancestor.parent
            }
        }
    }

    /** Substitui o diário pelos últimos [MAX_EVENTS] eventos. Entradas que não são objetos são ignoradas. */
    fun save(events: List<JSONObject>) {
        val target = file.absoluteFile
        val parent = target.parentFile ?: throw IllegalStateException("Diário sem diretório pai")
        if (!parent.isDirectory && !parent.mkdirs()) {
            throw IllegalStateException("Não foi possível criar o diretório do diário")
        }
        val temporary = File(parent, ".${target.name}.tmp")
        val body = events.takeLast(MAX_EVENTS).joinToString("\n") { it.toString() }
        try {
            temporary.writeText(if (body.isEmpty()) "" else body + "\n", Charsets.UTF_8)
            try {
                Files.move(
                    temporary.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            if (temporary.exists()) temporary.delete()
        }
    }

    /** Formato trocado com a interface: {"format":"omegas-diario-v1","eventos":[...]}. */
    fun loadJson(): String = JSONObject()
        .put("format", FORMAT)
        .put("eventos", JSONArray(load()))
        .toString()

    /** Recebe o mesmo formato. Formato desconhecido ou JSON ruim não apaga o diário existente. */
    fun saveJson(snapshotJson: String): Boolean {
        val root = try {
            JSONObject(snapshotJson)
        } catch (_: Exception) {
            return false
        }
        if (root.optString("format") != FORMAT) return false
        val array = root.optJSONArray("eventos") ?: return false
        val events = (0 until array.length()).mapNotNull { array.optJSONObject(it) }
        return try {
            save(events)
            true
        } catch (_: Exception) {
            false
        }
    }
}
