# Motores de aprendizado GNV × gasolina (Iara, META 5) — só relatório

Os quatro comparam a mesma coisa: injeção no GNV contra injeção na gasolina, em giros e MAP parecidos.

## Quem usa

| Motor (linhas) | Recebe telemetria | Quem lê o resultado | Situação |
|---|---|---|---|
| `EquivalenceLedger` (~720) | serviço | Refino, sugestão do Mapa K, Curva K | **vivo**: é o principal |
| `EquivalenceCorrectionGenerator` (~1190) | `DiagnosticoCoordinator` | tela Diagnóstico, sugestões do diagnóstico, exportar patch | vivo |
| `GnvRealtimeIntelligenceEngine` (~1230) | `DiagnosticoCoordinator` | tela Diagnóstico | vivo |
| `EquivalenceLearner` (~140) | serviço, a cada quadro | **ninguém** | **apagado** (o `equivalence_learner.json` antigo fica no aparelho, sem leitor) |

## Onde se contradizem

| Regra | Ledger | Generator | Realtime | Learner |
|---|---|---|---|---|
| Janela de MAP | ±0,02 bar | ±0,03 bar | ±0,03 bar | faixa fixa de 0,05 |
| Mínimo de gasolina para comparar | 2 leituras | 1 | 1 | 25 quadros |
| Água mínima | 40 °C (ajustável), só na gasolina | 60 °C | 60 °C | nenhuma |
| Curva K mudou | joga fora o GNV antigo | separa por regime | registra a edição | nada: mistura tudo |

Efeito possível: Refino e Diagnóstico respondem diferente sobre o mesmo ponto. Não medi quantas vezes isso acontece.

## O que dá para apagar

| Ordem | Apagar | Ganho | Prova de que ninguém usa | Dono do arquivo |
|---|---|---|---|---|
| 1 | `EquivalenceLearner.kt` e o teste dele; no serviço, `eqLearner` (linhas 188, 215, 271, 597) | menos trabalho por quadro e uma gravação em disco a cada minuto | `grep -rn equivalenceJson app/src/main/java` só acha a definição | Bento |
| 2 | `eqView` em `components/drawers.js:362` | código morto | `grep -n eqView components/drawers.js` só acha a definição; chama `getEquivalence` numa ponte que não tem esse método | Lia |
| 3 | `getGnvRealtimeIntelligence` em `AutoCalJavascriptBridge.kt:415` | método sem chamador | `grep -rn getGnvRealtimeIntelligence app/src/main/assets` vazio | Bento |

## O que NÃO apagar agora

`Generator` e `Realtime` alimentam a tela Diagnóstico. Juntá-los ao Ledger muda o que o motorista vê: é decisão do orquestrador, com replay antes. Se for feito, a regra que deve sobrar é a do Ledger (mais exigente na comparação e que descarta calibração antiga).

Item 1 feito. Nada foi testado no carro.
