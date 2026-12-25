# Volta à gasolina com dois botões (1,00 e 1,25 bar)

**Opinião: aceito os dois botões, com quatro condições.** Corpus: 110.293 amostras no GNV, 70 sessões. "Diferença" = gás − coletor.

| Limite | Uso no gás abaixo dele (diferença) | Sessões atingidas | Trechos de 4+ leituras |
|---|---|---|---|
| 1,00 | 0,06 % | 5 | 4 |
| 1,25 | 0,44 % | 28 | 36 |
| 1,50 | 14,61 % | 64 | 1.156 |

Pela pressão do gás sozinha, os três dão 0,01 %. Segundo o manual, conta a diferença, se o sensor MAP estiver configurado; neste carro não foi confirmado (`pressao-e-servico-android.md`).

## Condições

1. **BLOQUEIA — cabo solto no meio dos 30 quadros deixa o app sem saída.** A tabela fica misturada. Na sessão nova o Desfazer some (`VoltaGasolinaWriter.kt:44`), e a nova gravação é recusada porque a tabela não é a do original (`consistentWithOriginal`). Vi isso lendo o código; não executei o Kotlin. Mudar: guardar a tabela anterior e oferecer "Voltar ao que estava" depois de reconectar.
2. **CORRIGIR — 1,00 é proteção menor.** Dizer isso no botão: "Volta mais tarde. O motor pode falhar antes." Deixar 1,25 primeiro.
3. **CORRIGIR — "Fábrica" não tem prova.** 1,25 é o valor lido neste carro em agosto. Não achei fonte que o chame de fábrica. Sugestão: "1,25 bar (valor original deste carro)" só se o dono confirmar; senão, só o número.
4. **CORRIGIR — o botão muda mais que o limite.** Ele regrava a tabela de compensação. De 1,25 bar para cima quase nada muda. Em 1,00 bar, a correção passa de 26,2 para 36,6, se a central interpolar e repetir o primeiro ponto abaixo do limite (suposição).
