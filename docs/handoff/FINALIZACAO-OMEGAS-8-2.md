# Finalização — Ômegas 8.2 (Consolidado de Auditoria, Higienização e Próximos Passos)

Data de consolidação: **2026-12-10**  
Branch de referência: `OMEGASCANONICO` (HEAD `ce3ad6f15f0c01f1d9c87dfc6c9fbee7c9a27e2d`)  
Branch de trabalho criada para consolidação: `chore/finalizacao-omegas-8-2`

---

## 1. Estado Verificado na Branch Canônica (`OMEGASCANONICO`)

* **Marco base:** PR #206 (`[Revisão] reconciliação master de 2026-12-05 (#202 + #204 + OBD + USB + anti-apagão)`), mesclado em `05/12/2026` no commit `ce3ad6f15f0c01f1d9c87dfc6c9fbee7c9a27e2d` com **12/12 check runs verdes** (Kotlin/JVM, JavaScript/Chromium, Contratos Python, Android lint, grafo e `build_and_test`).
* **Trava de escrita na central (`EcuSomenteLeitura.kt`):** Ativa no transporte; bloqueia opcodes de escrita e atuação (`0x02` reset/automatch/atuação, `0x12–0x15` `SetNumber`, `0x31–0x37` `SetVector`) e veta `Mode 22` (UDS) e `Mode 09` (VIN) no OBD.
* **Contratos de gravação e readback (`KFactorManager.kt`, `KWriteManager.kt`, `V7JavascriptBridge.kt`):**
  * Status publica `"Conferindo na central"` (`readbackValid = false`) no ACK e só promove para `"Gravado"` (`readbackValid = true`) após confirmação de leitura de volta.
  * `V7JavascriptBridge` revalida `unsafeCalibrationWriteReason(service)` antes de iniciar e antes de cada bloco interno do Mapa K.
* **Proteção contra toque acidental (`advanced.js`):** Apenas o toque no interruptor `[data-adv-switch]` dispara ação/gravação; toques em título/descrição são inertes.
* **Persistência atômica (`AtomicJsonFile.kt`):** Escrita em arquivo temporário + `fd.sync()` + substituição atômica, preservando `.bak` íntegro e isolando arquivos inválidos em `.corrupt`.

---

## 2. Higienização Executada no GitHub

* **PRs fechados como já integrados via PR #206 (`ce3ad6f1`):** `#190`, `#199`, `#201`, `#202`, `#204`.
* **PRs fechados como obsoletos/redundantes:** `#183` (base legada `OmegasDiamante`), `#191` (superado pelo endurecimento fail-closed dos PRs `#192–#194`), `#195` (base defasada `28afdaa7`, escopo paisagem/responsivo já coberto no `#206`).
* **Issues atualizadas/encerradas:**
  * `#197` fechada como `completed` (layout compacto de Ferramentas em `800×480` validado com 12/12 checks verdes no `#206`; validação física permanece rastreada no épico `#131`).
  * `#182` atualizada com o relatório consolidado de auditoria, higienização e pendências.
* **PRs Draft preservados intencionalmente:** `#185` (integração histórica Aura), `#186`, `#187`, `#188`, `#189` (unidades isoladas da Aura) e `#192`, `#193`, `#194` (cadeia fail-closed / `ATOMIC_MOVE` / recuperação pós-conclusão do `WriteJournal`, ainda sem consumidor de produção ligado).

---

## 3. Pontos de Atenção e Prevenção de Regressão

1. **Código inalcançável em `TelemetryForegroundService.kt` (`connectObd`):** O desvio `if (true) { obdLink?.start(force = true); return true }` torna o bloco de fallback `ObdBluetoothReader` inalcançável. Recomendação: remover o trecho morto ou consolidar explicitamente `ObdLink` como caminho único.
2. **Integridade de `docs/lab/OMEGAS-TECNOLOGIA/`:** Manter os arquivos e hashes sob `MANIFESTO.sha256` intactos; consolidar referências apenas nos documentos fora do manifesto.
3. **Cadeia `WriteJournal` (`#192–#194`):** Os patches dos PRs `#192`, `#193` e `#194` (`FileJournalStore` com `atomicMove` injetável, bloqueio de reabertura sobre gravação não encerrada e liberação de abertura após todas as etapas conferidas) estão catalogados para integração em unidade dedicada antes do próximo APK de homologação física (Classe 5 — MP48 + OBD + USB no veículo).
