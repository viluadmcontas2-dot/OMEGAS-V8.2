package com.omegas.prohub.autocal

import com.omegas.prohub.calibration.KMapPhysicalAxes
import com.omegas.prohub.ecu.AutoCalProtocol
import org.json.JSONObject

/**
 * Os 12 bins de RPM (colunas) do mapa K: vetor GIRI_PER_K, SerialCode 61 = 0x003D, 12 x s16 em rpm (2026-12-14, pedido do dono:
 * "os bins de RPM são editáveis na versão original").
 * Evidência: docs/progbase/protocolo/vetores.md (0x003D GIRI_PER_K, 12 elementos, leitura "29 3D 00", ACK no log);
 * docs/progbase/bins/LOG-NOVO-omegasaudit-achados.md (OBS-FIO: o ProgBase original grava um bin por vez com
 * "14 3D 00 <índice> <lo> <hi> <soma>": 850, 1350, 1850, 2500, 3000 vistos no fio); docs/produto/lacunas-por-tela.md
 * ("Modify map refs.", captura 11-50-09: 12 rpm editáveis com OK/Cancelar).
 * Mesmo contrato do AntiStalloParamsCore: ler-modificar-escrever, um quadro por bin alterado, ACK por quadro, sucesso só com
 * leitura de volta igual. Regra extra: o VETOR FINAL tem que ser crescente com folga mínima entre colunas.
 */
internal object KRpmBinsCore {
    const val ADDRESS = 0x003D
    const val COUNT = 12

    /** Faixa permitida de um campo e o valor de fábrica (padrão do vetor no DFM). */
    class Field(val index: Int, val min: Int, val max: Int, val factory: Int)

    const val MIN_FIRST = 500
    const val MAX_FIRST = 2000
    const val MAX_LAST = 8000
    const val MIN_GAP = 100

    val FIELDS: List<Field> = KMapPhysicalAxes.rpmBins().mapIndexed { index, rpm -> Field(index, 300, MAX_LAST, rpm) }
    val FACTORY: IntArray = IntArray(COUNT) { FIELDS[it].factory }

    /** PARTIAL = parte dos quadros teve ACK e um seguinte não: a central ficou no meio do caminho (Desfazer volta o que já foi). */
    enum class Outcome { CONFIRMED, READBACK_DIVERGED, NOT_ACKED, PARTIAL, CHANGED_MEANWHILE, READBACK_FAILED, NOTHING_TO_DO, ERROR }

    /** Um `14 3D 00 <índice> lo hi soma` do original, para UM campo. */
    fun frameFor(index: Int, value: Int): ByteArray = AutoCalProtocol.writeIndexedU16(ADDRESS, index, value)

    class Plan(val before: IntArray, val after: IntArray) {
        val noop: Boolean get() = before.contentEquals(after)
        val changedIndices: List<Int> get() = (0 until COUNT).filter { before[it] != after[it] }
        /**
         * Ordem de envio: primeiro quem SOBE, da última coluna para a primeira; depois quem DESCE, da primeira para a
         * última. Assim, se o cabo soltar entre dois quadros, a central continua em ordem crescente com folga.
         */
        val writeOrder: List<Int> get() = changedIndices.filter { after[it] > before[it] }.sortedDescending() +
            changedIndices.filter { after[it] < before[it] }
        /** Um quadro por campo alterado, na ordem de envio (vazio se noop). */
        val frames: List<ByteArray> get() = writeOrder.map { frameFor(it, after[it]) }
    }

    class WriteReply(val acked: Boolean, val transportFailed: Boolean, val replyHex: String, val detail: String)

    class Io(
        /** Lê GIRI_PER_K ("29 3D 00"): os 12 bins. Lança se a central não respondeu. */
        val read: () -> IntArray,
        val write: (frame: ByteArray) -> WriteReply,
    )

    class Result(
        val outcome: Outcome,
        val message: String,
        val readback: IntArray?,
        val valueChanged: Boolean = false,
        /** Quadros que saíram para a central, em ordem (o último pode não ter tido ACK). */
        val frames: List<ByteArray> = emptyList(),
        val replies: List<WriteReply> = emptyList(),
        /** Índices cujos quadros tiveram ACK. */
        val written: List<Int> = emptyList(),
    )

    private fun valid(values: IntArray) = values.size == COUNT && values.all { it in 0..0xFFFF }

    fun factoryChanges(): Map<Int, Int> = FIELDS.associate { it.index to it.factory }
    fun factoryChangesJson(): String = JSONObject().also { o -> FIELDS.forEach { o.put(it.index.toString(), it.factory) } }.toString()

    /** Texto em linguagem simples, ou null se todos os valores pedidos estão dentro da faixa. */
    fun validate(changes: Map<Int, Int>): String? {
        for ((index, value) in changes) {
            val field = FIELDS.getOrNull(index) ?: return "Esse campo não existe."
            if (value < field.min || value > field.max) return "O valor tem que ficar entre ${field.min} e ${field.max}."
        }
        return null
    }

    /** Regra do vetor inteiro (texto simples ou null se ok). Coluna = índice + 1, como o dono vê na tela. */
    fun validateVector(values: IntArray): String? {
        if (values.size != COUNT) return "São 12 colunas."
        if (values[0] < MIN_FIRST || values[0] > MAX_FIRST) return "A coluna 1 tem que ficar entre $MIN_FIRST e $MAX_FIRST rpm."
        if (values[COUNT - 1] > MAX_LAST) return "A coluna 12 não pode passar de $MAX_LAST rpm."
        for (i in 1 until COUNT) {
            if (values[i] - values[i - 1] < MIN_GAP)
                return "A coluna ${i + 1} precisa ser maior que a coluna $i em pelo menos $MIN_GAP rpm."
        }
        return null
    }

    /** [undoFirst]: coluna 1 que o "Desfazer" devolve. */
    fun plan(current: IntArray, changes: Map<Int, Int>, undoFirst: Int? = null): Plan {
        require(valid(current)) { "Bins atuais inválidos: ${current.toList()}" }
        val problem = validate(changes)
        require(problem == null) { problem ?: "" }
        val after = current.copyOf()
        for ((index, value) in changes) after[index] = value
        val vectorProblem = validateVector(after)
        require(vectorProblem == null) { vectorProblem ?: "" }
        // Regra do dono: a primeira faixa é 500. Aceita também manter o que a central já tem e voltar (fábrica/Desfazer).
        require(after[0] == current[0] || after[0] == MIN_FIRST || after[0] == FACTORY[0] || after[0] == undoFirst) {
            "A coluna 1 só pode ficar como está, em $MIN_FIRST rpm ou voltar ao padrão (${FACTORY[0]})."
        }
        return Plan(current.copyOf(), after)
    }

    /** Dados da resposta `29 3D 00` (24 bytes, little-endian por posição); tamanho diferente = desconhecido (null). */
    fun valuesFromPayload(payload: IntArray): IntArray? {
        if (payload.size != COUNT * 2) return null
        return IntArray(COUNT) { (payload[it * 2] and 0xFF) or ((payload[it * 2 + 1] and 0xFF) shl 8) }
    }

    fun readbackMatches(plan: Plan, readback: IntArray): Boolean = valid(readback) && readback.contentEquals(plan.after)

    private const val UNCERTAIN = "Não sei como ficou na central."

    fun execute(io: Io, plan: Plan): Result {
        if (plan.noop) return Result(Outcome.NOTHING_TO_DO, "Esses números já estão assim na central. Nada foi enviado.", plan.before)
        val current = try { io.read() } catch (error: Exception) {
            return Result(Outcome.ERROR, "Não consegui ler a central antes de gravar. Nada foi enviado. Confira o cabo e tente de novo.", null)
        }
        if (!valid(current) || !current.contentEquals(plan.before)) {
            return Result(Outcome.CHANGED_MEANWHILE, "Os números da central mudaram desde a conferência. Nada foi gravado. Refaça a conferência.", if (valid(current)) current else null)
        }
        val sent = ArrayList<ByteArray>()
        val replies = ArrayList<WriteReply>()
        val written = ArrayList<Int>()
        for (index in plan.writeOrder) {
            val frame = frameFor(index, plan.after[index])
            sent += frame
            val reply = try { io.write(frame) } catch (error: Exception) {
                WriteReply(false, true, "", error.message ?: error.javaClass.simpleName)
            }
            replies += reply
            if (!reply.acked) break // o original grava um por vez; sem ACK, os seguintes não saem
            written += index
        }
        val back = try { io.read() } catch (error: Exception) { null }
        if (back == null || !valid(back)) {
            return Result(
                Outcome.READBACK_FAILED,
                "$UNCERTAIN A leitura depois de gravar falhou. Confira o cabo, espere a leitura voltar e olhe os números antes de tentar de novo.",
                null, frames = sent, replies = replies, written = written,
            )
        }
        val changed = !back.contentEquals(plan.before)
        if (written.size < plan.changedIndices.size) {
            if (written.isEmpty()) {
                return Result(
                    Outcome.NOT_ACKED,
                    (if (changed) "$UNCERTAIN " else "") + "A central não confirmou a gravação. " + (if (changed) "Os números mudaram mesmo assim; confira a tela." else "Os números continuam como estavam. Tente de novo."),
                    back, valueChanged = changed, frames = sent, replies = replies, written = written,
                )
            }
            return Result(
                Outcome.PARTIAL,
                "Só parte foi gravada: a central confirmou ${written.size} de ${plan.changedIndices.size} números e parou. " +
                    "Os números lidos agora estão na tela. Toque em Desfazer para voltar ao que era, ou tente de novo.",
                back, valueChanged = changed, frames = sent, replies = replies, written = written,
            )
        }
        return if (readbackMatches(plan, back)) {
            Result(Outcome.CONFIRMED, "Gravado e conferido na central.", back, true, sent, replies, written)
        } else {
            Result(
                Outcome.READBACK_DIVERGED,
                "$UNCERTAIN A central aceitou, mas os números lidos depois são outros. Confira a tela antes de tentar de novo.",
                back, changed, sent, replies, written,
            )
        }
    }
}
