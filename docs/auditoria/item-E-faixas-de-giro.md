# Item E — gravação das faixas de giro do Mapa K

Commit `08cf3af`. **Resultado: REPROVADO (2 BLOQUEIA).** Nada testado no carro.

Como provei: leitura do Kotlin e o cartão real (`screens/map-rpm-bins.js`) rodando no Node com ponte falsa. O gravador Kotlin foi lido, não executado.

## Perguntas

| Pergunta | Resposta | Prova |
|---|---|---|
| Endereço e quadro têm prova no fio? | Sim. `14 3D 00 idx lo hi soma`, os 12 índices, todos com ACK 53 | `docs/progbase/protocolo/matriz-comando-resposta.json`; `docs/progbase/abas/_log_leituras.json` |
| Grava sem toque? | Não | `confirm` exige o código da conferência; só o botão Gravar chama |
| Grava sem leitura de volta? | Não. Relê antes e depois; "Gravado" só com os 12 iguais | `KRpmBinsCore.kt`, `execute` |
| Grava em outra sessão USB? | Não | `KRpmBinsWriter.kt`, `confirm` compara a sessão |
| Grava duas vezes? | Não. Dois toques seguidos enviaram um pedido | cartão com ponte falsa |
| Aceita valor fora de ordem? | Não no resultado final. No meio do caminho, sim (achado 4) | `validateVector` |

## "A primeira faixa é sempre 500"?

Sem prova no repositório. O programa original gravou **1.000** e **850** na primeira faixa (`14 3D 00 00 E8 03 3C` e `14 3D 00 00 52 03 A6`, `_log_leituras.json:589` e `:769`). O 500 só aparece no "Preset 208" e no limite mínimo do app. Resposta da orquestradora: é regra do dono para o que o app propõe, não medida. A regra final aceita o valor já lido, 500, e o que Desfazer ou fábrica restauram. Assim o 850 da central não é recusado.

## Achados

1. **BLOQUEIA — a sugestão local passa a mirar a coluna errada.** `EquivalenceAttribution.kt:45` usa sempre as faixas de fábrica. Caso: diferença medida a 2.500 giros vira coluna 4. Com o "Preset 208" gravado, a coluna 4 é 1.050 giros, e a correção iria para lá. `KMapLiveAxes.kt` admite: "aprendizado e sugestões continuam no padrão". Mudar: sugestões usam as faixas lidas; com faixas diferentes das de fábrica e sem isso pronto, não sugerir.
2. **BLOQUEIA — "Cancelar" mente durante a gravação.** Tocar em Gravar e depois em Cancelar mostra "Cancelado. Nada foi gravado.", mas o pedido já saiu e o Kotlin não o interrompe. O − / + nesse momento também esconde o resultado. Mudar: travar os botões enquanto grava.
3. **CORRIGIR — falta o botão Desfazer.** Na gravação parcial a mensagem manda tocar em Desfazer. O cartão não tem esse botão.
4. **CORRIGIR — eixo fora de ordem no meio da gravação.** Do Preset 208 para a fábrica, 11 dos 12 estados intermediários são inválidos (após o 1º quadro: 850, 700, 850…). Se o cabo soltar, a central fica assim. Mudar: quando os valores sobem, gravar da coluna 12 para a 1.
5. **CORRIGIR — mudar a faixa muda o gás, e a tela não avisa.** As células do mapa não são recalculadas. Com o mapa lido em 29/11 (coluna 1 = 168, demais = 160), interpolando entre colunas, o Preset 208 tira cerca de 4,8 % do gás em 850 giros. A interpolação da central é suposição nossa.
6. **CORRIGIR — sem leitura, a tela compara com a fábrica.** "Padrão fábrica" + Conferir responde "Nada mudou." sem consultar a central.
7. **CORRIGIR — faixas antigas parecem lidas.** `KMapLiveAxes.clear()` só roda quando a releitura falha. Trocar de central mantém as antigas como "lidas da central" até a próxima leitura.
8. **OPCIONAL —** "Preset 208 1.0" e "77,5 % do tempo real" são de um carro só e aparecem para todos.

Recomendação: cartão só para leitura até 1 e 2 fecharem.
