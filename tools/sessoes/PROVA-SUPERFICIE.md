# Prova da superfície de gasolina (Iara, META 1): **REPROVADA**

Pergunta: deduzir a gasolina por uma superfície suave (MAP × giros) faz o app aprender mais sem errar mais?

**Resposta: não o bastante.** Os dois critérios do portão falharam. Nada foi mudado no app.

## Portão (20 leituras de treino, fixado antes de rodar)

| Critério | Precisava | Deu | Veredito |
|---|---|---|---|
| Cobertura "célula + superfície" contra só célula | 1,5 vez | 1,25 vez (36,8% → 46,2%) | FALHOU |
| Nenhuma sessão piorar (mediana e p90) | 0 sessões | 3 de 26 | FALHOU |

As 3 sessões pioraram pouco (0,3 a 0,7 ponto). A cobertura, sozinha, já reprova.

## Célula × superfície × juntas

Erro = diferença entre o tempo de gasolina previsto e o medido, sempre em sessão que não treinou.

| Leituras de treino | Cobre: célula / superfície / juntas | Nos mesmos pontos, célula (mediana / p90) | Nos mesmos pontos, superfície | Pontos NOVOS (só a superfície) |
|---|---|---|---|---|
| 10 | 31% / 24% / 36% | 2,8% / 8,8% | 2,7% / 8,0% | 6,6% / 34% |
| 20 | 37% / 37% / 46% | 3,4% / 8,7% | 2,7% / 8,9% | 5,8% / 28% |
| 40 | 44% / 53% / 56% | 3,1% / 8,4% | 2,7% / 9,1% | 7,1% / 25% |
| todas | 99% / 100% / 100% | 3,1% / 14,9% | 4,8% / 16,0% | 11% / 22% (172 pontos) |

- O que a superfície acrescenta é o pior pedaço: nos pontos novos ela erra 2 a 4 vezes mais que a célula.
- Com bastante gasolina acumulada, a célula sozinha já cobre quase tudo. A superfície não ajuda mais e erra mais.

## De onde vêm os 10% piores erros (erro de 15% ou mais, superfície, 20 leituras)

| Situação | Chance de cair nos piores | (o normal seria 10%) |
|---|---|---|
| MAP abaixo de 0,30 bar (desaceleração) | 58% | |
| Injeção de gasolina abaixo de 3 ms | 55% | |
| Giros de 1200 a 2500 | 40% | |
| Pressão mexendo mais de 0,10 bar nos 3 s antes | 26% | |
| Água abaixo de 60 °C | 16% | |
| Lenta (abaixo de 1200 giros) | 3% | é a parte fácil |

As situações se sobrepõem: desaceleração tem MAP baixo, injeção curta e pressão mexendo ao mesmo tempo.

## Tentativas de derrubar o resultado

| Conferência | Resultado |
|---|---|
| Tirar do treino o dia inteiro, não só a sessão | reprova igual (1,27 vez; 3 sessões) |
| Afrouxar a área onde a superfície pode responder | reprova igual (1,31 vez); pontos novos pioram para p90 de 42% |
| Outra gasolina versionada | usados os 2 pacotes crus de `docs/lab/OMEGAS-TECNOLOGIA/02-SESSOES/` (outro dia) |
| Água fria | fora (mínimo de 40 °C, o padrão do app) |

A medida inicial (68% contra 34%; erro 3,2% contra 5,7%) **não se repetiu**. Não sei como ela foi calculada, então não sei explicar a diferença.

## O que NÃO foi verificado

- A cobertura foi medida em leituras de **gasolina** guardadas fora do treino, não em leituras de GNV.
- Épocas de calibração e versões do app não foram separadas uma a uma.
- Só o ajuste de 6 termos foi testado (o proposto). Outra forma de curva seria outra prova, com portão novo.
- Nada foi testado no carro.

## Como repetir (cerca de 20 s cada)

    python3 -B tools/sessoes/prova_superficie.py
    python3 -B tools/sessoes/prova_superficie.py --por-dia
    python3 -B tools/sessoes/prova_superficie.py --sem-raio
