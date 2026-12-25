#!/usr/bin/env python3
"""PROVA (META 4): seguir UMA dica de gasolina cobre mais do GNV guardado que rodar sem dica?

Uso: python3 -B tools/sessoes/prova_proximo_passo.py

PROTOCOLO FIXADO ANTES DE VER RESULTADO
- GNV guardado = uma sessão com >= 50 leituras estáveis de GNV (teto 30 por célula, como o ledger).
- Gasolina disponível = leituras estáveis quentes de TODAS as outras sessões, em ordem.
- Cada ensaio começa no início de uma sessão de gasolina. Sem dica = as N leituras seguintes. Com dica = as próximas
  leituras que caem na condição pedida (a dica é recalculada a cada leitura). Ao acaso = N leituras sorteadas.
  Nos três vale o teto de 8 por célula e conta só leitura guardada.
- Coberto = leitura de GNV com >= 2 gasolinas a +-150 giros e +-0,02 bar.
- Condições = 7 (abaixo). Nada de acelerar forte: MAP > 0,60 bar, giros >= 3000 e desaceleração nunca são pedidos.
- PORTÃO: com N = 10, 20 e 40, a cobertura média COM dica é maior que SEM dica; e com N = 20 a dica não perde em
  pelo menos 80% dos ensaios.
- Limite: supõe que o motorista consegue fazer a condição pedida quando quiser.
"""
import collections, random, sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2]))
from tools.sessoes import prova_superficie as base

# (id, giros de, até, MAP de, até) — os mesmos números do NextLearningStep.kt
ZONAS = [('LENTA', 0, 1200, 0.20, 0.60)] + [(f'G{g}_{nome}', g - 300, g + 300, a, b)
         for g in (1500, 2100, 2700) for nome, a, b in (('LEVE', 0.30, 0.45), ('NORMAL', 0.45, 0.60))]


def zona(o):
    return next((z[0] for z in ZONAS if z[1] <= o.rpm < z[2] and z[3] <= o.map < z[4]), None)


def chave(o):
    return int(o.rpm // 150), int(o.map * 1000 // 20)


class Estado:
    """Gasolina já guardada contra um GNV fixo."""

    def __init__(self, gnv, casa):
        self.casa, self.n = casa, [0] * len(gnv)
        self.zonas = [zona(o) for o in gnv]
        self.celulas = collections.Counter()
        self.guardadas = 0

    def cabe(self, o):
        return self.celulas[chave(o)] < 8

    def guardar(self, i, o):
        self.celulas[chave(o)] += 1
        self.guardadas += 1
        for g in self.casa[i]:
            self.n[g] += 1

    def cobertura(self):
        return sum(n >= 2 for n in self.n) / len(self.n)

    def dicas(self):
        """Condições em ordem: a que tem mais GNV guardado ainda sem gasolina primeiro."""
        c = collections.Counter(z for z, n in zip(self.zonas, self.n) if z and n < 2)
        return [z for z, _ in sorted(c.items(), key=lambda kv: (-kv[1], kv[0]))]


def main():
    gas = base.leituras()
    gnv = {s: base.teto_n(v, 30) for s, v in base.leituras('GNV').items() if len(v) >= 50}
    res = collections.defaultdict(list)
    rng = random.Random(1)
    for s, alvo in sorted(gnv.items()):
        pool, inicios = [], []
        for d, v in sorted(gas.items()):
            if d != s:
                inicios.append(len(pool))
                pool += v
        grade = collections.defaultdict(list)
        for g, o in enumerate(alvo):
            grade[chave(o)].append(g)
        casa = [[g for dr in (-1, 0, 1) for dm in (-1, 0, 1) for g in grade.get((chave(p)[0] + dr, chave(p)[1] + dm), ())
                 if abs(alvo[g].rpm - p.rpm) <= 150 and abs(alvo[g].map - p.map) <= 0.02] for p in pool]
        por_zona = collections.defaultdict(list)
        for i, p in enumerate(pool):
            por_zona[zona(p)].append(i)
        for ini in inicios:
            ordem = [(ini + k) % len(pool) for k in range(len(pool))]
            acaso = rng.sample(range(len(pool)), len(pool))
            livre = {z: collections.deque(sorted(v, key=lambda i: (i - ini) % len(pool))) for z, v in por_zona.items()}
            curvas = {}
            for modo, fila in (('sem', ordem), ('acaso', acaso)):
                e, it = Estado(alvo, casa), iter(fila)
                curvas[modo] = e
                for n in (10, 20, 40):
                    for i in it:
                        if e.cabe(pool[i]):
                            e.guardar(i, pool[i])
                            if e.guardadas == n:
                                break
                    res[modo, n].append(e.cobertura())
            e = Estado(alvo, casa)
            for n in (10, 20, 40):
                while e.guardadas < n:
                    for z in e.dicas():
                        fila = livre.get(z)
                        while fila and not e.cabe(pool[fila[0]]):
                            fila.popleft()
                        if fila:
                            i = fila.popleft()
                            e.guardar(i, pool[i])
                            break
                    else:
                        break  # nada a pedir
                res['com', n].append(e.cobertura())
    media = lambda v: sum(v) / len(v)
    print(f'sessões de GNV: {len(gnv)}; ensaios por N: {len(res["com", 10])}')
    ok = True
    for n in (10, 20, 40):
        com, sem, aca = res['com', n], res['sem', n], res['acaso', n]
        nao_perde = sum(a >= b - 1e-12 for a, b in zip(com, sem)) / len(com)
        ok &= media(com) > media(sem) and (n != 20 or nao_perde >= 0.8)
        print(f'N={n}: GNV coberto com dica {media(com):5.1%} | sem dica {media(sem):5.1%} | ao acaso {media(aca):5.1%} '
              f'| dica não perde em {nao_perde:.0%}')
    print('PORTÃO:', 'PASSOU' if ok else 'FALHOU')


if __name__ == '__main__':
    main()
