# Caio, Raul e Iara: julgamento de 2026-12-25

| Entrega | Veredito |
|---|---|
| Caio `677f2621`, cabo que sai e volta | **APROVADO** |
| Raul `562acbbc`, trava da Curva K | **REPROVADO, volta 1**: um bloqueio |
| Iara `6e56c8d6`, prova da superfície | **APROVADO**: a prova é honesta, e a ideia reprovou |

Nada foi testado em carro ou celular.

## Raul: REPROVADO

### BLOQUEIA: o "Desfazer" pode gravar os valores de outra central

- **Caso:** a gravação para no meio na central A. O app fecha. Depois, o mesmo celular lê a central B.
- **Simulação na tela dele** (`curve.js`), com pendência de A e curva de B: a tela disse "Gravei só uma parte: 0 de 3" e ofereceu Desfazer. Um toque pediu para gravar na B os valores antigos da A.
- **Na mesma central também acontece:** se a curva mudar depois por outro motivo, a tela culpa a gravação interrompida.
- **Causa:** `k_factor_pending.json` guarda só `{ponto, antes, alvo}` (`KFactorManager.kt`, `rememberAttempt`). Nada diz de qual curva veio.
- **Menor conserto:** guardar também a curva inteira de antes. Na leitura seguinte, se um ponto fora do lote estiver diferente, não mostrar Desfazer e dizer: "A curva mudou desde a gravação que parou. Confira antes de mexer."
- **Teste:** pendência de A com curva de B não oferece Desfazer e não afirma "gravei só uma parte".

### CORRIGIR

1. **Arquivo de pendência com formato errado trava a leitura.** Um JSON válido com ponto sem `index`, ou com índice 30, faz `resolvePending` falhar dentro de `readCurve`. A leitura da curva passa a falhar sempre. É improvável, porque a gravação do arquivo é atômica. Conserto: `loadPending` valida os pontos e trata formato inválido como ausente. Visto no código, não executado.
2. **Falta a trava no sentido contrário. Já existia antes do Raul.** Com a curva em 1,7 e o mapa até 190, o app aceita subir uma célula para 210: `KWriteManager.startBatchWrite` só confere o limite de 255. O resultado é mapa acima de 200 com curva acima de 1,5. Conserto: antes de subir célula acima de 200, reler a curva e recusar se algum ponto passar de 1,5. O Téo decide quem faz; precisa fechar antes do APK. Visto no código, não executado.

### Resistiu

- **Gravar sem passar pela trava:** só `executeBatch` escreve a curva, e a trava vem antes do primeiro quadro.
- **Mapa velho:** ele é relido na central; sem leitura, recusa.
- **"Gravado" sem leitura igual:** não achei caminho.
- **Regravar sem toque:** só a repetição única dos pontos que não conferiram, que já existia e faz parte do mesmo toque.
- **Arquivo cortado:** é ignorado; perde-se o aviso, mas nada é gravado.

## Caio: APROVADO

| Ataque | Resultado |
|---|---|
| Laço rápido | Entre tentativas há 2 s ou mais. Recusa e espera não geram novo aviso. |
| "Não" da pessoa confundido com cabo solto | Só vale como "não" se o aparelho está presente e o cabo não saiu |
| Leitura presa após a volta | A queda devolve o direito de reabrir; o núcleo segue perguntando, com espera de até 5 s |
| Sessão antiga misturada | Cada porta tem seu ouvinte, e o aviso da porta velha é ignorado. A resposta confere a sessão. |
| Gravação cortada pelo cabo | Termina em erro ou "sessão mudou"; não segue na porta nova |
| Dois pedidos de conexão | São feitos um por vez; o segundo aproveita a porta aberta |
| Bateria com a chave desligada | Perguntar sem resposta não renova o bloqueio de sono, que vence em 10 min |

**Os 2 contratos Python não afrouxaram.** Um deixou de citar uma função que saiu. O outro agora exige desconexão e proíbe reabrir a porta na mesma sessão.

**Limite:** os testes novos cobrem as decisões isoladas e o texto do código. Nenhum exercita o Android com um cabo real. Falta tirar e pôr o cabo no carro, também durante uma gravação.

## Iara: APROVADO

- **O portão veio antes:** está no plano da equipe, commit `1b70a084`, 17:07:52Z. O resultado é de 17:11:24Z, com os mesmos critérios. Os detalhes extras do protocolo entraram junto com o resultado, então a ordem deles não dá para provar.
- **O teste está fora do treino:** a sessão testada é excluída do próprio treino.
- **Repeti a conta:** 1,25 vez de cobertura (precisava de 1,5) e 3 de 26 sessões pioraram.
- **Conferência extra:** tirei os dois pacotes crus e excluí do treino toda sessão com o mesmo final de nome. Deu 1,25 vez de novo.
- Nada mudou no app.

## Testes

CI de Caio e Raul comparada com a base `984a5bad`: mesmas falhas nos três.

| Grupo | Falhas na base, no Caio e no Raul |
|---|---|
| Kotlin | 1, `PrivateSessionArchiveTest` |
| Python | 1, `test_clean_ui_contract` |
| Telas | 6, tela do anti-apagão |

A CI do Python e das telas para no primeiro grupo que falha, então pode não ter rodado tudo. Rodei à parte os testes da Curva K do Raul: 58 de 58.
