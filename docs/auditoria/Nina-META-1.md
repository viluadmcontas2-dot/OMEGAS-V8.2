# Nina: Diagnóstico

## Volta 2, commit `0fb58f81`: APROVADO

| Pedido | Resultado |
|---|---|
| Leitura velha (bloqueio) | Resolvido: "Nenhum defeito na leitura feita ao conectar"; o cartão diz "Lido ao conectar", com ou sem defeito |
| "85%" como fato | Resolvido: "Cerca de 85% do tempo no gás, segundo os contadores da central" |
| `:has` em WebView antiga | Resolvido: a regra não usa mais `:has`. O teste tira essas regras e abre 44 itens em três tamanhos de tela, sem cobrir nada. |
| Contagem repetida | Resolvido |

- **Ataque novo:** 1 e 40 defeitos em cinco tamanhos de tela, de 640×360 a 1920×720. Nenhum cartão cortado, e "Detalhes" sempre visível.
- **Testes:** os dela, 32 de 32. Telas, 667 passaram e 18 falharam. Python, 7 falhas e 2 erros. São os mesmos totais de falha da volta 1.
- **Continua aberto, com o Téo:** reler os defeitos ao abrir a tela e juntar o `876d2781` do Bento.
- **Não verificado:** WebView antiga de verdade, central real e carro.

---

## Volta 1, commit `09fec252`

**Veredito: REPROVADO, volta 1.** Um bloqueio, na frase principal. O resto passou ou é ajuste de texto. Nada foi testado em carro ou aparelho.

## BLOQUEIA: "Nenhum defeito guardado" pode ser uma leitura velha

- **Caso:** a pessoa liga o cabo e a central responde zero defeitos. Quarenta minutos depois, um sensor falha. A tela continua verde, com "Nenhum defeito guardado na central do gás", até reconectar.
- **Por quê:** os defeitos são lidos uma vez por conexão (`CalibrationReadEvents.kt:44`, `TelemetryForegroundService.kt:1432`). A tela usa esse valor sem dizer quando foi lido (`diagnostico.js`, `answer`).
- **Prova de que o valor precisa ser relido:** o programa original tem um temporizador de 2 s nessa tela que chama a rotina dos defeitos. No fio, `STATO_DIAGNOSI` foi lido 3668 vezes e `ABIL_DIAGNOSI`, 3 (`docs/progbase/protocolo/vetores.md:45-46`).
- **Menor conserto, só texto:** título "Nenhum defeito na leitura feita ao conectar" e, no cartão, "Lido ao conectar". Com defeito, dizer o mesmo no cartão.
- **Conserto completo, para o Téo decidir:** reler o endereço 0x001D ao abrir o Diagnóstico. É só leitura, mas mexe no Kotlin.
- **Teste:** com registro zerado, o topo diz que a leitura foi feita ao conectar.

## CORRIGIR

1. **"85% do tempo de motor no gás" aparece como fato.** O manual (`manual-2.16.4C.txt`, "Operating times") diz que os dois tempos são contados em separado, em terços de hora, e podem ser zerados. Isso sustenta a proporção. Mas a unidade não foi provada nesta central, e o contador parcial de gás (4483) é maior que o total (3031), sem explicação. Texto sugerido: "Cerca de 85% do tempo no gás, segundo os contadores da central".
2. **WebView sem `:has` (anterior à versão 105).** O Diagnóstico não depende dele. Em Ferramentas › Outras, a 1280×720, a lista aberta com 44 itens cobre 597 px dos cartões de baixo. A 640×360, não cobre. Conserto: pôr uma classe na grade em vez de `:has`.

## OPCIONAL

- WebView sem `inset` (anterior à 87): o resumo aparece, mas os Detalhes ficam com 46 px de largura. O app já usava `inset` em 7 lugares.
- "A central vigia 7 itens" aparece duas vezes, no topo e no cartão.

## Pontos de ataque que resistiram

| Ataque | Resultado |
|---|---|
| Verificações não lidas, recusadas ou zeradas | "Ainda não sei" e "—" |
| Byte 256 ou negativo, texto, 4 ou 6 bytes | Desconhecido, nunca "nenhum defeito" |
| Dado da conexão anterior | O cofre só devolve a sessão atual; sem cabo, pede o cabo |
| Nomes dos defeitos | Os 19 batem com a tabela da evidência. A posição 7 sem confirmação fica sem nome. |
| Testes afrouxados | Não. Saíram os que cobravam "Tudo certo" e a série no resumo; os novos são mais rígidos. Os demais arquivos de teste vieram da branch do Téo. |

**Limite dos nomes:** conferi a tabela contra a evidência e os textos do programa. Não refiz a leitura do executável que define a posição de cada um. O original apaga alguns nomes conforme o modelo da central, e nenhum defeito real foi visto ligado.

**Dependência:** nesta branch, os defeitos só são lidos no aparelho do carro. Para os demais, é preciso juntar o `876d2781` do Bento; antes disso, a tela diz "Ainda não sei".

## Testes

- `saude-central` e `diagnostico-leigo`: 31 de 31.
- Telas: 666 passaram e 18 falharam, os mesmos totais que o Téo informou. Python: 7 falhas e 2 erros. Não rodei a base; a comparação é do Téo.
- WebView antiga: simulada tirando essas regras do CSS, não com uma versão antiga de verdade.
