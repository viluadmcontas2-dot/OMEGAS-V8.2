package com.omegas.prohub.diagnostics

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/**
 * Arquivo das sessões e cópias da Curva K no armazenamento PRIVADO do app (outros apps não leem).
 * JVM puro (testável sem Android). Quem quer o arquivo fora do app usa "Exportar" (um toque, o dono
 * escolhe o destino). Toda escrita é atômica (temporário oculto + renomear) e nenhum caminho sai da raiz.
 */
class PrivateSessionArchive(root: File) {
    companion object {
        fun safeName(raw: String): String =
            raw.trim().replace(Regex("[^A-Za-z0-9._-]+"), "_").take(96).ifBlank { "session" }

        /** Arquivos da sessão (sem marcadores ocultos), em ordem estável. */
        fun sessionFiles(sessionDir: File): List<File> = sessionDir.walkTopDown()
            .filter { it.isFile && !it.name.startsWith(".") }
            .sortedBy { it.relativeTo(sessionDir).path }
            .toList()

        private val PASTA_SESSAO = Regex("session_\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2}_[A-Za-z0-9._-]{1,8}")
        private val CURVA_MANUAL = Regex("MANUAL-\\d+(-[0-9a-f]{8})?\\.json")
        private val EVENTOS = Regex("events_\\d{4}\\.jsonl( \\(\\d+\\))?(\\.json)?")

        /**
         * Única decisão do que sai de `Download/Omegas`: SÓ nomes que o app antigo criava ali. O resto é da pessoa
         * e fica intocado (com "todos os arquivos" autorizado, o app enxerga a pasta inteira).
         * Origem dos nomes: MANUAL-…json (0b463991); arquivos da pasta da sessão copiados um a um (9175bb75);
         * `<sessão>.zip` e `_parte_NNNN.zip` (2c456bca, f2c71b6c); sufixos " (N)"/".json" postos pelo Android.
         */
        fun podeMover(relativo: String): Boolean {
            val partes = relativo.split('/')
            if (partes.size == 1) return CURVA_MANUAL.matches(relativo)
            if (partes.size != 2) return false
            val (pasta, nome) = partes
            if (Regex(Regex.escape(pasta) + "_parte_\\d{4}\\.zip").matches(nome)) return true
            return PASTA_SESSAO.matches(pasta) &&
                (nome == "$pasta.zip" || nome == "manifest.json" || nome == "README_PARA_IA.txt" || EVENTOS.matches(nome))
        }
    }

    data class MigrationReport(val moved: Int, val failed: Int, val lastError: String)

    private val root: File = root.canonicalFile

    /** Caminho relativo → arquivo dentro da raiz, ou null se for vazio, absoluto ou tentar sair dela. */
    fun resolveInside(relativePath: String): File? {
        val clean = relativePath.trim()
        if (clean.isEmpty() || clean.startsWith("/") || clean.startsWith("\\")) return null
        if (clean.split('/', '\\').any { it == ".." }) return null
        val target = File(root, clean).canonicalFile
        return if (target.path.startsWith(root.path + File.separator)) target else null
    }

    /** Grava uma parte inteira (ex.: ZIP da sessão). Mesmo nome = mesmo arquivo; falha no meio mantém a versão anterior. */
    fun writePart(safeSession: String, name: String, write: (OutputStream) -> Int): Int {
        val target = requireNotNull(resolveInside("$safeSession/$name")) { "Nome de arquivo inválido" }
        return atomicWrite(target) { write(it) }
    }

    /** Copia um arquivo solto para a raiz. `events_*.jsonl` só cresce: acrescenta o que falta; o resto é regravado. */
    fun copyRootFile(source: File) {
        require(source.isFile) { "Arquivo local não encontrado" }
        val target = requireNotNull(resolveInside(source.name)) { "Nome de arquivo inválido" }
        require(target.parentFile == root) { "Nome de arquivo inválido" }
        if (isAppendable(source) && target.isFile && target.length() <= source.length()) {
            val offset = target.length()
            if (offset == source.length()) return
            FileInputStream(source).use { input ->
                skipFully(input, offset)
                FileOutputStream(target, true).use { output -> input.copyTo(output, 64 * 1024) }
            }
            return
        }
        atomicWrite(target) { out -> source.inputStream().use { it.copyTo(out, 64 * 1024) }.toInt() }
    }

    /**
     * Traz uma cópia antiga (pasta pública) para dentro. Só devolve true (= a origem pode ser apagada) se o
     * arquivo de dentro tiver o MESMO CONTEÚDO da origem. Destino que já existe nunca é sobrescrito.
     */
    fun importVerified(relativePath: String, expectedSize: Long, open: () -> InputStream?): Boolean {
        val target = resolveInside(relativePath) ?: return false
        fun origem() = open() ?: error("Origem indisponível")
        return try {
            if (!target.isFile) {
                atomicWrite(target, verify = { tmp -> expectedSize < 0 || tmp.length() == expectedSize }) { out ->
                    origem().use { it.copyTo(out, 64 * 1024) }.toInt()
                }
            }
            sha256(target.inputStream()).contentEquals(sha256(origem()))
        } catch (_: Exception) {
            false // origem ilegível ou truncada: a antiga fica onde está e tenta de novo na próxima abertura
        }
    }

    private fun sha256(input: InputStream): ByteArray = input.use {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = it.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
        }
        digest.digest()
    }

    /** Move a pasta antiga (Android ≤ 9: Download/Omegas) para dentro: copia, confere e só então apaga a origem. */
    fun migrateDirectory(legacyRoot: File): MigrationReport {
        if (!legacyRoot.isDirectory) return MigrationReport(0, 0, "")
        var moved = 0
        var failed = 0
        var lastError = ""
        val esvaziadas = linkedSetOf<File>()
        legacyRoot.walkTopDown()
            .filter { it.isFile && podeMover(it.relativeTo(legacyRoot).invariantSeparatorsPath) }
            .sortedBy { it.path }
            .forEach { file ->
                val relative = file.relativeTo(legacyRoot).invariantSeparatorsPath
                val ok = importVerified(relative, file.length()) { FileInputStream(file) }
                if (ok && file.delete()) {
                    moved += 1
                    file.parentFile?.let { if (it != legacyRoot) esvaziadas += it }
                } else { failed += 1; lastError = "Não consegui mover $relative" }
            }
        // Só sai a pasta que NÓS esvaziamos.
        esvaziadas.forEach { dir -> if (dir.list()?.isEmpty() == true) dir.delete() }
        return MigrationReport(moved, failed, lastError)
    }

    private fun atomicWrite(
        target: File,
        verify: (File) -> Boolean = { true },
        write: (OutputStream) -> Int,
    ): Int {
        val parent = requireNotNull(target.parentFile)
        if (!parent.isDirectory && !parent.mkdirs()) error("Não consegui criar a pasta do arquivo")
        val tmp = File(parent, ".${target.name}.tmp")
        try {
            val count = FileOutputStream(tmp).use { out ->
                val n = write(out)
                out.fd.sync()
                n
            }
            check(verify(tmp)) { "Cópia incompleta" }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            return count
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    private fun isAppendable(file: File): Boolean =
        file.name.startsWith("events_") && file.name.endsWith(".jsonl")

    private fun skipFully(input: FileInputStream, bytes: Long) {
        var remaining = bytes
        while (remaining > 0L) {
            val skipped = input.skip(remaining)
            if (skipped > 0L) remaining -= skipped
            else if (input.read() >= 0) remaining -= 1L
            else break
        }
    }
}
