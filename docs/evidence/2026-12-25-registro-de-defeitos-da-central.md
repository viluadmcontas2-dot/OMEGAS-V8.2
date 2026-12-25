# Registro de defeitos da central (`STATO_DIAGNOSI`, 0x001D): posição de cada nome

**Pergunta:** qual bit é qual defeito? Antes disto, o mapa estava em aberto.

**Resposta:** posição = `byte × 8 + bit` (bit 0 = menos significativo). Bit 1 = o programa original lista o defeito; bit 0 = tira da lista.

| Posição | Nome no original | Chave i18n |
|---|---|---|
| 0 | (20x) Injetores de gás | `DIAGNOSILABELDIAGNOSI_MULTI0` |
| 1 | (30x) Ligação dos injetores de gasolina | `MULTI1` |
| 2 | (230) Eletroválvula do reservatório | `MULTI2` |
| 3 | (231) Eletroválvula do redutor | `MULTI3` |
| 4 | (190) Sensor de pressão do gás | `MULTI4` |
| 5 | (105) Sensor MAP | `MULTI5` |
| 6 | (180) Sensor de temperatura do gás | `MULTI6` |
| 7 | (115) Sensor de temperatura da água | `MULTI7` |
| 8 | (600) Presença do comutador | `MULTI8` |
| 9 | (460) Manômetro | `MULTI9` |
| 11 | (181) Temperatura do gás muito fria | `MULTI10` |
| 13 | (088) Pressão do gás alta demais | `MULTI11` |
| 16 | (217) Temperatura da água alta demais | `MULTI12` |
| 20 a 24 | Isolamento baixa pressão, isolamento alta pressão, pressão baixa, sobrepressão, plausibilidade da alta pressão | `MULTI20` a `MULTI24` |
| 32 | DTC Powertrain | `DIAG_DTC_POWERTRAIN` |

## Prova (OBS-COD)

- `TFormDiagnosi` `0x004D1C88`: laço de 5 bytes × 8 bits; `(1 << bit) & STATO[byte]` ≠ 0 insere a linha `byte*8+bit`; igual a 0 remove.
- `FormActivate` `0x004CD6A8`, ramo da família padrão (`[SD+0x80D] == 0`): a lista de nomes é montada com `Add` em ordem. Os vazios caem em 10, 12, 14, 15 e 17 a 19. Assim `MULTI20` a `MULTI24` caem exatamente em 20 a 24.
- A central do carro usa a família padrão: o original lê `29 1D 00`, não o endereço 0x0039 da família LR.
- Conferência independente: `ABIL_DIAGNOSI` do carro = `[49,3,160,0,0]`, ou seja, posições 0, 4, 5, 8, 9, 21 e 23. Todas têm nome na lista acima.

## Limites (o que NÃO está provado)

- Nunca vimos um bit ligado no carro: a leitura real é `[0,0,0,0,0]`. O nome vem do código do original, não de um defeito provocado.
- Conforme o modelo da central, o original apaga alguns nomes (posições 1, 2, 3, 6, 7, 8, 11, 12, 13, 16, 25 a 30). Posição sem nome vira "defeito nº N, sem nome conhecido"; nunca se inventa nome.
- `ABIL_DIAGNOSI` diz quais verificações estão ligadas. Zero defeito com verificação desligada não prova que a peça está boa.
- Zerar defeitos: o quadro `13 1D 00 00 00 30` aparece 18 vezes no fio (`docs/progbase/bins/LOG-NOVO-omegasaudit-achados.md:19`), mas a confirmação da central não foi pareada. Fora do escopo: não implementado.
- Posição 7 só é "temperatura da água" com `FLAG_CONF3` lido e bit 0x0080 desligado; senão, "sem nome conhecido".
- Posições 25 a 31 têm nome no original, mas a posição exata de cada um não está provada.
- `TEMPO_GAS` e `TEMPO_BENZINA`: o manual fala em 1/3 de hora, mas a constante de conversão não aparece no pseudocódigo. O app mostra só a proporção, nunca horas.
