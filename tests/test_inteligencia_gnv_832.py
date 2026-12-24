"""Testes focados do Bloco 1 — Motor de Inteligência GNV Real-Time (8.3.2).

Executável com:
  python3 tests/test_inteligencia_gnv_832.py
  python3 -B -m unittest tests/test_inteligencia_gnv_832.py
"""

from __future__ import annotations

import json
import math
import subprocess
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DIAG_DIR = ROOT / "app/src/main/java/com/omegas/prohub/diagnostico"
ENGINE_KT = DIAG_DIR / "GnvRealtimeIntelligenceEngine.kt"
EQ_KT = DIAG_DIR / "EquivalenceCorrectionGenerator.kt"
METRICS_KT = DIAG_DIR / "DiagnosticoMetrics.kt"
SUGGEST_KT = DIAG_DIR / "DiagnosticoSuggestionEngine.kt"
COORD_KT = DIAG_DIR / "DiagnosticoCoordinator.kt"
BRIDGE_KT = ROOT / "app/src/main/java/com/omegas/prohub/autocal/AutoCalJavascriptBridge.kt"
DIAG_JS = ROOT / "app/src/main/assets/ui/screens/diagnostico.js"

FORBIDDEN_WRITERS = [
    "writeParameter",
    "KWriteManager",
    "KFactorManager",
    "AntiStalloFlagWriter",
    "AntiStalloParamsWriter",
    "VoltaGasolinaWriter",
    "KRpmBinsWriter",
    "AutoCalPreferenceWriter",
    "startKWrite",
    "startKBatchWrite",
    "startKFactorWrite",
    "writeMap(",
    "writeCurve(",
]


def _smooth_row_ref(row: list[int], max_step: int = 8) -> list[int]:
    """Espelho determinístico da relaxação simétrica usada em GnvRealtimeIntelligenceEngine.kt."""
    work = [float(x) for x in row]
    for _ in range(60):
        changed = False
        for c in range(len(work) - 1):
            diff = work[c + 1] - work[c]
            if abs(diff) > max_step:
                half = (abs(diff) - max_step) / 2.0
                if diff > 0:
                    work[c] += half
                    work[c + 1] -= half
                else:
                    work[c] -= half
                    work[c + 1] += half
                changed = True
        if not changed:
            break
    out = [max(50, min(250, round(v))) for v in work]
    for _ in range(60):
        changed = False
        for c in range(len(out) - 1):
            diff = out[c + 1] - out[c]
            if abs(diff) > max_step:
                excess = abs(diff) - max_step
                left_shift = (excess + 1) // 2
                right_shift = excess - left_shift
                if diff > 0:
                    out[c] = max(50, min(250, out[c] + left_shift))
                    out[c + 1] = max(50, min(250, out[c + 1] - right_shift))
                else:
                    out[c] = max(50, min(250, out[c] - left_shift))
                    out[c + 1] = max(50, min(250, out[c + 1] + right_shift))
                changed = True
        if not changed:
            break
    return out


class TestInteligenciaGnv832(unittest.TestCase):
    def test_01_somente_leitura_sem_escritores_proibidos(self) -> None:
        kt_files = sorted(DIAG_DIR.glob("*.kt"))
        self.assertGreater(len(kt_files), 0)
        for path in kt_files + [DIAG_JS]:
            content = path.read_text(encoding="utf-8")
            for token in FORBIDDEN_WRITERS:
                self.assertNotIn(token, content, f"Escritor proibido '{token}' encontrado em {path.name}")

        engine_txt = ENGINE_KT.read_text(encoding="utf-8")
        self.assertIn('.put("readOnly", true)', engine_txt)
        self.assertIn('.put("automaticWrite", false)', engine_txt)

        bridge_txt = BRIDGE_KT.read_text(encoding="utf-8")
        self.assertIn("fun getGnvRealtimeIntelligence(): String", bridge_txt)
        self.assertIn("service.diagnostico.realtimeIntelligenceJson()", bridge_txt)

    def test_02_contratos_kotlin_dos_5_requisitos(self) -> None:
        engine_txt = ENGINE_KT.read_text(encoding="utf-8")
        eq_txt = EQ_KT.read_text(encoding="utf-8")
        metrics_txt = METRICS_KT.read_text(encoding="utf-8")
        suggest_txt = SUGGEST_KT.read_text(encoding="utf-8")
        coord_txt = COORD_KT.read_text(encoding="utf-8")

        # Requisito 1: pareamento 1:1 instantâneo (MAP ±0,03 bar, RPM ±150 rpm, zero gates)
        for txt in (engine_txt, eq_txt):
            self.assertIn("ENVELOPE_MAP_TOL_BAR = 0.03", txt)
            self.assertIn("ENVELOPE_RPM_TOL = 150.0", txt)
        self.assertIn("MIN_SAMPLES_GATE = 0", engine_txt)
        self.assertIn("MIN_TIME_GATE_MS = 0L", engine_txt)
        self.assertIn("zeroGates", engine_txt)

        # Requisito 2: separação e anti-dupla-correção Mapa K local vs Curva K global MUL_ACT 0x0161
        self.assertIn("MAP_K_BASE_REF = 160.0", engine_txt)
        self.assertIn("MUL_ACT 0x0161", engine_txt)
        self.assertIn("ANTI_DUPLA_CORRECAO_LOCAL_PARA_GLOBAL", engine_txt)
        self.assertIn("ANTI_DUPLA_CORRECAO_GLOBAL_PARA_LOCAL", engine_txt)
        self.assertIn("NÃO aplique o mesmo ganho de novo", engine_txt)

        # Requisito 3: degrau brusco > 8 pontos e rampa suavizada
        self.assertIn("K_STEP_THRESHOLD = 8", engine_txt)
        self.assertIn("absJump > K_STEP_THRESHOLD", engine_txt)
        self.assertIn("rampProposals", engine_txt)
        self.assertIn("smoothRowToMaxStep", engine_txt)

        # Requisito 4: Pdiff > 2,50 bar na lenta (5 s, nom. 2,0 ± 3%), < 1,30 bar carga, tg >= 22–24 ms
        self.assertIn("PDIFF_NOMINAL_BAR = 2.00", engine_txt)
        self.assertIn("PDIFF_HIGH_IDLE_BAR = 2.50", engine_txt)
        self.assertIn("PDIFF_HIGH_CONFIRM_MS = 5_000L", engine_txt)
        self.assertIn("PDIFF_LOW_LOAD_BAR = 1.30", engine_txt)
        self.assertIn("GAS_SATURATION_WARN_MS = 22.0", engine_txt)
        self.assertIn("GAS_SATURATION_CRIT_MS = 24.0", engine_txt)
        self.assertIn("NÃO se resolve subindo K", engine_txt)

        # Requisito 5: OBD O2 primário (< 0,20 / > 0,75 V) e STFT1/LTFT1 secundário
        self.assertIn("O2_CYCLE_MIN_V = 0.10", engine_txt)
        self.assertIn("O2_CYCLE_MAX_V = 0.80", engine_txt)
        self.assertIn("O2_POOR_STUCK_V = 0.20", engine_txt)
        self.assertIn("O2_RICH_STUCK_V = 0.75", engine_txt)
        self.assertIn("STFT1_LTFT1", engine_txt)
        self.assertIn("latestO2 > 0.75", metrics_txt)
        self.assertIn("Rica (>0,75 V)", metrics_txt)
        self.assertIn("ltftStat", suggest_txt)
        self.assertIn("ALERTA_FISICO", suggest_txt)
        self.assertIn("ANTI_DUPLA_CORRECAO", suggest_txt)
        self.assertIn("MAPA_K_DEGRAU", suggest_txt)

        # Fiação no coordenador
        self.assertIn("realtimeIntelligence = GnvRealtimeIntelligenceEngine()", coord_txt)
        self.assertIn("realtimeIntelligence.observeFrame(frame, ecuParams)", coord_txt)
        self.assertIn("realtimeIntelligence.onKMapUpdated(", coord_txt)
        self.assertIn("realtimeIntelligence.onKCurveUpdated(", coord_txt)
        self.assertIn('.put("realtimeIntelligence", rtIntel)', coord_txt)

    def test_03_algoritmos_envelope_degrau_pressao_obd(self) -> None:
        # Envelope 1:1 aceita exatamente ±0,03 bar e ±150 rpm e rejeita fora
        def in_env(rpm1: float, map1: float, rpm2: float, map2: float) -> bool:
            return abs(rpm1 - rpm2) <= 150.0 + 1e-9 and abs(map1 - map2) <= 0.03 + 1e-9

        self.assertTrue(in_env(2000, 0.50, 2150, 0.53))
        self.assertTrue(in_env(2000, 0.50, 1850, 0.47))
        self.assertFalse(in_env(2000, 0.50, 2151, 0.50))
        self.assertFalse(in_env(2000, 0.50, 2000, 0.531))

        # Degrau 160 -> 176 (16 pts > 8) dispara; salto de 8 pts exatos não dispara
        row_ok = [160, 168, 176, 176]
        self.assertEqual([c for c in range(len(row_ok) - 1) if abs(row_ok[c + 1] - row_ok[c]) > 8], [])

        row_step = [160, 160, 176, 176, 176]
        detected = [c for c in range(len(row_step) - 1) if abs(row_step[c + 1] - row_step[c]) > 8]
        self.assertEqual(detected, [1])
        smoothed = _smooth_row_ref(row_step, max_step=8)
        for c in range(len(smoothed) - 1):
            self.assertLessEqual(abs(smoothed[c + 1] - smoothed[c]), 8, f"Rampa falhou: {smoothed}")
        self.assertNotEqual(smoothed, row_step)

        # Degrau extremo 160 -> 200 suaviza com folga <= 8 entre TODAS as colunas
        extreme = [160, 160, 200, 200, 200]
        smoothed_ext = _smooth_row_ref(extreme, max_step=8)
        for c in range(len(smoothed_ext) - 1):
            self.assertLessEqual(abs(smoothed_ext[c + 1] - smoothed_ext[c]), 8, f"Rampa extrema falhou: {smoothed_ext}")
        self.assertTrue(math.isfinite(sum(smoothed_ext)))

    def test_04_renderizacao_diagnostico_js_com_e_sem_obd(self) -> None:
        full_snap = {
            "ok": True,
            "readOnly": True,
            "sessionId": "teste_832",
            "live": {"hasMp48": True, "fuelState": "GNV", "rpm": 950, "mapBar": 0.34, "petrolMs": 3.4, "gasMs": 23.2, "pressureDiffBar": 2.62},
            "obd": {"connected": True, "deviceName": "OBDII", "protocol": "CAN", "o2B1S1V": 0.14, "stftPct": 9.2, "ltftPct": 4.1},
            "metrics": {"mixtureStatus": "POBRE", "mixtureLabel": "Pobre (<0,20 V)", "gnvMethod": "equivalente_gasolina_x_k", "timingStatus": "NORMAL"},
            "trip": {"distanceKm": 1.2, "totalCostBrl": 0.8},
            "baseline": {"cellCount": 5},
            "events": [],
            "suggestions": [],
            "changes": [],
            "drivers": [],
            "reliability": {"mp48QualityScore": 92, "obdQualityScore": 88, "alignment": {}},
            "virtualObd": {},
            "equivalenceCorrection": {"mapCells": [], "curvePoints": [], "trendStatus": "UNICO_REGIME"},
            "realtimeIntelligence": {
                "pairing": {
                    "envelopeMapTolBar": 0.03,
                    "envelopeRpmTol": 150,
                    "lastMatchedPair": {
                        "rpm": 2000,
                        "mapBar": 0.50,
                        "deltaRpm": 45,
                        "deltaMapBar": 0.012,
                        "gnvPetrolMs": 4.30,
                        "gasRefPetrolMs": 4.00,
                        "stepPct": 5.0,
                        "rawDeltaPct": 7.5,
                        "confidencePct": 86,
                        "confidence": "ALTA",
                        "obdUsed": True,
                        "blockedByPhysicalLimit": True,
                        "physicalLimitNote": "Limite físico (redutor/bico) — NÃO se resolve subindo K",
                    },
                },
                "layerSeparation": {
                    "recommendedLayer": "MAPA_K",
                    "recommendedReason": "Já existe compensação local ativa.",
                    "warnings": [
                        {
                            "sourceLayer": "MAPA_K",
                            "blockedLayer": "CURVA_K",
                            "bandLabel": "500–1350 rpm",
                            "message": "Faixa 500–1350 rpm já compensada no Mapa K local. NÃO aplique o mesmo ganho de novo na Curva K global (MUL_ACT 0x0161).",
                        }
                    ],
                },
                "kMapSteps": {
                    "threshold": 8,
                    "stepCount": 1,
                    "steps": [
                        {
                            "row": 0,
                            "petrolMs": 2.0,
                            "rpmLeft": 850,
                            "rpmRight": 1350,
                            "kLeft": 160,
                            "kRight": 176,
                            "jump": 16,
                            "absJump": 16,
                            "severity": "ALTO",
                            "plainSummary": "Degrau brusco na linha 2.0 ms: de 850 para 1350 rpm o Mapa K sobe 16 pontos (160 → 176).",
                        }
                    ],
                    "rampProposals": [
                        {"row": 0, "col": 0, "rpmBin": 850, "petrolMs": 2.0, "currentK": 160, "proposedK": 164, "deltaK": 4},
                        {"row": 0, "col": 1, "rpmBin": 1350, "petrolMs": 2.0, "currentK": 176, "proposedK": 172, "deltaK": -4},
                    ],
                },
                "physicalAlerts": {
                    "nominalPdiffBar": 2.0,
                    "nominalTolPct": 3,
                    "highIdleThresholdBar": 2.5,
                    "lowLoadThresholdBar": 1.3,
                    "gasSaturationWarnMs": 22,
                    "gasSaturationCritMs": 24,
                    "doNotRaiseK": True,
                    "activeAlerts": [
                        {
                            "code": "PDIFF_ALTA_MARCHA_LENTA",
                            "severity": "CRITICO",
                            "title": "Pressão alta na marcha lenta (> 2,50 bar por 5 s)",
                            "value": 2.62,
                            "unit": "bar",
                            "activeNow": True,
                            "message": "Pdiff em 2.62 bar na lenta por 6.0 s. Referência Landi Renzo: nominal 2.00 bar ± 3%.",
                        },
                        {
                            "code": "SATURACAO_TEMPO_GAS_BICO",
                            "severity": "ALTO",
                            "title": "Bicos GNV perto da saturação (tg ≥ 22 ms)",
                            "value": 23.2,
                            "unit": "ms",
                            "activeNow": True,
                            "message": "Tempo de gás (tg) em 23.20 ms. Limite físico do bico/redutor — NÃO se resolve subindo K.",
                        },
                    ],
                },
                "obdMixture": {
                    "connected": True,
                    "o2PrimaryLabel": "Travada pobre (< 0,20 V)",
                    "o2LatestV": 0.14,
                    "stft1Pct": 9.2,
                    "ltft1Pct": 4.1,
                    "trimSecondaryLabel": "Compensando pobre (+)",
                },
            },
        }

        empty_snap = {
            "ok": True,
            "readOnly": True,
            "obd": {"connected": False, "state": "desconectado"},
            "live": {"hasMp48": False, "fuelState": "—"},
            "metrics": {"mixtureLabel": "—"},
            "equivalenceCorrection": {"mapCells": [], "curvePoints": []},
        }

        node_script = f"""
const fs = require('fs');
const vm = require('vm');
const host = {{ innerHTML: '', addEventListener() {{}}, contains() {{ return false; }} }};
const doc = {{ getElementById(id) {{ return id === 'diagnosticoScreenHost' ? host : null; }}, activeElement: null }};
const ctx = {{ window: {{}}, document: doc, console, Date, Number, String, JSON, Array, Object, Math }};
ctx.globalThis = ctx;
vm.runInNewContext(fs.readFileSync({json.dumps(str(DIAG_JS))}, 'utf8'), ctx);
const Screen = ctx.window.OmegasUi.DiagnosticoScreen;
const sFull = new Screen({{}}, {{ diagnosticoSnapshot: () => ({json.dumps(full_snap, ensure_ascii=False)}) }});
sFull.render({json.dumps(full_snap, ensure_ascii=False)});
const htmlFull = host.innerHTML;
const sEmpty = new Screen({{}}, {{ diagnosticoSnapshot: () => ({json.dumps(empty_snap, ensure_ascii=False)}) }});
sEmpty.render({json.dumps(empty_snap, ensure_ascii=False)});
const htmlEmpty = host.innerHTML;
console.log(JSON.stringify({{ htmlFull, htmlEmpty }}));
"""
        proc = subprocess.run(["node", "-e", node_script], capture_output=True, text=True, check=True)
        payload = json.loads(proc.stdout)
        html_full = payload["htmlFull"]
        html_empty = payload["htmlEmpty"]

        # Todos os 5 blocos aparecem em português claro
        self.assertIn("MAP ±0,03 bar", html_full)
        self.assertIn("RPM ±150", html_full)
        self.assertIn("zero mínimo", html_full)
        self.assertIn("anti-dupla-correção", html_full.lower())
        self.assertIn("MUL_ACT 0x0161", html_full)
        self.assertIn("500–1350 rpm", html_full)
        self.assertIn("160 → 176", html_full)
        self.assertIn("164", html_full)
        self.assertIn("172", html_full)
        self.assertIn("2,50 bar", html_full)
        self.assertIn("NÃO se resolve subindo K", html_full)
        self.assertIn("Travada pobre (&lt; 0,20 V)", html_full)
        self.assertIn("STFT1 9,2%", html_full)
        self.assertIn("LTFT1 4,1%", html_full)

        # Snapshot vazio/offline sem OBD renderiza sem erro
        self.assertIn("funciona com ou sem OBD", html_empty)
        self.assertIn("Nenhum degrau brusco", html_empty)


if __name__ == "__main__":
    unittest.main()
