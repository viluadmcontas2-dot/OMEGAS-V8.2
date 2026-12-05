# Reconciliação — 05/12/2026

Executado em `reconc`, comparando `origin/OMEGASCANONICO` (`108fc910`). A cópia temporária da base foi extraída dentro de `reconc` e removida ao concluir. Nenhum transporte ou comando da central foi acessado. Build sem instalação do APK.

## Conflitos resolvidos

| Arquivo | Regra aplicada |
| --- | --- |
| `app/src/main/assets/ui/styles-responsivo.css` | Manter aditivamente `.painel-derivado`, `.curve-point-picker` e o ajuste de quatro colunas; usar `.derivado` na regra de borda. |
| `tests/ui/autocal-test-sensitivity.test.cjs` | As duas variantes passaram (12/12 mutantes); desempate do brief: manter HEAD, que transfere a classe ativa ao reordenar. |
| `tests/ui/multirresolucao.test.cjs` | Matriz de HEAD (17 casos, DPR 2/3 e fonte 130%) mais verificações de ícones decorativos; timeout 120.000 ms. Playwright indisponível, teste pulado; inspeção do código confirmou os dois conjuntos. |
| `docs/grafo/PRODUCAO.md` e `docs/grafo/producao.json` | Arquivos gerados: regenerados com `python3 tools/grafo_producao.py` (426 testes, 690 ligações de cobertura). |
| `app/src/main/assets/ui/components/advanced.js` | Manter atualização da queda ao vivo e leitura separada do ajuste. Só `closest('button')` pode acionar; título/descrição ficam inertes. Unidade do ajuste apresentada como `bruto` enquanto não confirmada. |
| `app/src/main/java/com/omegas/prohub/ecu/Mp48Protocol.kt` | Combinar a leitura assinada de RPM e os campos derivados adicionais de telemetria, mantendo compatibilidade com o painel. Mudança somente de código local; nenhum acesso à ECU. |

## Verificação

- Build final: `bash tools/local/build.sh` — **BUILD SUCCESSFUL**, 53,1 s; APK de depuração gerado localmente, 5.358.088 bytes, SHA-256 `54570574367db2abc4b374b966a5d2a7124dd894e309b0a3b820176daf0e7196`. Não instalado.
- Suíte final (`node --test tests/ui/*.test.cjs`): **659 testes, 511 passaram, 0 falharam, 147 pulados, 1 TODO**. Os pulos incluem os testes de navegador sem Playwright. A falha encontrada no toque do cartão foi corrigida para exigir toque no botão; o teste focado passou. A verificação da barra ao vivo passou 12/12 após restaurar o cartão separado do ajuste.
- Base (`108fc910`): **635 testes, 494 passaram, 0 falharam, 140 pulados, 1 TODO**. O mesmo TODO de `leveza-orcamento.test.cjs` registra 63 seletores CSS sem uso em ambos os estados; portanto não é falha nova.
- `git diff --check` e `python3 -B tools/grafo_producao.py --check`: passaram. Conflitos sem resolução restantes: nenhum.

## Ainda pendente

A instrução da sessão proíbe `git merge`; portanto não iniciei `git merge --no-ff lab/obd-crossref` nem finalizei o merge já aberto com commit. As resoluções da integração em andamento estão staged. Próximo passo: autorização para executar/finalizar os merges pedidos pelo brief; então repetir build e suíte após a integração final.
