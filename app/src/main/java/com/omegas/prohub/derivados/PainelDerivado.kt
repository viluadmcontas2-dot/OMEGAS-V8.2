package com.omegas.prohub.derivados

import com.omegas.prohub.calc.CarScannerCalcs
import com.omegas.prohub.ecu.Mp48Fuel
import com.omegas.prohub.ecu.Mp48Telemetry
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.abs

/**
 * Contas da viagem. Nada daqui é gravado na central.
 * Desconhecido sai como null (a tela mostra —), nunca como 0.
 */
object LeituraFisica {
    data class NivelGnv(
        val minM3: Double?,
        val maxM3: Double?,
        val reserva: Boolean,
        val status: String,
    )

    fun nivel(byte13: Int): NivelGnv {
        val (porUnMin, porUnMax) = ConstantesOmegas.gnvM3PorUnidade
        val (resMin, resMax) = ConstantesOmegas.gnvReservaM3
        if (byte13 >= 252) {
            return NivelGnv(resMin, resMax, reserva = true, status = "INDICIO")
        }
        val unidades = (252 - byte13).coerceAtLeast(0)
        return NivelGnv(unidades * porUnMin, unidades * porUnMax, reserva = false, status = "INDICIO")
    }

    /** 0 = normal; 8 = marcha lenta/queda; 16 = injetor no limite. Número cru não é exibido. */
    fun estadoInjecao(byte10: Int): Pair<String, String> {
        val partes = ArrayList<String>()
        if (byte10 == 0) return "normal" to "INDICIO"
        if (byte10 and 0x08 != 0) partes += "marcha lenta ou queda de rotação"
        if (byte10 and 0x10 != 0) partes += "injetor de gás no limite"
        val resto = byte10 and 0x08.inv() and 0x10.inv()
        if (resto != 0) partes += "outro"
        if (partes.isEmpty()) return "—" to "ABERTO"
        return partes.joinToString(", ") to "INDICIO"
    }

    /** Bit 0x01 do byte 11. O nome exato segue ABERTO; o estado é indício. */
    fun faseCorteBaixa(byte11: Int): Pair<String?, String> =
        if (byte11 and 0x01 != 0) "fase de corte em rotação baixa" to "INDICIO" else null to "ABERTO"

    fun gasMs(pedidoMs: Double?): Double? {
        if (pedidoMs == null || !pedidoMs.isFinite() || pedidoMs <= 0.0) return null
        return ConstantesOmegas.gasA + ConstantesOmegas.gasB * pedidoMs
    }

    /**
     * m³/s de GNV pela velocidade-densidade das constantes.
     * VE entra como fração (0,75–0,95). Sem temperatura ou MAP, devolve null.
     */
    fun gnvM3PorSegundo(mapPa: Double, ve: Double, kelvin: Double, rpm: Double): Double? {
        if (!mapPa.isFinite() || !ve.isFinite() || !kelvin.isFinite() || !rpm.isFinite()) return null
        if (kelvin <= 0.0 || rpm <= 0.0 || ve <= 0.0 || mapPa <= 0.0) return null
        val ar = mapPa * 0.001 * ve / (287.0 * kelvin) * rpm / 120.0
        return ar / 17.2 / 0.74
    }
}

/** Célula MAP 40 mbar × rpm 150. n < 5 não é usada. */
object TabelaVirtual {
    data class Celula(val mapDe: Int, val rpmDe: Int, val medianaMs: Double, val n: Int)

    val gas: List<Celula> by lazy { ler("tabela_virtual_gas_ms.csv") }
    val pedido: List<Celula> by lazy { ler("tabela_virtual_ped_ms.csv") }

    private fun ler(nome: String): List<Celula> {
        val linhas = ConstantesOmegas.recurso(nome).lineSequence().drop(1)
        return linhas.mapNotNull { linha ->
            if (linha.isBlank()) return@mapNotNull null
            val p = linha.split(',')
            if (p.size < 4) return@mapNotNull null
            val n = p[3].toInt()
            if (n < 5) return@mapNotNull null
            Celula(p[0].toInt(), p[1].toInt(), p[2].toDouble(), n)
        }.toList()
    }

    fun consultar(celulas: List<Celula>, mapMbar: Double, rpm: Double): Double? {
        if (!mapMbar.isFinite() || !rpm.isFinite()) return null
        val mapa = mapMbar.toInt()
        val giro = rpm.toInt()
        val achou = celulas.firstOrNull { mapa >= it.mapDe && mapa < it.mapDe + 40 && giro >= it.rpmDe && giro < it.rpmDe + 150 }
        return achou?.medianaMs
    }
}

data class ItemDerivado(
    val id: String,
    val rotulo: String,
    val valor: String?,
    val unidade: String,
    val status: String,
    val detalhe: String = "",
)

/**
 * Acumula a viagem (fluidez e sugestão de K) e monta o painel.
 * A sugestão de K nunca é gravada: [podeGravar] é sempre falso.
 */
class SessaoDerivados {
    var podeGravar: Boolean = false
        private set

    private var rpmAnterior: Int? = null
    private var rpmMinLocal: Int? = null
    private var subindo = false
    private var tropeco: Int? = null
    private var pico: Int? = null
    private var ultimoTropeco: Int? = null
    private var ultimoPico: Int? = null
    private val pedidoPorFaixa = HashMap<String, MutableList<Double>>()

    fun atualizar(t: Mp48Telemetry, obd: ObdPonto? = null): JSONObject {
        podeGravar = false
        observarFluidez(t)
        observarK(t)
        val itens = ArrayList<ItemDerivado>()
        temperaturas(t, itens)
        estados(t, itens)
        nivel(t, itens)
        modeloGas(t, itens)
        sensorVirtual(t, obd, itens)
        consumoEPotencia(t, obd, itens)
        fluidez(itens)
        antiApagao(t, itens)
        sugestaoK(t, itens)
        estimadores(t, obd, itens)
        itens += ItemDerivado(
            "vect_autocal_ee",
            "Leitura 0x0164",
            null,
            "",
            "ABERTO",
            "A central responde recusa. O valor fica sem número.",
        )
        return JSONObject()
            .put("somente_leitura", true)
            .put("pode_gravar", false)
            .put("itens", JSONArray(itens.map { it.json() }))
    }

    private fun temperaturas(t: Mp48Telemetry, itens: MutableList<ItemDerivado>) {
        val gas = TabelaNtc.celsius(t.gasTemperatureRaw)
        val agua = TabelaNtc.celsius(t.waterRaw)
        val alternativa = 109 - t.waterRaw
        itens += ItemDerivado("temp_gas", "Temperatura do gás", fmt(gas, 1), "°C", "INDICIO", "Tabela da central. O cru menos 20 não é usado.")
        itens += ItemDerivado("temp_redutor", "Temperatura do redutor", fmt(agua, 1), "°C", "ABERTO", "Tabela da central, como principal.")
        itens += ItemDerivado(
            "temp_redutor_alternativa",
            "Redutor, conta alternativa",
            alternativa.toString(),
            "°C",
            "ABERTO",
            "109 menos o cru. Os dados não separam esta conta da tabela.",
        )
    }

    private fun estados(t: Mp48Telemetry, itens: MutableList<ItemDerivado>) {
        val (texto, status) = LeituraFisica.estadoInjecao(t.byte10)
        itens += ItemDerivado("byte10", "Injeção", texto, "", status)
        val (fase, faseStatus) = LeituraFisica.faseCorteBaixa(t.fuelByte)
        itens += ItemDerivado(
            "bit01",
            "Corte em rotação baixa",
            fase,
            "",
            if (fase == null) "ABERTO" else faseStatus,
            "O nome exato deste estado segue em aberto.",
        )
    }

    private fun nivel(t: Mp48Telemetry, itens: MutableList<ItemDerivado>) {
        val n = LeituraFisica.nivel(t.levelRaw)
        val texto = if (n.minM3 == null || n.maxM3 == null) null else "${fmt(n.minM3, 2)}–${fmt(n.maxM3, 2)}"
        val detalhe = if (n.reserva) "Medidor no fim da escala. Ainda pode haver gás que ele não mostra." else "Faixa por unidade, um abastecimento só."
        itens += ItemDerivado("gnv_m3", "Gás no cilindro", texto, "m³", n.status, detalhe)
    }

    private fun modeloGas(t: Mp48Telemetry, itens: MutableList<ItemDerivado>) {
        val previsto = LeituraFisica.gasMs(t.petrolMs.takeIf { it > 0.0 })
        val status = if (t.fuel == Mp48Fuel.CNG && previsto != null) "MEDIDO" else if (previsto != null) "INDICIO" else "ABERTO"
        itens += ItemDerivado(
            "gas_modelo",
            "Gás previsto pelo pedido",
            if (previsto == null) null else fmt(previsto, 2),
            "ms",
            if (previsto == null) "ABERTO" else status,
            "gas = a + b × pedido, com o termo fixo.",
        )
    }

    private fun sensorVirtual(t: Mp48Telemetry, obd: ObdPonto?, itens: MutableList<ItemDerivado>) {
        val semCentral = t.raw.isEmpty() && t.rpm <= 0 && t.mapBar == 0.0
        if (!semCentral && t.gasMsDiagnostic != null) return
        val mapMbar = obd?.mapKpa?.times(10.0) ?: (t.mapBar * 1000.0)
        val rpm = obd?.rpm ?: t.rpm.toDouble()
        val pedido = TabelaVirtual.consultar(TabelaVirtual.pedido, mapMbar, rpm)
        val gas = TabelaVirtual.consultar(TabelaVirtual.gas, mapMbar, rpm)
        itens += ItemDerivado(
            "virtual_pedido",
            "Pedido estimado",
            pedido?.let { fmt(it, 2) },
            "ms",
            if (pedido == null) "ABERTO" else "INDICIO",
            "Tabela MAP × rotação, para quando a central do gás não está ligada.",
        )
        itens += ItemDerivado(
            "virtual_gas",
            "Tempo de gás estimado",
            gas?.let { fmt(it, 2) },
            "ms",
            if (gas == null) "ABERTO" else "INDICIO",
        )
    }

    private fun consumoEPotencia(t: Mp48Telemetry, obd: ObdPonto?, itens: MutableList<ItemDerivado>) {
        val mapKpa = obd?.mapKpa ?: (t.mapBar * 100.0)
        val rpm = obd?.rpm ?: t.rpm.toDouble()
        val iat = obd?.iatC ?: TabelaNtc.celsius(t.gasTemperatureRaw)
        val velocidade = obd?.speedKmh
        val noGas = t.fuel == Mp48Fuel.CNG && (t.gasMsDiagnostic ?: 0.0) > 0.0
        if (noGas && mapKpa > 0.0 && rpm > 0.0) {
            val kelvin = iat + 273.15
            val baixo = LeituraFisica.gnvM3PorSegundo(mapKpa * 1000.0, 0.75, kelvin, rpm)
            val alto = LeituraFisica.gnvM3PorSegundo(mapKpa * 1000.0, 0.95, kelvin, rpm)
            val texto = if (baixo == null || alto == null) null else "${fmt(baixo * 3600.0, 2)}–${fmt(alto * 3600.0, 2)}"
            itens += ItemDerivado("consumo_gnv", "Consumo de gás", texto, "m³/h", if (texto == null) "ABERTO" else "INDICIO", "Velocidade-densidade com o pulso de gás presente.")
        } else {
            itens += ItemDerivado("consumo_gnv", "Consumo de gás", null, "m³/h", "ABERTO", "Só com o carro no gás e o pulso medido.")
        }
        val corte = obd?.let {
            CarScannerCalcs.estimatedFuelCut(
                mapKpa, rpm, it.speedKmh ?: 0.0, it.tpsPct ?: 100.0,
                23.0, 1000.0, 25.0, 16.0,
            )
        } ?: false
        val vazao = if (obd?.mapKpa != null && obd.iatC != null) {
            // K empírico das constantes: a vazão em si segue ABERTO.
            val k = if (rpm <= 1000.0) 0.011449 else 0.012267
            if (corte) 0.0 else k * mapKpa * rpm / (obd.iatC + 273.15)
        } else null
        val potencia = vazao?.let { CarScannerCalcs.powerKw(it, 0.73, 43.0, 0.33) }
        itens += ItemDerivado(
            "potencia_combustivel",
            "Potência pelo combustível",
            potencia?.let { fmt(it, 1) },
            "kW",
            "ABERTO",
            "Fórmula do medidor de bordo. A vazão ainda não está fechada.",
        )
        val torque = if (potencia != null && rpm > 0.0) {
            val fator = 0.73549875 / 1.35962 * 1000.0
            potencia * fator / (rpm * 2.0 * PI / 60.0)
        } else null
        itens += ItemDerivado("torque", "Torque", torque?.let { fmt(it, 0) }, "Nm", if (torque == null) "ABERTO" else "ABERTO")
        val vel = velocidade
        if (vel != null && vel > 1.0 && obd?.accel != null) {
            val a = obd.accel
            val v = vel / 3.6
            val pot = { massa: Double -> massa * a * v + 0.5 * 1.18 * 0.61 * v * v * v + 0.012 * massa * 9.81 * v }
            val p1 = pot(1000.0) / 1000.0
            val p2 = pot(1300.0) / 1000.0
            itens += ItemDerivado("potencia_roda", "Potência na roda", "${fmt(minOf(p1, p2), 1)}–${fmt(maxOf(p1, p2), 1)}", "kW", "INDICIO", "Massa entre 1.000 e 1.300 kg.")
        } else {
            itens += ItemDerivado("potencia_roda", "Potência na roda", null, "kW", "ABERTO", "Falta velocidade ou a variação dela.")
        }
    }

    private fun observarFluidez(t: Mp48Telemetry) {
        val antes = rpmAnterior
        rpmAnterior = t.rpm
        if (antes == null) return
        if (t.rpm + 40 < antes) {
            rpmMinLocal = t.rpm
            subindo = false
            return
        }
        val piso = rpmMinLocal
        if (piso != null && t.rpm > piso + 200 && t.rpm > antes) {
            if (!subindo) {
                subindo = true
                tropeco = t.rpmPerCycle
                pico = t.rpmPerCycle
            } else {
                tropeco = minOf(tropeco ?: t.rpmPerCycle, t.rpmPerCycle)
                pico = maxOf(pico ?: t.rpmPerCycle, t.rpmPerCycle)
            }
        } else if (subindo && t.rpm <= antes) {
            ultimoTropeco = tropeco
            ultimoPico = pico
            subindo = false
        }
    }

    private fun fluidez(itens: MutableList<ItemDerivado>) {
        val queda = if (subindo) tropeco else ultimoTropeco
        val alta = if (subindo) pico else ultimoPico
        val texto = if (queda == null || alta == null) null else "queda $queda, pico $alta"
        val nota = when {
            queda == null -> null
            queda < 0 -> "houve uma queda na retomada"
            else -> "retomada sem queda"
        }
        itens += ItemDerivado("fluidez", "Retomada", nota ?: texto, "rpm/ciclo", if (queda == null) "ABERTO" else "MEDIDO", texto ?: "Ainda não houve retomada nesta viagem.")
    }

    private fun antiApagao(t: Mp48Telemetry, itens: MutableList<ItemDerivado>) {
        val caindo = t.rpmPerCycle < -30 && t.rpm in 1..1800
        itens += ItemDerivado(
            "delta_rpm",
            "Variação da rotação",
            t.rpmPerCycle.toString(),
            "rpm/ciclo",
            "MEDIDO",
            if (caindo) "A rotação está caindo. O app só mostra; não grava o anti-apagão." else "Por ciclo do motor. Só leitura.",
        )
    }

    private fun observarK(t: Mp48Telemetry) {
        if (t.rpm < 700 || t.petrolMs <= 0.3 || abs(t.rpmPerCycle) > 12) return
        if (t.fuelByte and 0x04 != 0) return
        val faixa = (t.mapBar * 100.0 / 5.0).toInt()
        val chave = "$faixa:${if (t.fuel == Mp48Fuel.CNG) "gas" else if (t.fuel == Mp48Fuel.PETROL) "gasolina" else "outro"}"
        if (!chave.endsWith("outro")) {
            pedidoPorFaixa.getOrPut(chave) { ArrayList() }.add(t.petrolMs)
        }
    }

    private fun sugestaoK(t: Mp48Telemetry, itens: MutableList<ItemDerivado>) {
        val faixa = (t.mapBar * 100.0 / 5.0).toInt()
        val gas = pedidoPorFaixa["$faixa:gas"].orEmpty()
        val pet = pedidoPorFaixa["$faixa:gasolina"].orEmpty()
        if (gas.size < 25 || pet.size < 25) {
            itens += ItemDerivado("sugestao_k", "Sugestão de ajuste", null, "", "ABERTO", "Ainda não há os dois combustíveis nesta faixa. Nada é gravado.")
            return
        }
        val q = mediana(gas) / mediana(pet)
        val pct = (q - 1.0) * 100.0
        itens += ItemDerivado(
            "sugestao_k",
            "Sugestão de ajuste",
            "×${fmt(q, 2)} (${fmt(pct, 0)}%)",
            "",
            "INDICIO",
            "Só sugestão, nesta faixa de pressão. O app não grava.",
        )
    }

    private fun estimadores(t: Mp48Telemetry, obd: ObdPonto?, itens: MutableList<ItemDerivado>) {
        val temCentral = t.raw.size >= 34 || t.rpm > 0 || t.mapBar != 0.0
        val temObd = obd?.rpm != null || obd?.mapKpa != null
        val soObd = temObd && !temCentral
        val soMp48 = temCentral && !temObd
        if (soObd) {
            val rpm = obd?.rpm
            val map = obd?.mapKpa
            itens += estimado("est_rpm", "Rotação pela tomada", rpm, "rpm", ConstantesOmegas.statusCruzado("mp48_estimaveis_de_obd", "rpm MP48"))
            itens += estimado("est_map", "Pressão pela tomada", map?.times(10.0), "mbar", ConstantesOmegas.statusCruzado("mp48_estimaveis_de_obd", "MAP MP48 mbar"))
            val pedido = if (map != null && rpm != null) TabelaVirtual.consultar(TabelaVirtual.pedido, map * 10.0, rpm) else null
            val stPedido = ConstantesOmegas.statusCruzado("mp48_estimaveis_de_obd", "ped_ms gasolina")
            itens += estimado("est_pedido", "Pedido estimado", if (stPedido == "ABERTO") null else pedido, "ms", stPedido)
            val gasSt = ConstantesOmegas.statusCruzado("mp48_estimaveis_de_obd", "gas_ms (gas, injecao>0)")
            val gas = if (gasSt == "ABERTO") null else LeituraFisica.gasMs(pedido)
            itens += estimado("est_gas", "Gás estimado", gas, "ms", gasSt)
            itens += ItemDerivado("est_pressao", "Pressão do gás pela tomada", null, "bar", "ABERTO")
            itens += ItemDerivado("est_nivel", "Nível do gás pela tomada", null, "", "ABERTO")
            itens += ItemDerivado("est_modo", "Gás ou gasolina pela tomada", null, "", "ABERTO")
        }
        if (soMp48) {
            val stRpm = ConstantesOmegas.statusCruzado("obd_estimaveis_de_mp48", "010C rpm")
            val stMap = ConstantesOmegas.statusCruzado("obd_estimaveis_de_mp48", "010B MAP kPa")
            itens += estimado("obd_rpm", "Rotação sem a tomada", t.rpm.toDouble(), "rpm", stRpm)
            itens += estimado("obd_map", "Pressão sem a tomada", t.mapBar * 100.0, "kPa", stMap)
            itens += ItemDerivado("obd_carga", "Carga do motor", null, "%", "ABERTO", "O estudo tem indício, mas o modelo não está no aparelho.")
            itens += ItemDerivado("obd_iat", "Ar de entrada", null, "°C", "ABERTO", "O estudo tem indício, mas o modelo não está no aparelho.")
            itens += ItemDerivado("obd_velocidade", "Velocidade", null, "km/h", "ABERTO")
            itens += ItemDerivado("obd_sonda", "Sonda", null, "V", "ABERTO")
        }
    }

    private fun estimado(id: String, rotulo: String, valor: Double?, unidade: String, status: String): ItemDerivado {
        val mostra = status == "MEDIDO" || status == "INDICIO"
        return ItemDerivado(id, rotulo, if (mostra) valor?.let { fmt(it, if (abs(it) >= 100) 0 else 1) } else null, unidade, if (mostra && valor != null) status else "ABERTO")
    }

    private fun mediana(valores: List<Double>): Double {
        val s = valores.sorted()
        val meio = s.size / 2
        return if (s.size % 2 == 0) (s[meio - 1] + s[meio]) / 2.0 else s[meio]
    }

    private fun fmt(n: Double, casas: Int): String = "%.${casas}f".format(java.util.Locale.US, n)

    private fun ItemDerivado.json(): JSONObject = JSONObject()
        .put("id", id)
        .put("rotulo", rotulo)
        .put("valor", valor ?: JSONObject.NULL)
        .put("unidade", unidade)
        .put("status", status)
        .put("detalhe", detalhe)
}

fun telemetriaDoLive(live: JSONObject): Mp48Telemetry {
    val fuel = when (live.optString("fuel")) {
        "GNV" -> Mp48Fuel.CNG
        "GASOLINA" -> Mp48Fuel.PETROL
        "TRANSICAO" -> Mp48Fuel.TRANSITION
        "CUTOFF" -> Mp48Fuel.CUTOFF
        "DESLIGADO" -> Mp48Fuel.ENGINE_OFF
        else -> Mp48Fuel.UNKNOWN
    }
    fun num(chave: String, padrao: Double = 0.0): Double {
        if (!live.has(chave) || live.isNull(chave)) return padrao
        return live.optDouble(chave, padrao)
    }
    return Mp48Telemetry(
        capturedAtElapsedMs = live.optLong("captured_elapsed_ms"),
        rpm = live.optInt("rpm"),
        levelRaw = live.optInt("level_raw"),
        gasRaw = live.optInt("gas_raw"),
        gasMsDiagnostic = if (!live.has("gas_ms_diagnostic") || live.isNull("gas_ms_diagnostic")) null else live.getDouble("gas_ms_diagnostic"),
        petrolRaw = live.optInt("petrol_raw"),
        petrolCounts = live.optInt("petrol_counts"),
        petrolMs = num("petrol_ms"),
        dynamicCorrection = live.optInt("unknown_raw_19"),
        fuelByte = live.optInt("fuel_byte"),
        fuel = fuel,
        state = live.optString("state"),
        waterRaw = live.optInt("water_raw"),
        waterC = live.optInt("water_c"),
        gasC = live.optInt("gas_c"),
        gasPressureRaw = live.optInt("gas_pressure_raw"),
        gasPressureAbsBar = num("gas_pressure_abs_bar"),
        mapRaw = live.optInt("map_raw"),
        mapBar = num("load_bar"),
        pressureDiffBar = num("pressure_diff_bar"),
        plausible = live.optBoolean("plausible"),
        gasTemperatureRaw = live.optInt("gas_temperature_raw"),
        rpmPerCycle = live.optInt("rpm_per_cycle"),
        byte10 = live.optInt("byte10"),
        raw = ByteArray(34),
    )
}

data class ObdPonto(
    val rpm: Double? = null,
    val mapKpa: Double? = null,
    val speedKmh: Double? = null,
    val iatC: Double? = null,
    val tpsPct: Double? = null,
    val baroKpa: Double? = null,
    val accel: Double? = null,
)
