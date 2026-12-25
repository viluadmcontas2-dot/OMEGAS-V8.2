#!/usr/bin/env python3
"""PROVA (META 1): a gasolina deduzida por superfície ln(Tpet)=f(MAP,giros) aprende mais sem errar mais?

Só análise: não fala com a central e não escreve nada no app. Python puro.
Uso: python3 -B tools/sessoes/prova_superficie.py [--por-dia] [--sem-raio]

PROTOCOLO FIXADO ANTES DE VER RESULTADO
- Leitura estável = regra do EquivalenceLedger (3 quadros, <=1,2 s, giros 150, MAP 0,03; a janela zera ao emitir).
  Só GASOLINA, Tpet >= 1 ms, água >= 40 °C (desconhecida ou fria fica de fora).
- Treino nunca inclui a sessão testada. Treino de n leituras = as n PRIMEIRAS de outra sessão (o que o app teria),
  no teto de 8 por célula; cada sessão doadora é um ensaio. "todas" = todas as outras sessões juntas.
- Célula = mediana do treino em +-150 giros e +-0,02 bar, mínimo 2 (regra do ledger).
- Superfície = 6 termos (1, m, r, m², r², mr), ajuste robusto de Huber; só responde dentro da faixa de giros e MAP do
  treino E a até 500 giros e 0,10 bar de alguma leitura de treino.
- Juntas = célula; onde não há célula, superfície.
- Sessão testada: >= 20 leituras. Erro = |previsto/medido - 1|.
- PORTÃO (n=20): em toda sessão testada com >= 30 pontos comuns (célula E superfície), a mediana e o p90 da superfície
  não podem ser piores que os da célula além do ruído (bootstrap por blocos de 20 leituras testadas, 95% de confiança:
  intervalo inteiro acima de zero = piorou); E cobertura média das juntas >= 1,5 x cobertura média da célula.
"""
import collections, datetime, json, math, random, sys, tarfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))
from tools.sessoes import corpus
from tools.sessoes.export_v2 import decodificar_quadro

MIN_WATER_C, NS = 40.0, (10, 20, 40, None)
SEM_RAIO = '--sem-raio' in sys.argv  # diagnóstico (não vale para o portão): área válida = só a faixa do treino
Obs = collections.namedtuple('Obs', 't rpm map tpet water gas since_switch dmap')


def quadros():
    """(sessão, t_ms, combustível, giros, MAP, Tpet, água): corpus + os dois pacotes crus de outro dia."""
    for r in corpus.telemetria():
        yield r['sessao'], r['t_ms'], r['fuel'], r['rpm'], r['map_bar'], r['petrol_ms'], r['water_c']
    for nome in ('madrugada', 'noite'):
        p = ROOT / f'docs/lab/OMEGAS-TECNOLOGIA/02-SESSOES/pacote-{nome}.tar.xz'
        with tarfile.open(p) as tar:
            for line in tar.extractfile(f'bundle-{nome}/raw/mp48.ndjson'):
                d = json.loads(line)['d']
                q = decodificar_quadro(d['hex'])
                yield f'pac-{nome}', d['monoNs'] / 1e6, q['fuel'], q['rpm'], q['map_bar'], q['petrol_ms'], q['water_c']


def leituras(combustivel='GASOLINA'):
    """Leituras estáveis por sessão, em ordem (gasolina: só quente; GNV: como o ledger, sem filtro de água)."""
    out = collections.defaultdict(list)
    janela, atual, anterior, troca, hist = [], None, None, {}, []
    for s, t, fuel, rpm, mp, tpet, water in quadros():
        if s != atual:
            janela, atual, anterior, hist = [], s, None, []
            troca = None
        if fuel != anterior:
            troca, anterior = t, fuel
        if fuel not in ('GASOLINA', 'GNV') or not rpm or rpm <= 0 or not mp or mp <= 0 or not tpet or tpet < 1.0:
            janela = []
            continue
        hist.append((t, mp))
        hist = [h for h in hist[-40:] if t - h[0] <= 3000]
        if janela and janela[-1][1] != fuel:
            janela = []
        janela.append((t, fuel, rpm, mp, tpet, water))
        janela = janela[-3:]
        if len(janela) < 3 or janela[-1][0] - janela[0][0] > 1200:
            continue
        rs, ms = [j[2] for j in janela], [j[3] for j in janela]
        if max(rs) - min(rs) > 150 or max(ms) - min(ms) > 0.03:
            continue
        w = janela[1][5]
        if fuel == combustivel and (fuel == 'GNV' or w is not None and w >= MIN_WATER_C):
            out[s].append(Obs(janela[1][0], sum(rs) / 3, sum(ms) / 3, sum(j[4] for j in janela) / 3, w,
                              0, (t - troca) / 1000, max(h[1] for h in hist) - min(h[1] for h in hist)))
        janela = []
    return dict(out)


def teto(obs):
    """Teto de 8 leituras por célula (PETROL_FREEZE_SAMPLES)."""
    return teto_n(obs, 8)


def teto_n(obs, cap):
    n, out = collections.Counter(), []
    for o in obs:
        k = (int(o.rpm // 150), int(o.map * 1000 // 20))
        if n[k] < cap:
            n[k] += 1
            out.append(o)
    return out


def celula(treino):
    grade = collections.defaultdict(list)
    for o in treino:
        grade[(int(o.rpm // 150), int(o.map * 1000 // 20))].append(o)

    def prever(o):
        r0, m0 = int(o.rpm // 150), int(o.map * 1000 // 20)
        v = sorted(p.tpet for dr in (-1, 0, 1) for dm in (-1, 0, 1) for p in grade.get((r0 + dr, m0 + dm), ())
                   if abs(p.rpm - o.rpm) <= 150 and abs(p.map - o.map) <= 0.02)
        return v[len(v) // 2] if len(v) >= 2 else None
    return prever


def resolver(a, b):
    n = len(b)
    for i in range(n):
        piv = max(range(i, n), key=lambda k: abs(a[k][i]))
        a[i], a[piv], b[i], b[piv] = a[piv], a[i], b[piv], b[i]
        if abs(a[i][i]) < 1e-12:
            return None
        for k in range(i + 1, n):
            f = a[k][i] / a[i][i]
            a[k] = [x - f * y for x, y in zip(a[k], a[i])]
            b[k] -= f * b[i]
    x = [0.0] * n
    for i in range(n - 1, -1, -1):
        x[i] = (b[i] - sum(a[i][j] * x[j] for j in range(i + 1, n))) / a[i][i]
    return x


def termos(rpm, mp):
    r, m = (rpm - 2000) / 1000, (mp - 0.5) / 0.25
    return (1.0, m, r, m * m, r * r, m * r)


def superficie(treino):
    """Huber por mínimos quadrados reponderados; ridge 1e-6 só para não singularizar."""
    if len(treino) < 6:
        return lambda o: None
    x = [termos(o.rpm, o.map) for o in treino]
    y = [math.log(o.tpet) for o in treino]
    w = [1.0] * len(y)
    coef = None
    for _ in range(12):
        a = [[sum(wi * xi[i] * xi[j] for wi, xi in zip(w, x)) + (1e-6 if i == j else 0) for j in range(6)] for i in range(6)]
        b = [sum(wi * xi[i] * yi for wi, xi, yi in zip(w, x, y)) for i in range(6)]
        coef = resolver(a, b)
        if coef is None:
            return lambda o: None
        res = [abs(yi - sum(c * v for c, v in zip(coef, xi))) for xi, yi in zip(x, y)]
        esc = max(1.4826 * sorted(res)[len(res) // 2], 0.01) * 1.345
        w = [1.0 if r <= esc else esc / r for r in res]
    r0, r1 = min(o.rpm for o in treino), max(o.rpm for o in treino)
    m0, m1 = min(o.map for o in treino), max(o.map for o in treino)

    def prever(o):
        if not (r0 <= o.rpm <= r1 and m0 <= o.map <= m1):
            return None
        if not SEM_RAIO and not any(abs(p.rpm - o.rpm) <= 500 and abs(p.map - o.map) <= 0.10 for p in treino):
            return None
        return math.exp(sum(c * v for c, v in zip(coef, termos(o.rpm, o.map))))
    return prever


def q(v, p):
    v = sorted(v)
    return v[min(len(v) - 1, int(p * len(v)))] if v else float('nan')


def ensaio(sessoes, alvo, n, proibidas):
    """Por leitura testada: lista de (erro_celula|None, erro_superficie|None) um por doador."""
    outras = [s for s in sessoes if s not in proibidas]
    if n is None:
        treinos = [teto([o for s in outras for o in sessoes[s]])]
    else:
        treinos = [teto(sessoes[s])[:n] for s in outras if len(teto(sessoes[s])) >= n]
    pts = [[] for _ in sessoes[alvo]]
    for tr in treinos:
        c, f = celula(tr), superficie(tr)
        for i, o in enumerate(sessoes[alvo]):
            pc, ps = c(o), f(o)
            pts[i].append((None if pc is None else abs(pc / o.tpet - 1), None if ps is None else abs(ps / o.tpet - 1)))
    return pts


def resumo(pts):
    todos = [e for p in pts for e in p]
    comum = [(c, s) for c, s in todos if c is not None and s is not None]
    cel = [c for c, _ in todos if c is not None]
    junt = [c if c is not None else s for c, s in todos if c is not None or s is not None]
    novo = [s for c, s in todos if c is None and s is not None]
    return dict(n=len(todos), comum=comum, cov_c=len(cel) / len(todos), cov_j=len(junt) / len(todos),
                cov_s=sum(s is not None for _, s in todos) / len(todos), novo=novo, cel=cel)


def bootstrap(pts, p, rng):
    """IC95 de quantil(superfície) - quantil(célula) nos pontos comuns, reamostrando blocos de 20 leituras."""
    blocos = [[e for pt in pts[i:i + 20] for e in pt if e[0] is not None and e[1] is not None] for i in range(0, len(pts), 20)]
    difs = []
    for _ in range(300):
        am = [e for _ in blocos for e in rng.choice(blocos)]
        if am:
            difs.append(q([s for _, s in am], p) - q([c for c, _ in am], p))
    return q(difs, 0.025), q(difs, 0.975)


def dia(obs):
    return datetime.datetime.fromtimestamp(obs.t / 1000, datetime.timezone.utc).date()


def main():
    truth = lambda r, m: math.exp(1.2 + 0.5 * ((m - 0.5) / 0.25) + 0.03 * (r - 2000) / 1000)
    pts = [Obs(0, r, m, truth(r, m), 80, 0, 0, 0) for r in (900, 1500, 2500, 3500) for m in (0.3, 0.5, 0.8)]
    assert abs(superficie(pts)(pts[5]) / pts[5].tpet - 1) < 1e-3, 'ajuste não recupera superfície conhecida'

    sessoes = leituras()
    testadas = [s for s in sessoes if len(sessoes[s]) >= 20]
    print(f'sessões com gasolina quente: {len(sessoes)}; testadas (>=20): {len(testadas)}; leituras testadas: {sum(len(sessoes[s]) for s in testadas)}')
    rng = random.Random(1)
    modo_dia = '--por-dia' in sys.argv
    if modo_dia:
        print('SENSIBILIDADE: treino exclui o DIA inteiro da sessão testada (pacotes crus: relógio próprio = dia próprio)')
    res = {}
    for n in NS:
        for s in testadas:
            proib = {s} if not modo_dia else {o for o in sessoes if o == s or (not s.startswith('pac-') and not o.startswith('pac-') and dia(sessoes[o][0]) == dia(sessoes[s][0]))}
            res[n, s] = ensaio(sessoes, s, n, proib)
        rs = {s: resumo(res[n, s]) for s in testadas}
        cc = sum(r['cov_c'] for r in rs.values()) / len(rs)
        cs = sum(r['cov_s'] for r in rs.values()) / len(rs)
        cj = sum(r['cov_j'] for r in rs.values()) / len(rs)
        comum = [e for r in rs.values() for e in r['comum']]
        novo = [e for r in rs.values() for e in r['novo']]
        cel = [e for r in rs.values() for e in r['cel']]
        print(f'\nn={n or "todas"}: cobertura célula {cc:.1%} superfície {cs:.1%} juntas {cj:.1%} ({cj / cc if cc else 0:.2f}x)')
        for nome, v in (('célula nos comuns', [c for c, _ in comum]), ('superfície nos comuns', [x for _, x in comum]),
                        ('célula (tudo que cobre)', cel), ('superfície nos pontos NOVOS', novo)):
            print(f'  {nome:28s} mediana {q(v, .5):6.1%}  p90 {q(v, .9):6.1%}  N={len(v)}')
    print('\nPORTÃO n=20, por sessão testada (diferença superfície - célula, IC95 em pontos percentuais):')
    pior, julgadas = [], 0
    for s in sorted(testadas):
        r = resumo(res[20, s])
        if len(r['comum']) < 30:
            continue
        julgadas += 1
        linha, ruim = [], False
        for p, nome in ((.5, 'med'), (.9, 'p90')):
            c, x = q([a for a, _ in r['comum']], p), q([b for _, b in r['comum']], p)
            lo, hi = bootstrap(res[20, s], p, rng)
            ruim |= lo > 0
            linha.append(f'{nome} cel {c:5.1%} sup {x:5.1%} IC[{lo * 100:+5.1f};{hi * 100:+5.1f}]')
        if ruim:
            pior.append(s)
        print(f'  {s[:3]} {s[-8:]:8s} comuns={len(r["comum"]):5d} {" | ".join(linha)} {"PIOROU" if ruim else "ok"}')
    rs = [resumo(res[20, s]) for s in testadas]
    ganho = sum(r['cov_j'] for r in rs) / max(sum(r['cov_c'] for r in rs), 1e-9)
    print(f'sessões julgadas: {julgadas} de {len(testadas)}; pioraram: {len(pior)}')
    print(f'PORTÃO erro: {"PASSOU" if not pior else "FALHOU"}')
    print(f'PORTÃO cobertura (>=1,5x): {ganho:.2f}x {"PASSOU" if ganho >= 1.5 else "FALHOU"}')

    piores(sessoes, testadas, res)


def piores(sessoes, testadas, res):
    """De onde vêm os 10% piores erros da superfície (n=20): quanto cada condição pesa no pior decil x no total."""
    linhas = [(e[1], o, s) for s in testadas for o, pt in zip(sessoes[s], res[20, s]) for e in pt if e[1] is not None]
    corte = q([e for e, _, _ in linhas], .9)
    ruins = [l for l in linhas if l[0] >= corte]
    print(f'\nPIORES 10% (erro >= {corte:.0%}; N={len(ruins)}): parte no pior decil vs no total; "taxa" = chance de cair no pior decil')
    for nome, cond in (('lenta (< 1200 giros)', lambda o: o.rpm < 1200), ('giros 1200-2500', lambda o: 1200 <= o.rpm < 2500),
                       ('giros >= 2500', lambda o: o.rpm >= 2500), ('MAP < 0,30 bar', lambda o: o.map < .30),
                       ('MAP 0,30-0,60', lambda o: .30 <= o.map < .60), ('MAP >= 0,60', lambda o: o.map >= .60),
                       ('água < 60 °C', lambda o: o.water < 60), ('< 10 s após trocar combustível', lambda o: o.since_switch < 10),
                       ('MAP variou > 0,10 bar nos 3 s antes', lambda o: o.dmap > .10),
                       ('Tpet < 3 ms', lambda o: o.tpet < 3), ('Tpet >= 8 ms', lambda o: o.tpet >= 8)):
        tot = sum(cond(o) for _, o, _ in linhas)
        rui = sum(cond(o) for _, o, _ in ruins)
        print(f'  {nome:36s} total {tot / len(linhas):5.1%}  pior decil {rui / len(ruins):5.1%}  taxa {rui / tot if tot else 0:5.1%}')
    por = collections.Counter(s for _, _, s in ruins)
    tot = collections.Counter(s for _, _, s in linhas)
    print('  sessões com maior taxa:', ', '.join(f'{s[:3]} {s[-8:]} {por[s] / tot[s]:.0%}' for s in sorted(tot, key=lambda s: -por[s] / tot[s])[:5]))


if __name__ == '__main__':
    main()
