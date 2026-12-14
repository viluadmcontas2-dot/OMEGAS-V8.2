package com.omegas.prohub.diagnostico

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.omegas.prohub.settings.AppSettings
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter

/**
 * Armazenamento público durável independente da instalação do app:
 * - Pasta principal: `/storage/emulated/0/Download/Omegas/<sessao>/`
 * - Importação única (sem apagar origem): `/storage/emulated/0/Omegas/importado_android_data/`
 * - Pacote Antigravity (offline): `/storage/emulated/0/Estudo do GNV/omegas_inbox/<sessao>/`
 *
 * Usa `MANAGE_EXTERNAL_STORAGE` quando autorizado; se não estiver autorizado no Android 10+,
 * grava em MediaStore `Download/Omegas/...` e mantém cópia espelho local até a permissão ser dada.
 */
class ExternalSessionStorage(
    private val context: Context,
    private val settings: AppSettings,
    private val internalFallbackRoot: File,
) {
    companion object {
        const val PUBLIC_OMEGAS_SUBDIR = "Omegas"
        const val PUBLIC_IMPORT_ROOT = "Omegas/importado_android_data"
        const val ANTIGRAVITY_INBOX_REL = "Estudo do GNV/omegas_inbox"

        /**
         * Usa `application/octet-stream` para o MediaStore preservar exatamente a extensão (`.jsonl`, `.csv`, `.md`, `.json`)
         * e usa modo `"wa"` para anexar em arquivos incrementais sem criar duplicatas `(1).json`.
         */
        fun mediaStoreSpec(fileName: String, append: Boolean): Pair<String, String> {
            val mode = if (append) "wa" else "wt"
            val mime = if (fileName.endsWith(".csv", ignoreCase = true)) "text/csv" else "application/octet-stream"
            return mime to mode
        }

        val CSV_HEADER: String = listOf(
            "wall_ms",
            "elapsed_ms",
            "has_mp48",
            "fuel_state",
            "state_raw",
            "rpm",
            "rpm_per_cycle",
            "map_bar",
            "petrol_ms",
            "gas_ms",
            "petrol_raw",
            "gas_raw",
            "gas_pressure_abs_bar",
            "pressure_diff_bar",
            "water_c",
            "gas_c",
            "ecu_voltage_v",
            "level_raw",
            "obd_connected",
            "obd_rpm",
            "obd_map_kpa",
            "obd_o2_b1s1_v",
            "obd_o2_b1s1_trim_pct",
            "obd_o2_b1s2_v",
            "obd_tps_pct",
            "obd_rel_tps_pct",
            "obd_tps_b_pct",
            "obd_pedal_d_pct",
            "obd_pedal_e_pct",
            "obd_speed_kmh",
            "obd_load_pct",
            "obd_ect_c",
            "obd_stft_pct",
            "obd_ltft_pct",
            "obd_timing_deg",
            "obd_iat_c",
            "obd_voltage_v",
            "gps_speed_kmh",
            "ve_pct",
            "gasoline_lh",
            "gasoline_l_100km",
            "gasoline_kml",
            "gnv_m3h",
            "gnv_m3_100km",
            "gnv_km_m3",
            "gnv_method",
            "cost_brl_km",
            "power_dyn_kw",
            "torque_dyn_kgfm",
            "torque_load_kgfm",
            "gear",
            "mixture_status",
            "timing_status",
            "regime_id",
            "mp48_age_ms",
            "obd_age_ms",
            "obd_fast_age_ms",
            "obd_slow_age_ms",
            "gps_age_ms",
            "k_map_interp",
            "k_curve_interp",
            "k_applied",
            "cutoff_active",
            "p_rif_press_diff_0",
            "p_tempo_ritorno_benzina",
            "p_anti_stallo_0",
            "p_anti_stallo_1",
            "p_anti_stallo_2",
            "p_anti_stallo_3",
            "p_anti_stallo_4",
            "p_giri_per_k",
            "p_extra_inj_0",
            "p_temp_rid_cambio",
            "p_giri_min_cambio",
            "gas_ref_cell",
            "gas_ref_n",
            "gas_ref_petrol_ms",
            "gas_ref_o2_v",
            "gas_ref_stft_pct",
            "gas_ref_ltft_pct",
            "gas_ref_torque_nm",
            "gas_ref_rpm_std",
            "equiv_effective",
            "k_deviation_pct",
            "k_off_flag",
            "o2_est_v",
            "o2_state_est",
            "stft_est_pct",
            "ltft_est_pct",
            "load_est_pct",
            "tps_est_pct",
            "speed_est_kmh",
            "torque_est_nm",
            "virtual_obd_conf",
        ).joinToString(",")

        val README_CONTENT: String = """
# OMEGAS — Esquema de Sessões e Fórmulas Embarcadas

Todos os arquivos abaixo são produzidos em modo **SOMENTE LEITURA** (nenhum comando de gravação sai para a central Landi nem para a ECU OBD).

## 1. Estrutura de pastas
- `/storage/emulated/0/Download/Omegas/<sessao>/`
  - `telemetria.csv` — linha do tempo unificada (1 linha por tick, mesmo relógio `wall_ms` + `elapsed_ms`), juntando MP48 + OBD + configuração vigente (`regime_id`, `p_*`, `k_*`) + idades (`*_age_ms`) + referência de gasolina (`gas_ref_*`) + OBD virtual (`*_est`).
  - `events.jsonl` — eventos detectados em tempo real (1 JSON por linha), com janela de 5 s antes e 5 s depois.
  - `regimes.json` — regimes de configuração e comparação estatística entre eles.
  - `drivers.json` — ranking dos fatores que mais afetam cada desfecho em condições comparáveis.
  - `session_summary.json` — resumo da viagem: consumos, custos, confiabilidade/alinhamento, holdout do OBD virtual, eventos e sugestões.
  - `README_SESSOES.md` — este documento.
- `/storage/emulated/0/Download/Omegas/mudancas/changelog.jsonl` — histórico de alterações lidas nos parâmetros da central.
- `/storage/emulated/0/Download/Omegas/modelos/` — estados persistidos dos modelos online (RLS + holdout + Page-Hinkley, Welford de gasolina, regimes de correlação cruzada).
- `/storage/emulated/0/Download/Omegas/aprendizado/gasoline_baseline.json` — cópia da linha de base da gasolina aprendida por Welford.
- `/storage/emulated/0/Omegas/importado_android_data/` — cópia única (não destrutiva) do que existia em `Android/data/<pacote>/files/`.
- `/storage/emulated/0/Estudo do GNV/omegas_inbox/<sessao>/` — pacote copiado ao tocar em "Pedir análise ao Antigravity" (sem rede).

## 2. Colunas de `telemetria.csv`
- Tempo: `wall_ms` (Unix epoch ms), `elapsed_ms` (`SystemClock.elapsedRealtime()` ms — mesmo relógio para MP48 e OBD).
- MP48: `has_mp48`, `fuel_state`, `state_raw`, `rpm`, `rpm_per_cycle`, `map_bar`, `petrol_ms`, `gas_ms`, `petrol_raw`, `gas_raw`, `gas_pressure_abs_bar`, `pressure_diff_bar`, `water_c`, `gas_c`, `ecu_voltage_v`, `level_raw`.
- OBD: `obd_connected`, `obd_rpm`, `obd_map_kpa`, `obd_o2_b1s1_v`, `obd_o2_b1s1_trim_pct`, `obd_o2_b1s2_v`, `obd_tps_pct`, `obd_rel_tps_pct`, `obd_tps_b_pct`, `obd_pedal_d_pct`, `obd_pedal_e_pct`, `obd_speed_kmh`, `obd_load_pct`, `obd_ect_c`, `obd_stft_pct`, `obd_ltft_pct`, `obd_timing_deg`, `obd_iat_c`, `obd_voltage_v`, `gps_speed_kmh`.
- Derivadas: `ve_pct`, `gasoline_lh`, `gasoline_l_100km`, `gasoline_kml`, `gnv_m3h`, `gnv_m3_100km`, `gnv_km_m3`, `gnv_method`, `cost_brl_km`, `power_dyn_kw`, `torque_dyn_kgfm`, `torque_load_kgfm`, `gear`, `mixture_status`, `timing_status`.
- Campos desconhecidos ficam vazios no CSV (e `null` no JSON), nunca `0`.

## 3. Fórmulas matemáticas (Peugeot 208 1.0 3 cil. — 999 cc)
1. **Eficiência Volumétrica (VE):** interpolação bilinear por `RPM × MAP (kPa)` em mapa calibrado (0,62 a 0,93).
2. **Consumo de Gasolina (Speed-Density):**
   - Massa de ar: `m_ar (kg/s) = (MAP_kPa * V_d * VE * RPM) / (120 * 287,05 * (IAT_C + 273,15))`, com `V_d = 0,999 L`.
   - Vazão mássica: `m_comb = m_ar / AFR` (`AFR = 14,7` padrão, ajustável).
   - Vazão volumétrica: `L/h = (m_comb / 0,745) * 3600` (em corte de injeção = `0,0`).
   - Consumo por distância (`velocidade >= 3 km/h`): `L/100 km = 100 * (L/h) / km/h`, `km/L = km/h / (L/h)`.
3. **Consumo de GNV (`m³/h`, `m³/100 km`, `km/m³`):**
   - Método 1 (`injetor_gas_ms`, quando vazão do injetor calibrada > 0): `m³/h = gas_ms * (RPM / 1000) * vazao_1ms`.
   - Método 2 (`equivalente_gasolina_x_k`, fallback): `m³/h = gasolina_equiv_Lh * 0,90 * K_efetivo`, onde `K_efetivo = gas_ms / petrol_ms` (ou `K` ativo).
4. **Custo por km (R$/km):**
   - No GNV: `(m³/100 km / 100) * preço_GNV_R$/m³`.
   - Na gasolina: `(L/100 km / 100) * preço_gasolina_R$/L`.
5. **Potência e Torque por Dinâmica:**
   - Parâmetros: `m = 1140 kg`, `Cd·A = 0,70 m²`, `Crr = 0,012`, `ρ_ar = 1,184 kg/m³`, `g = 9,80665 m/s²`, `v = km/h / 3,6`.
   - `F_total = max(0, Crr·m·g + 0,5·ρ_ar·CdA·v² + m·a)`.
   - `P_dyn (kW) = F_total * v / 1000`, `P_dyn (cv) = P_dyn * 1,35962`.
   - `T_dyn (Nm) = (P_dyn * 1000) / (RPM * 2π / 60)`, `T_dyn (kgfm) = T_dyn / 9,80665`.
   - Marcha estimada pela relação `(km/h) / (RPM / 1000)` comparada às 5 marchas (`7,5 / 13,8 / 20,5 / 27,5 / 34,5`).
6. **Torque por Carga (OBD PID 0104):**
   - `T_carga (kgfm) = (carga_% / 100) * 9,7`, `T_carga (Nm) = T_carga * 9,80665`.
7. **Sonda O2 (PID 0114):**
   - Oscilando entre `< 0,35 V` e `> 0,60 V` na janela = `OK_OSCILANDO`; `< 0,20 V` = `POBRE`; `> 0,80 V` = `RICA`.
8. **Linha de base na gasolina (Welford):**
   - Média e desvio padrão incrementais (`mean`, `m2`, `n`) por célula `250 rpm × 0,05 bar` para `rpm_per_cycle`, `O2` e `petrol_ms`.
9. **Comparação antes × depois de mudanças (`changelog.jsonl`):**
   - Intersecta apenas as células `rpm × MAP` presentes antes e depois da mudança; compara taxas por hora de eventos, % O2 pobre/rica, trims, razão gás/gasolina, torque na retomada e consumo.
""".trimIndent() + "\n"
    }

    private var activeSessionId: String = ""
    private var activeSessionDir: File? = null
    private var csvWriter: BufferedWriter? = null
    private var eventsFile: File? = null
    private var summaryFile: File? = null
    private var regimesFile: File? = null
    private var driversFile: File? = null
    private var mediaStoreMode = false
    private val mediaStoreUris = HashMap<String, Uri>()
    private val mediaStoreFlushedBytes = HashMap<String, Long>()

    fun hasAllFilesAccess(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()

    fun publicDownloadsOmegasRoot(): File {
        val downloads = try {
            @Suppress("DEPRECATION")
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        } catch (_: Exception) {
            File("/storage/emulated/0/Download")
        }
        return File(downloads, PUBLIC_OMEGAS_SUBDIR)
    }

    fun effectiveRoot(): File {
        val pub = publicDownloadsOmegasRoot()
        if (hasAllFilesAccess() || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            if (runCatching { pub.mkdirs(); pub.canWrite() }.getOrDefault(false)) {
                return pub
            }
        }
        return File(internalFallbackRoot, "omegas_public_mirror").apply { mkdirs() }
    }

    fun mudancasDir(): File = File(effectiveRoot(), "mudancas").apply { mkdirs() }

    fun aprendizadoDir(): File = File(effectiveRoot(), "aprendizado").apply { mkdirs() }

    fun modelosDir(): File = File(effectiveRoot(), "modelos").apply { mkdirs() }

    fun patchesDir(): File = File(effectiveRoot(), "patches").apply { mkdirs() }

    fun storageStatusJson(): JSONObject = JSONObject()
        .put("allFilesAccess", hasAllFilesAccess())
        .put("publicPath", publicDownloadsOmegasRoot().absolutePath)
        .put("activeRoot", effectiveRoot().absolutePath)
        .put("activeSessionId", activeSessionId)
        .put("activeSessionPath", activeSessionDir?.absolutePath ?: JSONObject.NULL)
        .put("androidDataMigrated", settings.androidDataMigratedV1)
        .put("mediaStoreFallback", mediaStoreMode)

    /**
     * Na 1ª execução (e novamente se a permissão for concedida depois), copia sem apagar tudo de
     * `getExternalFilesDir()` (`Android/data/<pacote>/files/`) para `/storage/emulated/0/Omegas/importado_android_data/`.
     */
    fun migrateAndroidDataOnce(): JSONObject {
        if (settings.androidDataMigratedV1) {
            return JSONObject().put("ok", true).put("alreadyMigrated", true).put("copied", 0)
        }
        val sourceRoot = context.getExternalFilesDir(null)
            ?: return JSONObject().put("ok", true).put("copied", 0).put("reason", "sem_external_files_dir")

        val extRoot = try {
            @Suppress("DEPRECATION")
            Environment.getExternalStorageDirectory()
        } catch (_: Exception) {
            File("/storage/emulated/0")
        }
        val destRoot = File(extRoot, PUBLIC_IMPORT_ROOT)
        if (!hasAllFilesAccess() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return JSONObject().put("ok", false).put("pendingPermission", true).put("copied", 0)
        }

        var copied = 0
        var failed = 0
        runCatching {
            destRoot.mkdirs()
            sourceRoot.walkTopDown()
                .filter { it.isFile }
                .forEach { src ->
                    val rel = src.relativeTo(sourceRoot).invariantSeparatorsPath
                    val dst = File(destRoot, rel)
                    dst.parentFile?.mkdirs()
                    if (dst.isFile && dst.length() == src.length()) return@forEach
                    val ok = runCatching {
                        src.inputStream().use { inp ->
                            FileOutputStream(dst).use { out -> inp.copyTo(out, 64 * 1024) }
                        }
                        true
                    }.getOrDefault(false)
                    if (ok) copied++ else failed++
                }
        }.onFailure { failed++ }

        if (failed == 0 && destRoot.exists()) {
            settings.androidDataMigratedV1 = true
        }
        return JSONObject()
            .put("ok", failed == 0)
            .put("copied", copied)
            .put("failed", failed)
            .put("dest", destRoot.absolutePath)
    }

    @Synchronized
    fun ensureSessionStarted(sessionId: String): File {
        if (activeSessionId == sessionId && activeSessionDir != null && csvWriter != null) {
            return activeSessionDir!!
        }
        closeActiveSession()
        activeSessionId = sessionId
        val root = effectiveRoot()
        mediaStoreMode = root != publicDownloadsOmegasRoot() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

        val dir = File(root, sessionId).apply { mkdirs() }
        activeSessionDir = dir
        val csvFile = File(dir, "telemetria.csv")
        val isNewCsv = !csvFile.isFile || csvFile.length() == 0L
        csvWriter = BufferedWriter(OutputStreamWriter(FileOutputStream(csvFile, true), Charsets.UTF_8)).apply {
            if (isNewCsv) {
                write(CSV_HEADER)
                newLine()
                flush()
            }
        }
        eventsFile = File(dir, "events.jsonl")
        summaryFile = File(dir, "session_summary.json")
        regimesFile = File(dir, "regimes.json")
        driversFile = File(dir, "drivers.json")
        runCatching {
            File(root, "README_SESSOES.md").writeText(README_CONTENT, Charsets.UTF_8)
            File(dir, "README_SESSOES.md").writeText(README_CONTENT, Charsets.UTF_8)
        }
        if (mediaStoreMode) {
            publishTextToMediaStore("Download/Omegas", "README_SESSOES.md", README_CONTENT, append = false)
        }
        return dir
    }

    @Synchronized
    fun appendTelemetryRow(
        frame: DiagnosticoFrame,
        m: DerivedMetrics,
        regimeId: String = "reg_sem_leitura",
        ages: SourceAges = SourceAges(),
        ecuParams: EcuReadOnlyParams = EcuReadOnlyParams(),
        kMapInterp: Double? = null,
        kCurveInterp: Double? = null,
        kApplied: Double? = null,
        cutoffActive: Boolean = false,
        gasRef: GasolineLineReference? = null,
        vObd: VirtualObdEstimate = VirtualObdEstimate(),
    ) {
        val w = csvWriter ?: return
        val row = listOf(
            frame.wallMs.toString(),
            frame.elapsedMs.toString(),
            if (frame.hasMp48) "1" else "0",
            csvStr(frame.fuelState),
            csvStr(frame.stateRaw),
            if (frame.hasMp48) frame.rpm.toString() else "",
            if (frame.hasMp48) frame.rpmPerCycle.toString() else "",
            if (frame.hasMp48) fmt(frame.mapBar, 3) else "",
            if (frame.hasMp48) fmt(frame.petrolMs, 3) else "",
            fmtOpt(frame.gasMs, 3),
            if (frame.hasMp48) frame.petrolRaw.toString() else "",
            if (frame.hasMp48) frame.gasRaw.toString() else "",
            if (frame.hasMp48) fmt(frame.gasPressureAbsBar, 3) else "",
            if (frame.hasMp48) fmt(frame.pressureDiffBar, 3) else "",
            frame.waterC?.toString() ?: "",
            frame.gasC?.toString() ?: "",
            fmtOpt(frame.ecuVoltageV, 2),
            frame.levelRaw?.toString() ?: "",
            if (frame.obdConnected) "1" else "0",
            fmtOpt(frame.obdRpm, 1),
            fmtOpt(frame.obdMapKpa, 1),
            fmtOpt(frame.obdO2B1S1V, 3),
            fmtOpt(frame.obdO2B1S1TrimPct, 2),
            fmtOpt(frame.obdO2B1S2V, 3),
            fmtOpt(frame.obdTpsPct, 1),
            fmtOpt(frame.obdRelTpsPct, 1),
            fmtOpt(frame.obdTpsBPct, 1),
            fmtOpt(frame.obdPedalDPct, 1),
            fmtOpt(frame.obdPedalEPct, 1),
            fmtOpt(frame.obdSpeedKmh, 1),
            fmtOpt(frame.obdLoadPct, 1),
            fmtOpt(frame.obdEctC, 1),
            fmtOpt(frame.obdStftPct, 2),
            fmtOpt(frame.obdLtftPct, 2),
            fmtOpt(frame.obdTimingDeg, 1),
            fmtOpt(frame.obdIatC, 1),
            fmtOpt(frame.obdVoltageV, 2),
            fmtOpt(frame.gpsSpeedKmh, 1),
            fmtOpt(m.vePct, 1),
            fmtOpt(m.gasolineLh, 3),
            fmtOpt(m.gasolineLPer100km, 2),
            fmtOpt(m.gasolineKmPerL, 2),
            fmtOpt(m.gnvM3h, 3),
            fmtOpt(m.gnvM3Per100km, 2),
            fmtOpt(m.gnvKmPerM3, 2),
            csvStr(m.gnvMethod),
            fmtOpt(m.costPerKmBrl, 3),
            fmtOpt(m.powerDynKw, 2),
            fmtOpt(m.torqueDynKgfm, 2),
            fmtOpt(m.torqueLoadKgfm, 2),
            m.gear?.toString() ?: "",
            csvStr(m.mixtureStatus),
            csvStr(m.timingStatus),
            csvStr(regimeId),
            ages.mp48AgeMs?.toString() ?: "",
            ages.obdAgeMs?.toString() ?: "",
            ages.obdFastAgeMs?.toString() ?: "",
            ages.obdSlowAgeMs?.toString() ?: "",
            ages.gpsAgeMs?.toString() ?: "",
            fmtOpt(kMapInterp, 2),
            fmtOpt(kCurveInterp, 4),
            fmtOpt(kApplied, 4),
            if (cutoffActive) "1" else "0",
            ecuParams.rifPressDiff0Mbar?.let { fmt(it / 1000.0, 2) } ?: "",
            ecuParams.tempoRitornoBenzinaS?.toString() ?: "",
            ecuParams.antiStallo?.getOrNull(0)?.toString() ?: "",
            ecuParams.antiStallo?.getOrNull(1)?.toString() ?: "",
            ecuParams.antiStallo?.getOrNull(2)?.toString() ?: "",
            ecuParams.antiStallo?.getOrNull(3)?.toString() ?: "",
            ecuParams.antiStallo?.getOrNull(4)?.toString() ?: "",
            csvStr(ecuParams.rpmBins?.joinToString("|") ?: ""),
            ecuParams.extraInj0?.toString() ?: "",
            ecuParams.tempRidCambioC?.toString() ?: "",
            ecuParams.giriMinCambio?.toString() ?: "",
            csvStr(gasRef?.cellKey ?: ""),
            gasRef?.n?.toString() ?: "",
            fmtOpt(gasRef?.petrolRefMs, 3),
            fmtOpt(gasRef?.o2RefV, 3),
            fmtOpt(gasRef?.stftRefPct, 2),
            fmtOpt(gasRef?.ltftRefPct, 2),
            fmtOpt(gasRef?.torqueRefNm, 2),
            fmtOpt(gasRef?.rpmStdRef, 1),
            fmtOpt(gasRef?.equivEffective, 3),
            fmtOpt(gasRef?.kDeviationPct, 2),
            gasRef?.let { if (it.kOffFlag) "1" else "0" } ?: "",
            fmtOpt(vObd.o2EstV, 3),
            csvStr(vObd.o2StateEst ?: ""),
            fmtOpt(vObd.stftEstPct, 2),
            fmtOpt(vObd.ltftEstPct, 2),
            fmtOpt(vObd.loadEstPct, 1),
            fmtOpt(vObd.tpsEstPct, 1),
            fmtOpt(vObd.speedEstKmh, 1),
            fmtOpt(vObd.torqueEstNm, 2),
            fmtOpt(vObd.confidence, 3),
        ).joinToString(",")
        runCatching {
            w.write(row)
            w.newLine()
        }
    }

    @Synchronized
    fun flushCsv() {
        runCatching { csvWriter?.flush() }
    }

    @Synchronized
    fun appendEvent(event: DiagnosticoEvent) {
        val f = eventsFile ?: return
        runCatching {
            f.appendText(event.toJson().toString() + "\n", Charsets.UTF_8)
        }
    }

    @Synchronized
    fun writeSummary(summary: JSONObject) {
        writeAtomicJsonFile(summaryFile, summary)
        if (mediaStoreMode && activeSessionId.isNotBlank()) {
            publishSessionToMediaStore(activeSessionId)
        }
    }

    @Synchronized
    fun writeRegimes(regimes: JSONObject) {
        writeAtomicJsonFile(regimesFile, regimes)
    }

    @Synchronized
    fun writeDrivers(drivers: JSONObject) {
        writeAtomicJsonFile(driversFile, drivers)
    }

    private fun writeAtomicJsonFile(target: File?, json: JSONObject) {
        val f = target ?: return
        val text = json.toString(2)
        runCatching {
            val tmp = File(f.parentFile, ".${f.name}.tmp")
            tmp.writeText(text, Charsets.UTF_8)
            if (!tmp.renameTo(f)) {
                tmp.copyTo(f, overwrite = true)
                tmp.delete()
            }
        }
    }

    @Synchronized
    fun closeActiveSession() {
        runCatching {
            csvWriter?.flush()
            csvWriter?.close()
        }
        csvWriter = null
        if (mediaStoreMode && activeSessionId.isNotBlank()) {
            publishSessionToMediaStore(activeSessionId)
        }
    }

    /**
     * Botão "Pedir análise ao Antigravity": copia o pacote da sessão atual (ou mais recente),
     * changelog e linha de base para `/storage/emulated/0/Estudo do GNV/omegas_inbox/<sessao>/`.
     * 100% offline: sem rede, sem LLM no app.
     */
    @Synchronized
    fun exportToAntigravityInbox(): JSONObject {
        flushCsv()
        val extRoot = try {
            @Suppress("DEPRECATION")
            Environment.getExternalStorageDirectory()
        } catch (_: Exception) {
            File("/storage/emulated/0")
        }
        val inboxBase = File(extRoot, ANTIGRAVITY_INBOX_REL)
        val root = effectiveRoot()
        val sessionDir = activeSessionDir?.takeIf { it.isDirectory }
            ?: root.listFiles { f -> f.isDirectory && f.name.startsWith("sessao_") }
                ?.maxByOrNull { it.lastModified() }
            ?: return JSONObject()
                .put("ok", false)
                .put("error", "Nenhuma sessão gravada ainda para copiar.")

        val targetDir = File(inboxBase, sessionDir.name)
        return try {
            if (!hasAllFilesAccess() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                return JSONObject()
                    .put("ok", false)
                    .put("needsPermission", true)
                    .put("error", "Autorize o acesso a todos os arquivos para copiar para /storage/emulated/0/Estudo do GNV/omegas_inbox/.")
            }
            targetDir.mkdirs()
            var count = 0
            sessionDir.listFiles { f -> f.isFile && !f.name.startsWith(".") }?.forEach { src ->
                src.copyTo(File(targetDir, src.name), overwrite = true)
                count++
            }
            val mudancas = File(mudancasDir(), "changelog.jsonl")
            if (mudancas.isFile) {
                mudancas.copyTo(File(targetDir, "changelog.jsonl"), overwrite = true)
                count++
            }
            val baseline = File(aprendizadoDir(), "gasoline_baseline.json")
            if (baseline.isFile) {
                baseline.copyTo(File(targetDir, "gasoline_baseline.json"), overwrite = true)
                count++
            }
            modelosDir().listFiles { f -> f.isFile && f.name.endsWith(".json") }?.forEach { mFile ->
                mFile.copyTo(File(targetDir, "modelo_${mFile.name}"), overwrite = true)
                count++
            }
            JSONObject()
                .put("ok", true)
                .put("path", targetDir.absolutePath)
                .put("sessionId", sessionDir.name)
                .put("filesCopied", count)
        } catch (e: Exception) {
            JSONObject()
                .put("ok", false)
                .put("error", "Falha ao copiar pacote para omegas_inbox: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    @Synchronized
    fun exportEquivalencePatch(patchJson: JSONObject, patchMarkdown: String, stamp: String): JSONObject {
        val mdName = "patch_equivalencia_${stamp}.md"
        val jsonName = "patch_equivalencia_${stamp}.json"
        val dir = patchesDir()
        val mdFile = File(dir, mdName)
        val jsonFile = File(dir, jsonName)
        return try {
            mdFile.writeText(patchMarkdown, Charsets.UTF_8)
            jsonFile.writeText(patchJson.toString(2), Charsets.UTF_8)
            if (mediaStoreMode) {
                publishTextToMediaStore("Download/Omegas/patches", mdName, patchMarkdown, append = false)
                publishTextToMediaStore("Download/Omegas/patches", jsonName, patchJson.toString(2), append = false)
            }
            JSONObject()
                .put("ok", true)
                .put("mdPath", mdFile.absolutePath)
                .put("jsonPath", jsonFile.absolutePath)
                .put("mdName", mdName)
                .put("jsonName", jsonName)
        } catch (e: Exception) {
            JSONObject().put("ok", false).put("error", e.message ?: "Falha ao exportar patch")
        }
    }

    private fun publishSessionToMediaStore(sessionId: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val dir = activeSessionDir ?: return
        val relDir = "Download/Omegas/$sessionId"

        // Arquivos incrementais: anexa somente o trecho novo em modo "wa" sem jamais criar cópias "(1)"
        listOf("telemetria.csv", "events.jsonl").forEach { name ->
            val file = File(dir, name)
            if (!file.isFile) return@forEach
            val key = "$relDir|$name"
            val len = file.length()
            val sent = mediaStoreFlushedBytes[key] ?: 0L
            if (len <= sent) return@forEach
            runCatching {
                val bytes = java.io.RandomAccessFile(file, "r").use { raf ->
                    raf.seek(sent)
                    val buf = ByteArray((len - sent).toInt())
                    raf.readFully(buf)
                    buf
                }
                if (publishBytesToMediaStore(relDir, name, bytes, append = sent > 0L)) {
                    mediaStoreFlushedBytes[key] = len
                }
            }
        }

        // Snapshots: sobrescreve sempre o mesmo item existente em modo "wt"
        listOf("regimes.json", "drivers.json", "session_summary.json").forEach { name ->
            val file = File(dir, name)
            if (file.isFile) {
                runCatching {
                    publishTextToMediaStore(relDir, name, file.readText(Charsets.UTF_8), append = false)
                }
            }
        }
    }

    private fun publishTextToMediaStore(relativeDir: String, displayName: String, content: String, append: Boolean): Boolean =
        publishBytesToMediaStore(relativeDir, displayName, content.toByteArray(Charsets.UTF_8), append)

    private fun publishBytesToMediaStore(relativeDir: String, displayName: String, content: ByteArray, append: Boolean): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val resolver = context.contentResolver
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val relWithSlash = if (relativeDir.endsWith("/")) relativeDir else "$relativeDir/"
        val cacheKey = "$relWithSlash|$displayName"
        val (mimeType, openMode) = mediaStoreSpec(displayName, append)

        var uri = mediaStoreUris[cacheKey]
        if (uri == null) {
            val selection = "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.DISPLAY_NAME}=?"
            resolver.query(collection, arrayOf(MediaStore.MediaColumns._ID), selection, arrayOf(relWithSlash, displayName), null)?.use { c ->
                if (c.moveToFirst()) {
                    uri = Uri.withAppendedPath(collection, c.getLong(0).toString())
                }
            }
            if (uri == null) {
                uri = resolver.insert(
                    collection,
                    ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                        put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                        put(MediaStore.MediaColumns.RELATIVE_PATH, relWithSlash)
                    },
                )
            }
            if (uri != null) mediaStoreUris[cacheKey] = uri!!
        }
        val targetUri = uri ?: return false
        return try {
            resolver.openOutputStream(targetUri, openMode)?.use { out ->
                out.write(content)
                out.flush()
            }
            true
        } catch (_: Exception) {
            mediaStoreUris.remove(cacheKey)
            false
        }
    }

    private fun csvStr(v: String): String {
        if (v.isEmpty()) return ""
        return if (v.contains(',') || v.contains('"') || v.contains('\n')) {
            "\"" + v.replace("\"", "\"\"") + "\""
        } else v
    }

    private fun fmt(v: Double, dec: Int): String =
        if (v.isFinite()) "%.${dec}f".format(java.util.Locale.US, v) else ""

    private fun fmtOpt(v: Double?, dec: Int): String =
        if (v != null && v.isFinite()) "%.${dec}f".format(java.util.Locale.US, v) else ""
}
