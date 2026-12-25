# Fechar o escopo do OMEGAS 8.3.2 — plano

> For agentic workers: REQUIRED SUB-SKILL: superpowers:subagent-driven-development.

**Goal:** o leigo entende e regula sem estudar; o app lê tudo que a central entrega de forma comprovada; testes verdes.

**Architecture:** app Android com UI em JS puro (`app/src/main/assets/ui`, namespace `root.OmegasUi`), Kotlin nativo (`app/src/main/java/com/omegas/prohub`), ponte `OmegasAutoCal`/`OmegasNative`. Sem framework, sem dependência nova.

**Tech Stack:** Kotlin, JS ES2020, node:test + Playwright, unittest Python.

**Spec:** `AGENTS.md`, `docs/REGRAS-DO-DONO.md`, `docs/evidence/2026-12-25-registro-de-defeitos-da-central.md`. Prioridade do dono: experiência do usuário primeiro; onde há vários parâmetros, reduzir a Baixo/Médio/Alto.

## Global Constraints

- O app nunca grava sozinho: escrita = toque + ACK + leitura de volta. "Gravado" só com leitura de volta igual.
- 1 toque = ação feita, sem janela de confirmação, com Desfazer.
- Curva K entre 0,8 e 1,8; Mapa K > 200 ⇒ K ≤ 1,5. `RESET_ALL` não é exposto. `reset-nunca-pausa-aprendizado` vale.
- Nenhum byte de comando novo de escrita. Leituras só com `09`/`29`/`0A`/`2A`.
- Desconhecido = "—", nunca 0. Nenhuma hipótese apresentada como fato; o que não for comprovado não aparece.
- Decisão por evento, nunca por relógio: não criar `setInterval`, `setTimeout` de decisão nem constantes de tempo.
- Texto leigo em português: "central" (não ECU), "giros do motor" (não RPM solto), nunca "ciclo", nunca inglês técnico. Frases curtas.
- Só paisagem, de 640×360 até ultrawide; sem rolagem na visão principal; alvo de toque ≥ 44 px.
- Nunca enfraquecer, pular ou apagar teste para ficar verde. Atualizar a expectativa de um teste só quando a mudança do dono (6ª aba Diagnóstico; 5 campos do anti-apagão visíveis) a tornou antiga, e dizer isso no relatório.
- Repositório PÚBLICO: nenhum nome, e-mail, aparelho, placa ou dado pessoal.
- Zero APK. Sem dependência nova. Menor mudança completa; reutilizar o que existe.
- Não tocar em: USB (`UsbSerialManager`), DiarioStore, tela AutoCal guiada (PRs #211, #212 e #213 abertos).
- Todo commit termina com:
  `Co-Authored-By: Claude Opus 5.6 <noreply@anthropic.com>`
  `Claude-Session: https://claude.ai/code/session_01W33c14vajpmnEcW5NTv56j`
- Não fazer push.

## Como testar

- JS focado: `node --test tests/ui/<arquivo>.test.cjs`. Testes geram PNG em `docs/evidence`: antes de commitar, `git checkout -q -- docs/evidence && git clean -fdq docs/evidence/` tomando cuidado para manter arquivos `.md` novos já commitados.
- JS completo: `bash /tmp/claude-0/s/942683940375/scratchpad/js.sh` (lista só as falhas).
- Python: `python3 -B -m unittest discover -s tests -p "test_*.py"`. Grafo: `python3 -B tools/grafo_producao.py`.
- Kotlin: `ANDROID_HOME=/tmp/claude-0/s/942683940375/scratchpad/android-sdk sh ./gradlew testDebugUnitTest --tests '<Classe>'`.

### Task 1: Botões de gravação voltam a funcionar

**Files:** investigar em `app/src/main/assets/ui/app.js`, `components/advanced.js`, `screens/map.js`, `core/volta-gasolina.js`, `core/write-gate.js`; testes existentes.

Falham hoje, com possível regressão real no fluxo de gravação: `tests/ui/ferramentas-grupos.test.cjs:122` (2×), `tests/ui/volta-gasolina-toque.test.cjs:17` (2×, o Desfazer não aparece), `tests/ui/ux-fluxo-toque.test.cjs` (3× e `:158`, toque duplo grava 0 quadros em vez de 1).

- [ ] Rodar os três arquivos e registrar o RED.
- [ ] Achar a causa raiz comparando com `origin/OMEGASCANONICO` (653 testes verdes lá): `git diff origin/OMEGASCANONICO...HEAD -- <arquivo>`.
- [ ] Corrigir a causa no código da tela, não no teste.
- [ ] GREEN nos três arquivos e nos demais testes de gravação (`grep -l "Desfazer\|undo" tests/ui/*.cjs`).
- [ ] Commit `fix(ui): <causa em português>`.

### Task 2: Contratos de tela, linguagem e Python verdes

**Files:** `core/router.js`, `core/anti-apagao-valores.js`, `core/ferramentas-grupos.js`, `screens/*.js`, CSS em `app/src/main/assets/ui`, `docs/grafo/*`, testes citados.

Falham hoje. JS: `ferramentas-sem-rolagem`, `multirresolucao:35`, `anti-apagao-valores-didatico` (6×), `anti-apagao-valores:30`, `copy-sem-ambiguidade:14`, `ferramentas-copy-efeito:36`, `linguagem-leiga:130` (3×), `navegacao-sem-rota-morta:23`, `e2e-navegacao` (3×). Python: `test_omegas_autocal_progbase_parity_matrix`, `test_ux_didactic_expansion_contract`, `test_clean_ui_contract`, `test_grafo_producao` (2×), `test_mp48_k_map_axes_contract.test_ui_consumes_axes_returned_by_ecu_read`, `test_seguranca_privacidade_contract.test_manifest_minimo`, `test_sem_tempo_como_gatilho` (2×).

Decisões:
- Diagnóstico fica como 6ª aba (mudança intencional do dono). Ordem das rotas: `['autocal','refino','map','curve','diagnostico','sessions','tools']`; abas visíveis: autocal, refino, map, curve, diagnostico, tools. Atualizar só a expectativa dos testes de navegação.
- Os 5 números continuam visíveis em "Avançado". Unidade dos campos 1, 3 e 4: `giros` com a frase "a cada 2 voltas do motor"; nunca "ciclo". Rótulo do campo 0: "Rotação máxima para agir" sempre completo; aba curta "Giro máx. p/ agir". Efeito dos campos 1 a 4 não é comprovado no carro: `effect: null` e mostrar "Efeito não comprovado no seu carro" onde hoje há afirmação; o rótulo do original pode ser citado como "Nome no programa original".
- Permissões novas no `AndroidManifest.xml`: se uma função do app usa a permissão, atualizar a lista do teste com o motivo em comentário; se ninguém usa, remover do manifesto.
- Relógios novos (`setInterval`/constantes de tempo): trocar pelo agendador existente `core/scheduler.js` ou por evento. Se for atualização visual pura já coberta pela regra do teste, seguir a exceção documentada no próprio teste.
- Regenerar `docs/grafo` por último.

- [ ] RED registrado; corrigir grupo por grupo; GREEN; `js.sh` completo com 0 falha; Python com 0 falha.
- [ ] Commits pequenos por assunto.

### Task 3: Ler tudo que a central entrega (Kotlin, só leitura)

**Files:** Modify `autocal/LabCatalog.kt`, `autocal/EcuParameterSnapshot.kt`, `service/TelemetryForegroundService.kt:214`; Test `autocal/EcuParameterSnapshotTest.kt`.

**Produces:** `param_snapshot` e `getAdvancedParams()` passam a trazer, para todo aparelho, as chaves do LabCatalog (`STATO_DIAGNOSI`, `ABIL_DIAGNOSI`, `ACTION_DIAGNOSI_L0..2`, `SERIAL_NUMBER`, …) no mesmo formato `{address,state,values}`.

- [ ] RED: teste `leitura completa vale para todo aparelho`: `CATALOG` contém `STATO_DIAGNOSI` (0x001D, VECTOR, 5×u8), `ABIL_DIAGNOSI` (0x001C) e `SERIAL_NUMBER`; pedido de `STATO_DIAGNOSI` = `29 1D 00 46`; decode de 5 zeros = `[0,0,0,0,0]`; `GROUPS` = `CATALOG` sem depender de interruptor; nomes sem repetição; grupos de 1 a 20.
- [ ] Remover o interruptor `LabCatalog.enabled` e a linha do serviço que o liga por arquivo. `CATALOG` hoje congela antes de o interruptor ligar: `GROUPS` vira `val` única. Os grupos do LabCatalog ficam por último, para nada importante esperar por eles.
- [ ] Conferir se `lab/obd.enabled` tem outro uso (OBD) e NÃO mexer nesse outro uso.
- [ ] O teste que exige `none { address == 0x0098 }` quer dizer "não ler a pressão da família LR ali". Trocar por: o único item em 0x0098 chama `TINJ_FILTRO`, 8×u16.
- [ ] Não incluir 0x00E3, 0x0158 e 0x0159: a central respondeu com tamanho diferente do catálogo. Comentar o motivo em uma linha.
- [ ] Trocar o comentário do LabCatalog: provado no carro em 29/11 (257 leituras OK, `docs/lab/_saida_codex2/registros_decodificados.md`).
- [ ] GREEN com Gradle; commit `feat(leitura): ler para todos o que a central entrega`.

### Task 4: Defeitos guardados e uso do gás, em português

**Files:** Create `core/saude-central.js`; Modify `index.html` (script), `components/advanced.js`/`components/painel-derivado.js`; Delete `core/catalogo-leitura.js`; Test `tests/ui/saude-central.test.cjs`.

**Consumes:** `getAdvancedParams().params[NOME] = {state, values}`.
**Produces:** `OmegasUi.SaudeCentral.resumo(params) -> { estado: 'desconhecido'|'sem_defeito'|'com_defeito', titulo, texto, defeitos: [{posicao, nome, oQueFazer}], verificadas: number|null, usoGasPct: number|null, serie: string|null }`.

- `STATO_DIAGNOSI` precisa ter `state === 'OK'` e 5 inteiros de 0 a 255; senão `desconhecido`, título "—".
- Nomes por posição: tabela do arquivo de evidência, em palavras leigas (4 = "Sensor de pressão do gás", 0 = "Injetores de gás" …). Posição sem nome = `Defeito nº N, sem nome conhecido`.
- `oQueFazer`: uma frase segura e genérica por peça ("Confira o conector e o fio de …"). Não afirmar causa.
- Sem defeito: título "Nenhum defeito guardado", texto "A central vigia N itens." com N = bits ligados de `ABIL_DIAGNOSI`; sem essa leitura, omitir a frase.
- Uso: `usoGasPct = round(100*TEMPO_GAS/(TEMPO_GAS+TEMPO_BENZINA))`; soma 0 ou leitura ausente = null. Texto "85% do tempo de motor no gás". Nunca mostrar horas.
- `serie`: ASCII imprimível de `SERIAL_NUMBER`, só na tela.
- Em Ferramentas › Outras: trocar a lista de 182 nomes sem valor por uma seção recolhida "Tudo que a central informa", gerada das chaves de `params`: nome, valores ou "—". Sem catálogo duplicado.
- [ ] RED: `[0,0,0,0,0]`; `[16,0,0,0,0]` → "Sensor de pressão do gás"; `[0,0,2,0,0]` → posição 17 sem nome; NACK → desconhecido; `3031/548` → 85; soma 0 → null; valor hostil escapado no HTML.
- [ ] Implementar, GREEN, `leveza-orcamento` e `linguagem-leiga` verdes; commit.

### Task 5: Baixo / Médio / Alto

**Files:** Modify `core/anti-apagao-valores.js`, `core/volta-gasolina.js`, `components/advanced.js`, CSS; Test `tests/ui/niveis-simples.test.cjs`.

**Produces:** `AntiApagaoValores.NIVEIS`, `AntiApagaoValores.nivelDe(values)`, `VoltaGasolina.NIVEIS`, `VoltaGasolina.nivelDe(model)`.

- Anti-apagão, só o campo 0: Baixa 1400, Média 1600 (fábrica), Alta 1800. Texto por nível: "viu 15 de 20 apagões", "viu 19 de 20", "viu 20 de 20", e que acionamentos à toa sobem (152, 187 e 222 por hora). Fonte `docs/progbase/bins/limiares-em-movimento.md`; dizer "nos registros deste carro"; não dizer que evita apagão.
- Tocar num nível chama o fluxo existente `vals.ask('level', {0: valor}, usb)` (mesma escrita, ACK, releitura e Desfazer). Os outros 4 números não mudam. Valor diferente dos três = "Personalizado". Valor desconhecido = botões desligados com o motivo.
- Os 5 cartões com − / + ficam em "Avançado", recolhido.
- Volta à gasolina: Baixa 1000 mbar, Média 1250, Alta 1500, sempre com o valor em bar à vista; mesmo `voltaSend` existente; ajuste fino em "Avançado". Dizer "volta mais tarde / mais cedo para a gasolina".
- [ ] RED com Playwright no padrão de `tests/ui/volta-gasolina-toque.test.cjs`: um toque em "Alta" manda só o índice 0 = 1800; preserva [1..4]; Desfazer aparece depois da releitura; personalizado; sem cabo.
- [ ] Implementar, GREEN em todos os `anti-apagao*`, `volta-gasolina*`, `ferramentas*`; commit.

### Task 6: Diagnóstico que responde "está tudo bem?"

**Files:** Modify `screens/diagnostico.js`, CSS; Test `tests/ui/diagnostico-leigo.test.cjs`.

**Consumes:** `OmegasUi.SaudeCentral.resumo`.

- Topo: uma resposta grande: "Tudo certo" / "Atenção: …" / "Conecte o cabo da central", com UMA frase do que fazer agora. "Tudo certo" só com leitura real: sem defeito guardado e sem alerta ativo. Sem leitura = "Ainda não sei".
- Abaixo, no máximo 4 cartões curtos: defeitos guardados, uso do gás, alertas do momento, conexão.
- Todo o resto (qualidades, regimes, glossário, configuração OBD, evidência) em um `<details>` "Detalhes técnicos", fechado.
- Remover os textos "Antigravity", "patch", "MUL_ACT 0x0161" e "Par 1:1" da visão do usuário. Sem rolagem na visão principal em 640×360, 800×480 e 1280×720.
- Atualização automática não pode fechar os detalhes abertos nem perder o texto digitado.
- [ ] RED, implementar, GREEN; commit.

### Task 7: Primeiro uso, cabo solto e telas apertadas

**Files:** Modify `app.js`/`index.html`, `screens/map.js`, `screens/sessions.js`, CSS; Test `tests/ui/primeiro-uso.test.cjs`.

- Sem cabo: um cartão único "Conecte o cabo da central" com um passo por linha, no lugar dos vazios repetidos em Refino, Mapa K e Curva K. Reusar componente existente se houver. Não tocar na tela AutoCal (PR #212).
- Mapa K: rótulos das linhas inteiros em 1280×720, 800×480 e 640×360; sem corte e sem transbordo lateral.
- Mapa K: no ajuste local, atalhos "Menos gás / Mais gás" × "Pouco / Médio / Muito" = 2% / 4% / 6% sobre as células selecionadas, usando o rascunho existente; mostra antes → depois e só grava com o botão Gravar já existente; respeita os limites do planejador.
- Exportar sessão: mostrar "Salvo em …" com o caminho que a ponte devolver; sem caminho, "Salvo" só se a ponte confirmar.
- [ ] RED, implementar, GREEN; commit.

### Task 8: Documentos dizem a verdade

**Files:** `docs/SOMENTE-LEITURA.md`, `docs/handoff/FINALIZACAO-OMEGAS-8-2.md`, `docs/produto/lacunas-por-tela.md`, `docs/handoff/PENDENTE.md`, `docs/EXPORT-SESSOES.md`, `docs/progbase/COBERTURA.md`, `docs/grafo/*`.

- Conferir no código se `EcuSomenteLeitura` bloqueia escrita. Se não bloqueia, corrigir a frase nos dois documentos e contar isso no relatório.
- Lacunas: marcar o que as tarefas fecharam (com arquivo de teste) e o que segue aberto e por quê: zerar defeitos e escrever "quando o gás entra" (sem quadro no fio), horas de uso (unidade não provada), 0x00E3/0x0158/0x0159, validação no carro.
- `PENDENTE.md`: próximo passo exato.
- [ ] Python e grafo verdes; commit `docs: …`.
