#!/usr/bin/env python3
"""Analisa arquivos live-*.ndjson offline. MP48 fornece a referência da troca."""
import argparse
from bisect import bisect_left, bisect_right
from collections import Counter, defaultdict
from itertools import pairwise
import json
from math import ceil, sqrt
from pathlib import Path
from statistics import mean, median, pstdev

WINDOW = 5
MIN_RPM = 600
OBD = {
    "rpm": "rpm", "mapKpa": "kPa", "speedKmh": "km/h", "loadPct": "p.p.",
    "timingDeg": "graus", "stftB1": "p.p.", "ltftB1": "p.p.",
    "o2B1S1V": "V", "tpsPct": "p.p.", "pedalDPct": "p.p.",
}
# Pisos para impedir que um PID quase constante domine a pontuação.
FLOORS = {"stftB1": 0.78125, "timingDeg": 0.5, "o2B1S1V": 0.005}


def word(frame, index, signed=False):
    return int.from_bytes(frame[index:index + 2], "little", signed=signed)


def state(frame):
    if word(frame, 0) < MIN_RPM or frame[11] & 0x0C:
        return None
    return "GNV" if frame[11] & 0x10 else "gasolina"


def read_capture(path, counts):
    frames, signals = [], defaultdict(list)
    with path.open() as source:
        for line in source:
            try:
                event = json.loads(line)
                data = event["d"]
                if event["k"] == "mp48":
                    frame = bytes.fromhex(data["hex"])
                    if len(frame) != 34:
                        counts["quadros_fora_de_34_bytes"] += 1
                        continue
                    frames.append((data["monoNs"] / 1e9, frame))
                elif event["k"] == "obd" and data.get("name") in OBD:
                    if "midNs" not in data or not isinstance(data.get("value"), (int, float)):
                        counts["respostas_OBD_sem_midNs_ou_valor"] += 1
                        continue
                    signals[data["name"]].append((data["midNs"] / 1e9, data["value"]))
            except (ValueError, KeyError, TypeError):
                counts["linhas_invalidas"] += 1
    frames.sort()
    for samples in signals.values():
        samples.sort()
    return frames, signals


def summarize(values):
    if not values:
        return {"n": 0, "mediana": None, "min": None, "max": None}
    return {"n": len(values), "mediana": median(values), "min": min(values), "max": max(values)}


def compare(before, after, min_samples=1):
    summary = {"antes": summarize(before), "depois": summarize(after), "delta_mediana": None}
    if min(len(before), len(after)) >= min_samples:
        summary["delta_mediana"] = median(after) - median(before)
    return summary


def obd_window(signals, t):
    result = {}
    for signal in OBD:
        samples = signals.get(signal, [])
        start = bisect_left(samples, (t - WINDOW, -float("inf")))
        middle = bisect_left(samples, (t, -float("inf")))
        end = bisect_right(samples, (t + WINDOW, float("inf")))
        before, after = samples[start:middle], samples[middle:end]
        summary = compare([v for _, v in before], [v for _, v in after], min_samples=2)
        summary["amostras"] = [[round(ts - t, 6), value] for ts, value in before + after]
        summary["unidade_delta"] = OBD[signal]
        result[signal] = summary
    return result


def mp_window(frames, times, t):
    lo, mid, hi = bisect_left(times, t - WINDOW), bisect_left(times, t), bisect_right(times, t + WINDOW)
    return frames[lo:mid], frames[mid:hi]


def mp_statistics(before, after):
    decoders = {
        "rpm_b0_1": lambda b: word(b, 0),
        "pulso_gas_ms_b6_7": lambda b: word(b, 6) * 0.00256,
        "pedido_gasolina_ms_b8_9": lambda b: word(b, 8) * 0.00256,
        "estado_b11": lambda b: b[11],
        "agua_raw_b12": lambda b: b[12],
        "map_mbar_b17_18": lambda b: word(b, 17, signed=True),
        "tensao_V_b19": lambda b: b[19] / 16 if b[19] else None,
        "pulso_gas_banco_2_contagens_b24_25": lambda b: word(b, 24),
        "delta_rpm_b30_31": lambda b: word(b, 30, signed=True),
    }
    decoded = {}
    for name, decode in decoders.items():
        decoded[name] = compare(
            [v for _, b in before if (v := decode(b)) is not None],
            [v for _, b in after if (v := decode(b)) is not None],
        )
    raw = {}
    for i in range(34):
        pre, post = [b[i] for _, b in before], [b[i] for _, b in after]
        result = compare(pre, post)
        spread = pstdev(pre + post)
        result["efeito_media_absoluta_por_dp_combinado"] = abs(mean(post) - mean(pre)) / spread if spread else None
        raw[str(i)] = result
    return decoded, raw


def clean_events(frames, times, signals, source):
    states = [state(b) for _, b in frames]
    events = []
    for i in range(12, len(frames) - 11):
        t, frame = frames[i]
        if not (frame[11] ^ frames[i - 1][1][11]) & 0x10:
            continue
        pre, post = states[i - 12:i - 2], states[i + 2:i + 12]
        if None in pre + post or len(set(pre)) != 1 or len(set(post)) != 1 or pre[0] == post[0]:
            continue
        if times[i + 11] - times[i - 12] >= 8:
            continue
        before, after = mp_window(frames, times, t)
        reasons = []
        if times[0] > t - WINDOW or times[-1] < t + WINDOW or not before or not after:
            reasons.append("janela incompleta")
        if any(state(b) != s for side, s in ((before, pre[0]), (after, post[0])) for _, b in side):
            reasons.append("corte, transição, rotação baixa ou combustível divergente na janela")
        gaps = [b[0] - a[0] for a, b in pairwise(before + after)]
        if max(gaps, default=0) > 0.9:
            reasons.append("lacuna MP48 > 0,9 s")
        obd = obd_window(signals, t)
        event = {
            "arquivo": source, "mono_s_primeiro_quadro": round(t, 6),
            "intervalo_mono_s_da_troca": [round(times[i - 1], 6), round(t, 6)],
            "direcao": f"{pre[0]} → {post[0]}", "janela_mp48_limpa": not reasons,
            "motivos_exclusao": reasons, "n_mp48_antes_depois": [len(before), len(after)],
            "lacuna_maxima_mp48_s": round(max(gaps, default=0), 6),
            "byte12_no_primeiro_quadro": frame[12], "obd": obd,
        }
        if before and after:
            event["mp48"], event["bytes_0_a_33"] = mp_statistics(before, after)
        events.append(event)
    return events


def control_windows(frames, times, signals, excluded):
    if not times:
        return []
    # Janelas disjuntas de 10 s, com folga de 2 s, desde o primeiro quadro.
    result = []
    for step in range(int((times[-1] - times[0] - 10) / 12) + 1):
        t = times[0] + WINDOW + 12 * step
        if t + WINDOW > times[-1] or any(abs(t - event) <= 10 for event in excluded):
            continue
        before, after = mp_window(frames, times, t)
        if not before or not after:
            continue
        states = {state(b) for _, b in before + after}
        if None in states or len(states) != 1:
            continue
        if max(b[0] - a[0] for a, b in pairwise(before + after)) > 0.9:
            continue
        values = obd_window(signals, t)
        result.append({
            "mono_s": round(t, 6), "estado": states.pop(),
            "sinais": {name: values[name]["delta_mediana"] for name in FLOORS},
        })
    return result


def quantile(values, q):
    return sorted(values)[ceil(q * len(values)) - 1]


def score(values, scales):
    if any(values[name] is None for name in FLOORS):
        return None
    return sorted(abs(values[name]) / scales[name] for name in FLOORS)[1]


def wilson(successes, total):
    if not total:
        return None
    z = 1.96
    p = successes / total
    center = p + z * z / (2 * total)
    margin = z * sqrt(p * (1 - p) / total + z * z / (4 * total * total))
    denom = 1 + z * z / total
    return [max(0, (center - margin) / denom), min(1, (center + margin) / denom)]


def evaluate(events, controls):
    folds = []
    for source, own in controls.items():
        if not own and not any(event["arquivo"] == source for event in events):
            continue
        train = [c["sinais"] for path, examples in controls.items() if path != source
                 for c in examples if all(v is not None for v in c["sinais"].values())]
        if not train:
            continue
        scales = {name: max(floor, quantile([abs(row[name]) for row in train], 0.75))
                  for name, floor in FLOORS.items()}
        threshold = quantile([score(values, scales) for values in train], 0.95)
        held_out = [s for c in own if (s := score(c["sinais"], scales)) is not None]
        folds.append({
            "arquivo_teste": source, "n_controles_treino": len(train), "escala_delta_p75": scales,
            "limiar_p95": threshold, "n_controles_teste": len(held_out),
            "falsos_alertas": sum(s > threshold for s in held_out),
        })
        for event in events:
            if event["arquivo"] == source:
                value = score({k: event["obd"][k]["delta_mediana"] for k in FLOORS}, scales)
                event["avaliacao_obd"] = {
                    "pontuacao": value, "limiar": threshold,
                    "disparou": value > threshold if value is not None else None,
                }
    return folds


def tally(rows):
    predictions = [r["avaliacao_obd"]["disparou"] for r in rows if r.get("avaliacao_obd")
                   and r["avaliacao_obd"]["disparou"] is not None]
    hits, n = sum(predictions), len(predictions)
    return {"alertas": hits, "n_com_cobertura": n, "n_eventos": len(rows), "IC95_Wilson_exploratorio": wilson(hits, n)}


def run(evidence):
    events, controls, counts = [], {}, Counter()
    paths = sorted((evidence / "02-DADOS-AO-VIVO-MP48-OBD").glob("live-*.ndjson"))
    if not paths:
        raise FileNotFoundError("Nenhum live-*.ndjson no diretório de evidências.")
    for path in paths:
        frames, signals = read_capture(path, counts)
        times = [t for t, _ in frames]
        found = clean_events(frames, times, signals, path.name)
        events.extend(found)
        controls[path.name] = control_windows(frames, times, signals, [e["mono_s_primeiro_quadro"] for e in found])
    clean = [e for e in events if e["janela_mp48_limpa"]]
    folds = evaluate(events, controls)
    false, n = sum(f["falsos_alertas"] for f in folds), sum(f["n_controles_teste"] for f in folds)
    gas_windows, petrol_windows = [], []
    for event in clean:
        pulse = event["mp48"]["pulso_gas_ms_b6_7"]
        gas_side, petrol_side = ("antes", "depois") if event["direcao"].startswith("GNV") else ("depois", "antes")
        gas_windows.append(pulse[gas_side]["mediana"])
        petrol_windows.append(pulse[petrol_side]["mediana"])
    return {
        "pulso_MP48_bytes_6_7": {
            "medianas_por_troca_GNV_ms": summarize(gas_windows),
            "medianas_por_troca_gasolina_ms": summarize(petrol_windows),
            "n_separadas_por_pulso_positivo": sum(g > 0 and p == 0 for g, p in zip(gas_windows, petrol_windows)),
            "observacao": "Byte 11 fornece a referência. Bytes 6–7 corroboram a troca no mesmo quadro.",
        },
        "nivel_de_prova": {"efeitos_observados": "MEDIDO", "detector_somente_OBD": "ABERTO"},
        "n_arquivos": len(paths), "janela_s": [-WINDOW, WINDOW], "contagens_de_ingestao": dict(counts),
        "metodo": {
            "referencia_MP48": "Primeiro quadro que muda 0x10 do byte 11; corte 0x04, transição 0x08 e RPM < 600 excluídos.",
            "regra_curta": "10 quadros no combustível de origem i−12..i−3 e 10 no destino i+2..i+11, em <8 s.",
            "regra_janela": "±5 s completos no mesmo arquivo, lados puros e lacuna MP48 ≤0,9 s. Requisito adicional para reproduzir a composição 3+1 citada no estudo.",
            "OBD": "midNs, mediana antes/depois, mínimo de 2 respostas reais por metade e por PID, sem interpolação.",
            "avaliacao_exploratoria": "Arquivo inteiro retido. Normalização p75 dos |deltas| em janelas sem troca dos demais arquivos, com piso. Pontuação = segundo maior |delta| normalizado entre STFT, avanço e O₂; dispara acima do p95 do treino.",
            "controles": "Grade de 12 s, janela de 10 s de combustível estável e distância >10 s de cada candidato. Taxa por janela dirigida, com dependência serial; não estima falsos alertas/h em uso contínuo.",
        },
        "n_candidatos_regra_curta": len(events), "n_trocas_limpas": len(clean),
        "distribuicao_trocas_limpas": dict(Counter(e["direcao"] for e in clean)),
        "resultado_OBD_trocas_limpas": tally(clean),
        "resultado_OBD_trocas_limpas_por_direcao": {d: tally([e for e in clean if e["direcao"] == d])
                                                  for d in sorted({e["direcao"] for e in clean})},
        "resultado_OBD_todos_os_candidatos": tally(events),
        "resultado_controles": {"falsos_alertas": false, "n_janelas_com_cobertura": n,
                                "IC95_Wilson_exploratorio": wilson(false, n), "dobras": folds},
        "criterios_prospectivos": {
            "piloto": "10 trocas comandadas pelo dono em marcha lenta, 5 por direção, com MP48 e OBD no mesmo relógio e ≥20 s entre trocas. Marcar horário, direção e interferências. Pilotar a coleta e congelar o detector antes do teste final.",
            "teste": "Usar arquivos de sessões novas, nunca usados para escolher sinais, escalas ou limiar. Testar marcha lenta e condução normal, incluindo períodos sem troca, aceleração, desaceleração, corte e partida.",
            "regra_de_avaliacao": "Varrer só OBD, com centro a cada 1 s e latência de 5 s para obter a janela posterior. Agrupar centros consecutivos disparados em um alerta pelo maior escore. Associar alertas a trocas MP48 um a um, em ±2 s do centro. Alertas restantes são falsos.",
            "aceite": "≥20 trocas de teste por direção em ao menos 3 sessões, ≥80% detectadas em cada direção contando ausência como falha, IC95 de Wilson com limite inferior ≥60% por direção, cobertura OBD ≥90%, e ≤1 falso alerta/h em ≥3 h sem troca. Relatar latência e IC95 por direção.",
            "estado": "ABERTO: avaliação histórica usa centros fornecidos pela MP48; varredura contínua e coleta prospectiva pendentes.",
        },
        "candidatos": events,
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("evidencias", type=Path)
    parser.add_argument("--saida", type=Path, help="caminho do JSON; padrão: stdout")
    args = parser.parse_args()
    content = json.dumps(run(args.evidencias), ensure_ascii=False, indent=2, allow_nan=False) + "\n"
    if args.saida:
        args.saida.write_text(content, encoding="utf-8")
    else:
        print(content, end="")


if __name__ == "__main__":
    main()
