# Tarefa-1 — Desfazer da volta para gasolina

Commit `893b1d46`. **Resultado: APROVADO**, com correções que não seguram a entrega.

## Testes que rodei

- `ferramentas-grupos`, `volta-gasolina-toque`, `ux-fluxo-toque`: 24 passam, 0 falham. Na base `08cf3af` os casos de volta, fluxo e toque duplo falhavam.
- Ataques no Chromium com central emulada:

| Ataque | Resultado |
|---|---|
| Gravar duas vezes e desfazer | 0 → 1 → 2 s; Desfazer volta a 1 s e some |
| Soltar o cabo | O botão some; aparece "Conecte a central." |
| Sair e voltar da tela | O botão continua e desfaz certo |
| Central recusa | Sem botão; "Não gravou. A central não confirmou." |
| 640×360 | O botão aparece, não cobre − / + e funciona |

## O teste do toque duplo foi afrouxado?

Não. O commit `170cead2` fez só a trilha do interruptor agir, de propósito. Toque duplo na trilha segue gravando 1 quadro; toque na legenda grava 0.

## Achados

1. **CORRIGIR —** em 640×360 o Desfazer tem 36 px de altura; o plano exige 44.
2. **CORRIGIR (já existia) —** depois de soltar e religar o cabo, volta a aparecer "Salvo e conferido na central ✓", de antes. `VoltaGasolinaWriter.kt:41-50` devolve o último estado sem olhar a sessão.
3. **CORRIGIR no teste —** a central emulada (`tests/ui/helpers/ecu-bench.js:521`) ainda oferece Desfazer em sessão nova; o Kotlin não. Esse caso está sem cobertura fiel.
