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
- `/storage/emulated/0/Download/Omegas/modelos/` — estados persistidos dos modelos online (RLS + holdout + Page-Hinkley, Welford de gasolina, gerador de equivalência, regimes de correlação cruzada).
- `/storage/emulated/0/Download/Omegas/patches/` — patches de equivalência exportados (`patch_equivalencia_<data>.md` e `.json`).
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
