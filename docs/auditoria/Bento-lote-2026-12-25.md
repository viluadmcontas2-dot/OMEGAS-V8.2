# Bento: julgamento em lote (25/12)

Branch `claude/omegas-bento-leitura`, até `cf1edc2f`. Li o código, rodei Python e telas e consultei a CI. Nada foi testado em carro ou aparelho.

| Commit | Veredito | Caso concreto |
|---|---|---|
| `876d2781` ler para todos | **APROVADO** | O fim da leitura só acrescenta: não desfaz o que foi gravado e lido de volta no meio (`AdvancedParamsStore.kt:27`). Tempo total da leitura no carro: não verificado. |
| `97478e49` série fora da sessão | **APROVADO** | Nenhum dos caminhos lidos leva a série: evento da sessão, trilha bruta, resumo de leituras e mensagens de erro. A exportação e o espelho copiam esses arquivos. |
| `c21ec015` RESET_ALL e cópia do GNV | **APROVADO** | A ponte recusa RESET_ALL ao preparar e ao executar. A cópia é lida na hora, na mesma conexão. Se falha, nenhum comando sai e o aprendizado fica como estava. |
| `50080a72` trava do mapa | **REPROVADO, volta 1** | A trava decide com a curva guardada, que pode estar velha (caso 1). |
| `cf1edc2f` prévia que não inverte | **REPROVADO, volta 1** | Célula 95 com −0,5% ainda vira 100: pediu baixar e sobe (caso 2). |

## Caso 1. BLOQUEIA: trava com curva velha (`50080a72`)

1. O app leu a curva com maior ponto 1,45.
2. A central faz o ajuste automático e a curva vai a 1,62.
3. O app só relê depois de perceber a mudança num retrato novo da central (`TelemetryForegroundService.kt:1342`, `:1401`). Até lá, a curva guardada continua valendo como "confirmada".
4. A pessoa sobe uma célula de 195 para 207. `KWriteManager.kt:324` compara com 1,45 e grava: mapa 207 com curva 1,62.

Prova: leitura do caminho no código. Não reproduzi em Kotlin, porque o Gradle não roda aqui.

**Menor conserto:** em `KWriteManager.executeBatch`, dentro do mesmo `serial.unit` e **antes** de `kInsertionMode(true)`, se alguma célula sobe acima de 200, ler a curva da central (`KFactorProtocol.readFactors()`) e repetir a comparação. Leitura falhou ou curva passou de 1,5: nada é gravado. É o que `KFactorManager` já faz em `VERIFYING_CURRENT`. A conferência atual, antes do lote, pode ficar.

**Teste:** curva guardada 1,45 e central falsa respondendo 1,62. Esperado: recusa e zero quadro de escrita.

## Caso 2. BLOQUEIA: a prévia ainda inverte ajuste pequeno (`cf1edc2f`)

`MapKManualPlanner.kt:31` compara com o pedido **já arredondado**. Em 95 − 0,5% = 94,5, o arredondado volta a 95, a conta dá zero e o piso 100 passa. Repeti a conta à parte:

| Pedido | Resultado |
|---|---|
| 95 − 2% | recusado (certo) |
| 95 − 0,5% | **100** |
| 90 − 0,5% | **100** |
| 95 + 0% | **100** |

A mesma função alimenta as sugestões (`MapSuggestionPolicy.kt:49`).

**Menor conserto:** comparar com `rawTarget` sem arredondar. Se `rawTarget <= current`, recusar `result > current`; se `rawTarget >= current`, recusar `result < current`.

**Teste:** as três linhas erradas da tabela. 95 + 2% → 100 continua valendo. Não achei célula abaixo de 100 nos mapas das sessões de teste; o defeito só aparece se houver uma.

## Fora destes commits, a encaminhar

- **CORRIGIR, Curva K → Mapa K.** A rotina promete não subir célula acima de 200 (`map.js:401`), mas o valor final só respeita 255 (`curve-to-map.js`, `targetValue`). Num mapa inventado de 130 a 195 com curva 1,6, propôs 12 células até 204 e curva final 1,53. A trava nova recusa o mapa, o que está certo, mas a rotina para com "Baixe a curva antes". Conserto: limitar também o valor final a 200.
- **CORRIGIR, sentido contrário.** Nesta branch, `KFactorManager.startBatchWrite` aceita curva até 1,8 sem olhar o mapa: com célula em 210, dá para subir a curva a 1,6. Conferir na entrega do Raul, que cuida da Curva K.
- **CORRIGIR, série publicada.** O número continua em `docs/lab/_saida_codex2/registros_decodificados.md`, arquivo versionado (achado 6 da fase 1). O commit cuida das sessões novas, não desse arquivo.
- **DECISÃO DO DONO, "Reaprender gasolina".** `REGRAS-DO-DONO.md:16` proíbe só RESET_ALL, mas `AGENTS.md:27` diz "só o reset do GNV". Os textos se contradizem. Se ficar, falta a cópia: `AutoCalNativeActionManager.kt:304` só copia para o GNV.

## Testes

- Python em `cf1edc2f`: 485 testes, 6 falhas e 2 erros. Dois esperam a tela tirar o botão RESET_ALL (`toggle_contract` e `reset_safety_gate`); os outros seis já existiam na volta anterior.
- CI: Kotlin e lint verdes em `97478e49`, `c21ec015`, `50080a72` e `cf1edc2f`. Contratos Python, telas e grafo vermelhos.
- Telas: 19 falhas aqui. Estes cinco commits não mexem em arquivo de tela; não investiguei a origem.
