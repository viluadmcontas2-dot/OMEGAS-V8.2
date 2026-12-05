# OMEGAS — contrato operacional
Este arquivo guarda só o mandato, as travas, um mapa do código e fatos já provados. Estado vivo: `docs/handoff/PENDENTE.md`. Regras completas: `docs/REGRAS-DO-DONO.md`.

## Mandato do dono (2026-12-05) — vence qualquer documento antigo

- Missão: fechar o OMEGAS 8.2, o app de regulagem de GNV mais eficiente, autônomo e inteligente, e o mais fácil para um leigo. Escopo de features fechado.
- **Preferências antigas de UI e de processo estão REVOGADAS.** Telas existentes (AutoCal, Refino, Ajuste local, Ajuste global, Ferramentas) podem ser refeitas, a navegação reorganizada, os botões reposicionados; testes focados podem rodar localmente. Onde o repo disser o contrário, este mandato vence.
- Critério: menos toques > menos ida-e-volta > mais clareza para o leigo > estética. Cada função se autoexplica em linguagem leiga ("central", "giros do motor").
- Toda mudança de tela leva PNG antes/depois no PR; multiresolução só paisagem (640×360 até ultrawide) com PNG por rota × viewport. Zero APK durante a missão.

## Autoridade e boot

- **GitHub remoto é a autoridade técnica do OMEGAS.** Antes de escrever e antes de concluir: resolver HEAD remoto de `OMEGASCANONICO` (branch canônica e padrão do GitHub), reconciliar movimento concorrente, nunca sobrescrever trabalho alheio. Runtime local/MMMACHINE pode testar ou inspecionar o SHA remoto exato, mas não é fonte de autoridade.
- Boot obrigatório: `AGENTS.md` → `docs/REGRAS-DO-DONO.md` → `docs/handoff/CONTEXTO-DO-DONO.md` → `docs/handoff/PENDENTE.md` → `docs/produto/lacunas-por-tela.md` → `docs/grafo/PRODUCAO.md`; histórico em `PROJECT.md`, `STATUS.md`, Spec Kit ativo e WorkUnit ativa. Tudo isso é CONTEXTO e EVIDÊNCIA, não restrição de UI. Use `graphify query "<termo>"` antes de varrer código.

## Método

`@Codex Engineering Guardrails` + Superpowers aplicável. Mudança de comportamento: `evidência → RED válido → correção mínima → GREEN focado → revisão do diff → CI remota no SHA`, com EV-id. Não chamar de PASS o teste que não exercitou o comportamento.

**Gate global de realidade** (tudo que depende de central/MP48/telemetria): teste estático é apoio, não prova. Cadeia: `corpus real → replay determinístico → bridge → WebView renderizado → PNG`. Hipótese (INFERIDO) nunca aparece como fato na tela. Validação física só com a central real e o dono.

## Travas que NÃO caem (cada uma tem teste)

- O app nunca grava sozinho: escrita = toque + ACK + leitura de volta. O D1 só SUGERE (`d1_decision`, modo SOMBRA ou DESLIGADO). Evidência: `docs/evidence/2026-10-16-evidencia-arrancada-e-automatch.md`.
- Curva K entre 0,8 e 1,8 (`KFactorProtocol.MAX_WRITE_FACTOR`); Mapa K > 200 ⇒ K ≤ 1,5. Testes: `app/src/test/java/com/omegas/prohub/calibration/KFactorManualPlannerTest.kt`, `app/src/test/java/com/omegas/prohub/autocal/AutoMatchKFactorDraftTest.kt`, `tests/ui/curva-k-arrasto.test.cjs`.
- `reset-nunca-pausa-aprendizado`: após qualquer reset, `AUTO_CAL_ENABLE` é religado até leitura de volta = 1, mesmo em timeout/NAK. Testes: `app/src/test/java/com/omegas/prohub/autocal/ResetNuncaPausaAprendizadoTest.kt`, `tests/test_reset_nunca_pausa_aprendizado.py`.
- `RESET_ALL` não é exposto; só o reset do GNV (`02 24 04 02`), com backup antes e leitura de volta.
- Comprovar, não esconder (dono, 2026-12-05): nenhuma hipótese apresentada como fato; cada efeito na tela é comprovado ou tem fonte e certeza em linguagem clara. Texto objetivo e didático; o app se autoexplica.
- Desconhecido = "—", nunca 0. "Gravado" só com leitura de volta igual. Erro de transporte ≠ erro da central. Decisão por evidência, nunca por relógio.

Comportamento atual com teste, revisável pelo mandato (não é trava): `autocal-sem-leitura-anterior` (`tests/ui/autocal-sem-leitura-anterior.test.cjs`); 1 toque sem janela com Desfazer no cartão (`tests/ui/anti-apagao-toque-real.test.cjs`).

## Fatos de campo (dono, 2026-10-13/14)

- Curva K de volta a 1,0 só é perigosa com correção grande (~1,5): acima de 14,1 V o GNV desliga. Correção grande vai para o Mapa K (~220), curva fica neutra. Avisar antes de resetar a curva só quando longe de 1,0.
- Curva K → Mapa K por rotina própria (`app/src/main/assets/ui/core/curve-to-map.js`, `app/src/main/assets/ui/core/balance-runner.js`): relê, propõe, grava mapa e depois curva neutra, cada etapa com ACK + leitura de volta. Teste: `tests/ui/curva-k-para-mapa-k.test.cjs`.
- Sessões reais do dono (Drive OMEGAS/Sessoes Uteis): corpus compacto em `tests/fixtures/sessoes-uteis/`, carregador `tools/sessoes/corpus.py`.
- Barra do topo persistente (`app/src/main/assets/ui/components/live-bar.js`): tensão (byte 19 do `48 01` ÷ 16, escala provisória), pressão, injeção de gasolina, giros. Teste: `tests/ui/global-live-bar.test.cjs`.

## Mapa do código (entrada → teste)

| Assunto | Entrada | Teste |
|---|---|---|
| Refino | `app/src/main/java/com/omegas/prohub/autocal/RefinementAutopilot.kt`, `app/src/main/assets/ui/screens/refino.js`, `app/src/main/assets/ui/core/map-fix.js`, `app/src/main/java/com/omegas/prohub/autocal/StallWatch.kt` | `tests/ui/map-fix.test.cjs`, `tests/ui/refino-mesmo-grafico.test.cjs`, `app/src/test/java/com/omegas/prohub/autocal/StallWatchTest.kt` |
| AutoCal (paridade com o original) | `app/src/main/assets/ui/screens/autocal-original.js`, `app/src/main/assets/ui/screens/autocal-cockpit.js` | `tests/ui/autocal-original-parity.test.cjs` |
| Global × local | `app/src/main/java/com/omegas/prohub/autocal/EquivalenceAttribution.kt`, `app/src/main/java/com/omegas/prohub/autocal/LocalMapPlanner.kt` | `tests/test_rpm_residual_replay.py` |
| Mapa K manual | `app/src/main/java/com/omegas/prohub/calibration/MapKManualPlanner.kt`, `app/src/main/assets/ui/screens/map.js` | `tests/ui/mapa-k-ajuste-local.test.cjs` |
| Telemetria e ponte | `app/src/main/java/com/omegas/prohub/service/TelemetryForegroundService.kt`, `app/src/main/java/com/omegas/prohub/web/HubJavascriptBridge.kt` | `tests/test_governance_contract.py` |
| Porta de gravação | `app/src/main/assets/ui/core/write-gate.js` | `tests/ui/*.test.cjs` |
| Layout sem rolagem | `app/src/main/assets/ui/screens/` | `tools/ci/sem_rolagem_abas.cjs` |

Verificação: `node --test tests/ui/*.test.cjs` · `python3 -B -m unittest discover -s tests -p "test_*.py"` · `python3 -B tools/run_checks.py` · `sh ./gradlew testDebugUnitTest lintDebug`.

## Fatos já provados (não reabrir)

| Pergunta | Resposta | Onde |
|---|---|---|
| A central zera os contadores no `RESET_ALL`? | Sim, na hora. | `docs/reverse/PROGBASE-LOGNOVO-RESET-2026-10-12.md` |
| O residual por RPM separa curva global de Mapa K? | Replay causal feito. | `docs/evidence/2026-10-13-sessaoutil-rpm-residual-investigation.md` |
| Modos da ação AutoCal `02 24 04 <modo>`? | 1 gasolina, 2 GNV, 4 Reset all (K=1,0), 8 automatch manual. | PROTOCOLO-LANDI `17`, `23`; `docs/evidence/2026-10-13-autocal-original-vs-omegas.md` |
| Protocolo serial AEB e conversa da tela AutoCal? | Documentado do ProgBase.exe, Portmon e capturas reais. | repositório PROTOCOLO-LANDI (00-LEIA-ME.md, 12-MAPA-OPCODES.md, 17–23) |

Ordem de consulta: `docs/mapa-de-fontes/MAPA.md` → `docs/reverse/` → PROTOCOLO-LANDI (só o arquivo do assunto) → ProgBase.exe por último. Byte de comando que vá para o código é confirmado no log real.

## Fronteiras

- Classes de comando da central (`UsbSerialManager`, `ResponseDrivenEcuEngine`, `AutoCalProtocol`, `KFactorManager`, `KWriteManager`, `AutoCalNativeActionManager`): correções de segurança e de robustez entram com teste RED→GREEN; bytes de comando só mudam com prova no fio.
- Alvo que não roda aqui (central, programa Windows): skill `.claude/skills/emular-por-observacao/SKILL.md`.
- Agentes em paralelo só com arquivos disjuntos, um PR por lote. Cota acabando: atualizar `docs/handoff/PENDENTE.md` com o próximo passo exato.
- APK: zero durante a missão. No fim, prévias PNG + docs/fechamento/RELATORIO-FINAL.md; o dono aprova e só então `.github/workflows/apk.yml`.
