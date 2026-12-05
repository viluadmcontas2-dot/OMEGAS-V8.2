#!/usr/bin/env python3
"""Ajusta contas do Car Scanner a um BRC local. Requer apenas Python 3.10+."""
import argparse
from bisect import bisect_left, bisect_right
from contextlib import redirect_stdout
from io import StringIO
from itertools import product
import json
from math import floor, isfinite, tau
from pathlib import Path
import runpy
from statistics import mean, median
import sys


FUNCOES_KOTLIN = {
    "economizer": (229,),
    "fuelRateLitersPerHour": (230,),
    "instantConsumptionLitersPer100Km": (231,),
    "fuelUsedLiters": (232,),
    "averageSpeedKmh": (233,),
    "averageConsumptionLitersPer100Km": (234, 632, 916, 920),
    "distanceKm": (235,),
    "accelerationMetersPerSecondSquared": (236,),
    "boostBar": (237,),
    "powerKw": (238,),
    "torqueNewtonMeters": (240,),
    "distanceWithBalanceKm": (630, 913, 917),
    "fuelWithBalanceLiters": (631, 914, 918),
    "fuelCost": (633, 634, 915, 919),
    "tenSecondAverageConsumption": (804,),
    "rpmThousands": (900,),
}
FUNCAO_POR_ID = {sid: nome for nome, ids in FUNCOES_KOTLIN.items() for sid in ids}


def carregar(caminho):
    argv = sys.argv
    try:
        sys.argv = ["parse_cs.py", str(caminho)]
        with redirect_stdout(StringIO()):
            return runpy.run_path(str(Path(__file__).with_name("parse_cs.py")))["rec"]
    finally:
        sys.argv = argv


class Serie:
    def __init__(self, pares=()):
        self.pares = sorted(pares)
        self.tempos = [t for t, _ in self.pares]
        self.exato = dict(self.pares)

    def ultimo(self, t, padrao=None):
        i = bisect_right(self.tempos, t) - 1
        return self.pares[i][1] if i >= 0 else padrao

    def integrar(self, metodo="direita"):
        saida = []
        acumulado = 0.0
        for (a, va), (b, vb) in zip(self.pares, self.pares[1:]):
            taxa = {"esquerda": va, "direita": vb, "trapezio": (va + vb) / 2}[metodo]
            acumulado += taxa * (b - a) / 3600
            saida.append((b, acumulado))
        return Serie(saida)


def metricas(pares):
    pares = [(y, x) for y, x in pares if x is not None and isfinite(x)]
    if not pares:
        return dict(R2=None, erro_mediano=None, erro_maximo=None, n=0)
    media = mean(y for y, _ in pares)
    sst = sum((y - media) ** 2 for y, _ in pares)
    erros = [abs(y - x) for y, x in pares]
    return dict(R2=1 - sum(e * e for e in erros) / sst if sst else None,
                erro_mediano=median(erros), erro_maximo=max(erros), n=len(pares))


def ajustar_corte(linhas):
    """Regra de quatro limiares ajustada só no trecho inicial, com F1 para classe rara."""
    def mascara(coluna, teste):
        return sum(1 << i for i, (xs, _) in enumerate(linhas) if teste(xs[coluna]))

    positivos = sum(1 << i for i, (_, corte) in enumerate(linhas) if corte)
    eixos = [
        [(k, mascara(0, lambda x: x <= k)) for k in range(16, 33)],
        [(k, mascara(1, lambda x: x >= k)) for k in range(1000, 1901, 100)],
        [(k, mascara(2, lambda x: x >= k)) for k in range(0, 36, 5)],
        [(k, mascara(3, lambda x: x <= k)) for k in range(13, 21)],
    ]

    def nota(combinacao):
        (_, a), (_, b), (_, c), (_, d) = combinacao
        previsto = a & b & c & d
        total = previsto.bit_count() + positivos.bit_count()
        return 2 * (previsto & positivos).bit_count() / total if total else 0

    return tuple(k for k, _ in max(product(*eixos), key=nota))


def razao(numerador, denominador, fator):
    if numerador is None or denominador is None or denominador <= 0:
        return None
    return fator * numerador / denominador


def analisar(registros, arquivo):
    s = {k: Serie(v) for k, v in registros.items()}
    contas = {}
    ultima = max(t for serie in s.values() for t in serie.tempos)
    primeira = min(t for serie in s.values() for t in serie.tempos)
    divisao = primeira + 0.7 * (ultima - primeira)

    def u(k, t, padrao=None):
        return s[k].ultimo(t, padrao)

    def publicar(k, nome, unidade, formula, entradas, coeficientes, nivel, prever,
                 alternativas=(), nota=None, teste=False):
        observado = s[k].pares
        conta = dict(nome=nome, unidade=unidade, formula=formula, entradas=entradas,
                     coeficientes=coeficientes, nivel_de_prova=nivel, funcao_kotlin=FUNCAO_POR_ID[k],
                     **metricas((y, prever(t)) for t, y in observado),
                     alternativas=[dict(formula=f, **metricas((y, p(t)) for t, y in observado))
                                   for f, p in alternativas])
        if teste:
            conta["teste_temporal"] = metricas((y, prever(t)) for t, y in observado if t >= divisao)
        if nota:
            conta["nota"] = nota
        contas[str(k)] = conta

    # O MAP e a velocidade válidos são os últimos emitidos antes do RPM.
    def brutos(t):
        return u(11, t), u(12, t), u(13, t), u(17, t)

    linhas = [(brutos(t), y == 0) for t, y in s[230].pares if t < divisao
              and None not in brutos(t)]
    map_max, rpm_min, vel_min, borb_max = ajustar_corte(linhas)
    limiares = dict(map_max_kpa=map_max, rpm_min=rpm_min, velocidade_min_kmh=vel_min,
                    borboleta_max_pct=borb_max)

    def corte(t):
        mapa, rpm, velocidade, borboleta = brutos(t)
        return (None not in (mapa, rpm, velocidade, borboleta) and mapa <= map_max
                and rpm >= rpm_min and velocidade >= vel_min and borboleta <= borb_max)

    def base(t):
        return u(11, t) * u(12, t) / (u(15, t, 0.0) + 273.15)

    positivos = [(t, y / base(t)) for t, y in s[230].pares if t < divisao and y > 0]
    k_baixo = median(k for t, k in positivos if u(12, t) <= 1000)
    k_alto = median(k for t, k in positivos if u(12, t) > 1000)
    k_unico = median(k for _, k in positivos)

    def vazao(t, cortado):
        if cortado:
            return 0.0
        return base(t) * (k_baixo if u(12, t) <= 1000 else k_alto)

    vazao_bruta = Serie((t, vazao(t, corte(t))) for t in s[12].tempos)
    serie_vazao = Serie((t, vazao(t, u(229, t) == 0)) for t in s[12].tempos)

    # 229 compartilha o timestamp da borboleta. Só pareia RPM antes da próxima borboleta.
    def indice_rpm(t):
        i = bisect_left(s[12].tempos, t)
        j = bisect_right(s[17].tempos, t)
        if i == len(s[12].tempos):
            return None
        tf = s[12].tempos[i]
        return tf if j == len(s[17].tempos) or tf < s[17].tempos[j] else None

    def estado(t, fonte):
        tf = indice_rpm(t)
        v = None if tf is None else fonte(tf)
        return None if v is None else int(v > 0)

    def economizador_bruto(t):
        return int(not corte(t)) if None not in brutos(t) else None

    publicar(229, "Economizador", "estado (0/1/2)",
             "0 se o corte estimado pelos limiares ocorrer; 1 caso contrário",
             [11, 12, 13, 17], limiares, "ABERTO", economizador_bruto,
             [("0 se vazão registrada = 0; 1 caso contrário", lambda t: estado(t, s[230].exato.get)),
              ("mesmos limiares, avaliados na atualização do RPM da mesma rodada",
               lambda t: estado(t, vazao_bruta.exato.get)),
              ("sempre 1", lambda _: 1)],
             "O cabeçalho cita estado do sistema de combustível e posição do acelerador. "
             "Esses sinais não aparecem como séries separadas. O modelo principal usa o último "
             "RPM disponível, deixando a primeira amostra sem par. A alternativa que usa o RPM "
             "da mesma rodada exclui dois pontos em que ele não chegou antes da próxima borboleta. "
             "Foram registrados 100 estados 0 e 3 estados 2. O modelo com vazão registrada "
             "é diagnóstico e não prevê o estado 2.", teste=True)
    matriz = {str(estado_real): {"0": 0, "1": 0, "2": 0, "sem_par": 0} for estado_real in range(3)}
    for t, y in s[229].pares:
        previsto = economizador_bruto(t)
        matriz[str(int(y))]["sem_par" if previsto is None else str(previsto)] += 1
    contas["229"]["matriz_observado_por_previsto"] = matriz
    publicar(230, "Vazão de combustível", "L/h",
             "0 no corte estimado; senão K(rpm) * MAP * RPM / (IAT + 273.15)",
             [11, 12, 13, 15, 17],
             {**limiares, "K_rpm_ate_1000": k_baixo, "K_rpm_acima_de_1000": k_alto,
              "IAT_padrao_C": 0, "limite_rpm": 1000, "cilindrada_L_referencia": 0.999,
              "R_ar_J_kg_K": 287.05, "AFR_exemplo": 14.7, "densidade_exemplo_kg_L": 0.745,
              "VE_exemplo_ate_1000": k_baixo * 287.05 * 14.7 * 0.745 / (30 * 0.999),
              "VE_exemplo_acima_de_1000": k_alto * 287.05 * 14.7 * 0.745 / (30 * 0.999)},
             "ABERTO", vazao_bruta.exato.get,
             [("mesma conta com corte observado (229 = 0)", serie_vazao.exato.get),
              ("K por RPM sem corte", lambda t: vazao(t, False)),
              ("K único, sem corte", lambda t: k_unico * base(t)),
              ("K por RPM, IAT fixa em 55 °C, sem corte",
               lambda t: u(11, t) * u(12, t) / 328.15 * (k_baixo if u(12, t) <= 1000 else k_alto))],
             "A vazão condicional ao estado 229 fecha. A regra de corte a partir dos brutos é "
             "aproximada. K = 30 * cilindrada_L * VE / (R_ar * AFR * densidade_kg_L) para quatro "
             "tempos. O BRC identifica apenas o K combinado; VE, AFR e densidade de exemplo são "
             "uma parametrização. A última IAT é mantida até nova leitura.", teste=True)
    publicar(231, "Consumo instantâneo", "L/100 km", "100 * vazao_Lh / velocidade_kmh",
             [230, 13], {}, "MEDIDO", lambda t: razao(u(230, t), u(13, t), 100),
             [("usando vazão estimada apenas dos sinais brutos",
               lambda t: razao(vazao_bruta.ultimo(t), u(13, t), 100)),
              ("usando vazão ajustada com corte observado",
               lambda t: razao(serie_vazao.ultimo(t), u(13, t), 100))],
             "Na ausência de velocidade positiva, a conta retorna nulo.")

    integrais = {}
    for k, fonte, nome, unidade in [
        (232, 230, "Combustível usado na sessão", "L"),
        (235, 13, "Distância percorrida na sessão", "km"),
    ]:
        direita = s[fonte].integrar()
        integrais[k] = direita
        publicar(k, nome, unidade, "soma(taxa_atual * delta_t_s / 3600)",
                 [fonte, "tempo"], dict(divisor_segundos_por_hora=3600), "INDICIO",
                 direita.exato.get,
                 [(f"integração: {m}", s[fonte].integrar(m).exato.get)
                  for m in ("esquerda", "trapezio")]
                 + ([("integração com estado de corte observado", serie_vazao.integrar().exato.get),
                     ("integração com vazão obtida dos sinais brutos",
                      vazao_bruta.integrar().exato.get)] if k == 232 else []),
                 "Integração à direita quase coincide; os intervalos internos exatos não estão "
                 "na gravação. O acumulado começa em zero na primeira leitura da taxa.")

    inicio = s[13].tempos[0]
    publicar(233, "Velocidade média", "km/h", "3600 * distância_km / tempo_decorrido_s",
             [13, "tempo"], dict(divisor_segundos_por_hora=3600), "MEDIDO",
             lambda t: razao(integrais[235].exato.get(t), t - inicio, 3600),
             [("distância registrada / tempo decorrido", lambda t: razao(u(235, t), t - inicio, 3600)),
              ("média aritmética da velocidade",
               lambda t: mean(v for ti, v in s[13].pares if ti <= t)),
              ("integral da velocidade / tempo em movimento",
               lambda t: razao(integrais[235].exato.get(t),
                               sum(b - a for a, b in zip(s[13].tempos, s[13].tempos[1:])
                                   if b <= t and s[13].exato[b] > 0), 3600))],
             "Conta desde a primeira amostra de velocidade, incluindo intervalos parados.")

    def aceleracao(t, atraso):
        i = bisect_left(s[13].tempos, t)
        if i < atraso or t not in s[13].exato:
            return None
        anterior, v_anterior = s[13].pares[i - atraso]
        return razao(s[13].exato[t] - v_anterior, t - anterior, 1 / 3.6)

    publicar(236, "Aceleração", "m/s²", "(v[i] - v[i-4]) / (3.6 * (t[i] - t[i-4]))",
             [13, "tempo"], dict(intervalos=4, kmh_por_ms=3.6), "MEDIDO",
             lambda t: aceleracao(t, 4),
             [(f"diferença em {i} intervalo(s)", lambda t, i=i: aceleracao(t, i))
              for i in (1, 2, 3, 5)],
             "Valida os instantes emitidos; o padrão das ausências do canal não foi inferido.")

    def boost(t, padrao):
        return (u(11, t) - u(67, t, padrao)) / 100

    publicar(237, "Boost", "bar", "(MAP_kPa - última pressão barométrica_kPa) / 100",
             [11, 67], dict(baro_padrao_kpa=101.325, kpa_por_bar=100), "MEDIDO",
             lambda t: boost(t, 101.325),
             [("baro fixo 101.325 kPa", lambda t: (u(11, t) - 101.325) / 100),
              ("baro fixo 101 kPa", lambda t: (u(11, t) - 101) / 100)],
             "O valor inicial de 101.325 kPa reproduz as duas amostras anteriores à primeira "
             "leitura de baro. As nove leituras de baro são iguais a 101 kPa.")

    def coeficiente(y_id, entrada):
        return median(y / x for t, y in s[y_id].pares if t < divisao and (x := entrada(t)) > 0)

    k_potencia = coeficiente(238, lambda t: u(230, t))
    densidade = 0.74
    pci = 44.0
    eficiencia = k_potencia * 3.6 / (densidade * pci)
    publicar(238, "Potência instantânea", "unidade de potência do BRC (kW assumido)",
             "vazao_Lh * K; em kW, K = densidade_kg_L * PCI_MJ_kg * eficiência / 3.6",
             [230], dict(K=k_potencia, densidade_exemplo_kg_L=densidade, PCI_exemplo_MJ_kg=pci,
                         eficiencia_exemplo=eficiencia),
             "MEDIDO", lambda t: u(230, t) * k_potencia,
             [("química sem eficiência, em kW", lambda t: u(230, t) * densidade * pci / 3.6),
              ("eficiência fixa 30%, em kW", lambda t: u(230, t) * densidade * pci * 0.30 / 3.6),
              ("K com vazão obtida dos sinais brutos", lambda t: vazao_bruta.exato[t] * k_potencia)],
             "A escala do canal é medida. A unidade física e os três parâmetros da "
             "decomposição energética não são identificáveis separadamente no BRC.", teste=True)

    def potencia_por_omega(t):
        return razao(u(238, t), u(12, t) * tau / 60, 1)

    watts_por_unidade = coeficiente(240, potencia_por_omega)
    publicar(240, "Torque instantâneo", "N·m (inferido)",
             "potência_BRC * escala_W_por_unidade / (RPM * 2π / 60)",
             [238, 12], dict(escala_W_por_unidade=watts_por_unidade), "MEDIDO",
             lambda t: potencia_por_omega(t) * watts_por_unidade,
             [("potência BRC em kW", lambda t: potencia_por_omega(t) * 1000),
              ("potência BRC em cv", lambda t: potencia_por_omega(t) * 735.49875),
              ("escala medida com potência obtida dos sinais brutos", lambda t:
               razao(vazao_bruta.exato[t] * k_potencia, u(12, t) * tau / 60, watts_por_unidade))],
             "O fator empírico reproduz o canal. Ambas as conversões físicas testadas dão outra "
             "escala; a origem do fator permanece aberta.", teste=True)

    for k, base_id, nome, unidade in [
        (630, 235, "Distância total", "km"),
        (631, 232, "Combustível total", "L"),
        (913, 235, "Distância de hoje", "km"),
        (914, 232, "Combustível de hoje", "L"),
        (917, 235, "Distância da semana", "km"),
        (918, 232, "Combustível da semana", "L"),
    ]:
        primeiro_t, primeiro_y = s[k].pares[0]
        saldo = round(primeiro_y - u(base_id, primeiro_t), 6)
        publicar(k, nome, unidade, "saldo_anterior + acumulado_da_sessão",
                 [base_id, "saldo anterior"], dict(saldo_anterior_estimado=saldo), "INDICIO",
                 lambda t: saldo + u(base_id, t),
                 [("saldo + integral reconstruída",
                   lambda t: saldo + integrais[base_id].exato[t]),
                  ("só o valor da sessão", lambda t: u(base_id, t))],
                 "Saldo inferido do primeiro par observado. A série deixa resíduos de "
                 "quantização/timing na ordem de microunidades. Não houve virada de período.")

    for k, f, d, nome in [
        (234, 232, 235, "Consumo médio da sessão"),
        (632, 631, 630, "Consumo médio total"),
        (916, 914, 913, "Consumo médio de hoje"),
        (920, 918, 917, "Consumo médio da semana"),
    ]:
        alternativas = [("inverso em km/L", lambda t: razao(u(d, t), u(f, t), 1))]
        if k == 234:
            integral_bruta = vazao_bruta.integrar()
            alternativas.append(("integrais dos sinais brutos", lambda t:
                razao(integral_bruta.ultimo(t), integrais[235].ultimo(t), 100)))
        publicar(k, nome, "L/100 km", "100 * combustível_acumulado_L / distância_acumulada_km",
                 [f, d], {}, "MEDIDO", lambda t: razao(u(f, t), u(d, t), 100), alternativas)

    preco = coeficiente(633, lambda t: u(232, t))
    for k, f, nome in [
        (633, 232, "Custo da sessão"),
        (634, 631, "Custo total"),
        (915, 914, "Custo de hoje"),
        (919, 918, "Custo da semana"),
    ]:
        publicar(k, nome, "unidade monetária", "preço_por_L * combustível_acumulado_L",
                 [f, "preço por litro"], dict(preco_por_L=preco), "MEDIDO",
                 lambda t: preco * u(f, t), [("preço unitário = 1", lambda t: u(f, t))],
                 "A moeda não é identificada no BRC.")

    def janela(t):
        serie = s[234]
        ini = bisect_left(serie.tempos, t - 10)
        fim = bisect_right(serie.tempos, t)
        return mean(v for _, v in serie.pares[ini:fim])

    publicar(804, "Consumo médio de combustível de 10 s", "L/100 km",
             "média aritmética de 234 com timestamps em [t-10, t]",
             [234, "tempo"], dict(janela_s=10), "MEDIDO", janela,
             [("razão dos deltas de litros e km em 10 s", lambda t:
               razao(u(232, t) - u(232, t - 10, 0),
                     u(235, t) - u(235, t - 10, 0), 100)),
              ("consumo médio da sessão sem janela", lambda t: u(234, t))],
             "Os pontos da janela têm pesos iguais, mesmo com intervalos irregulares.")

    publicar(900, "RPM em milhares", "mil rpm", "arredondar_par(RPM / 100) / 10",
             [12], dict(casas_decimais=1, empate="par"), "MEDIDO",
             lambda t: round(u(12, t) / 100) / 10,
             [("RPM / 1000 sem arredondar", lambda t: u(12, t) / 1000),
              ("arredondar empates para cima", lambda t: floor(u(12, t) / 100 + 0.5) / 10)])

    return {
        "gravacao": Path(arquivo).name,
        "primeiro_timestamp_s": primeira,
        "ultimo_timestamp_s": ultima,
        "duracao_amostrada_s": ultima - primeira,
        "inicio_teste_temporal_s": divisao,
        "metodo": "O R² usa a média observada no conjunto avaliado como referência. Erros "
                  "absolutos na unidade do canal. n conta pares válidos; um R² indefinido é null. "
                  "As alternativas podem ter cobertura diferente. Variáveis derivadas são "
                  "validadas por etapa com entradas observadas; alternativas de cascata mostram "
                  "o efeito da vazão inferida. O ajuste de vazão, limiares, potência, torque e preço "
                  "usa os primeiros 70% do tempo. MEDIDO indica reprodução numérica nesta "
                  "gravação; INDICIO indica aproximação ou estado histórico não observado; "
                  "ABERTO indica regra incompleta a partir dos sinais brutos.",
        "contas": dict(sorted(contas.items(), key=lambda par: int(par[0]))),
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("brc", nargs="?", type=Path, default=Path("ultima_sessao.brc"))
    parser.add_argument("-o", "--saida", type=Path, default=Path("CALCULOS-CAR-SCANNER.json"))
    args = parser.parse_args()
    if args.saida.resolve() == args.brc.resolve():
        parser.error("a saída deve ser diferente da gravação de entrada")
    resultado = analisar(carregar(args.brc), args.brc)
    args.saida.write_text(json.dumps(resultado, ensure_ascii=False, indent=2,
                                    allow_nan=False) + "\n", encoding="utf-8")
    for sid, conta in resultado["contas"].items():
        r2 = "n/d" if conta["R2"] is None else f"{conta['R2']:.10f}"
        erro = "n/d" if conta["erro_mediano"] is None else f"{conta['erro_mediano']:.6g}"
        print(f"{sid:>3} {conta['nivel_de_prova']:7} R²={r2:>12} "
              f"erro mediano={erro:>11} n={conta['n']:4}  {conta['nome']}")


if __name__ == "__main__":
    main()
