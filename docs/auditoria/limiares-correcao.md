# Correção do script de limiares

Commit `53996280`. **Resultado: a junção está APROVADA. A contagem de 11 está errada: são 15. CORRIGIR.**

## A junção esconde apagão separado?

Não, no corpus. Ela fundiu três grupos (6, 2 e 4 janelas). Em nenhum o motor religou no meio. Todo apagão marcado antes está dentro de um novo. Quedas simuladas com religada no meio continuaram separadas. Os 5 testes do arquivo passam.

## O erro que sobrou (já existia, e eu também errei na fase 1)

`episodios()` procura as 3 leituras abaixo de 350 **a partir do fim** da janela. Se o motor já estava parado antes do fim, a parada vira "quase-apagão".

Caso: sessão `018_RICA_2026-09-30`. Giros: 1.814, 1.239, 768, 246, depois 0 por 8 leituras (cerca de 2,3 s), depois 796. Hoje conta como "quase".

Correção: contar em `v[s:e + 12]`, não em `v[e:e + 12]`. Resultado que obtive:

| | Hoje | Corrigido |
|---|---|---|
| Apagões | 11 | 15 |
| Quase-apagões | 35 | 31 |
| Vistos por 1400, 1600, 1800, 2000 e 2200 | 11 de 11 | 15 de 15 |
| Quedas comuns por hora | 140,3 / 158,6 / 178,3 / 195,6 / 208,5 | iguais |

Uma das 4 novas (`092_MEDIA`, duas leituras de 1.787 entre zeros) pode ser falha de leitura.
**A conclusão não muda:** os dados não separam os níveis. O tempo dos quase-apagões precisa ser recalculado.
