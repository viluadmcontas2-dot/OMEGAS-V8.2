# Reconciliação — 2026-12-05

## Merge `lab/obd-crossref`

Conflitos resolvidos preservando a união funcional dos lados; nos pontos divergentes prevaleceu a versão master quando continha proteção/recursos mais completos:

- `app/src/main/assets/ui/components/advanced.js`: manteve `closest('button')` do master, impedindo que tocar no título/descrição altere o anti-apagão; preservado também o cartão de leitura adicional do master.
- `app/src/main/assets/ui/core/anti-apagao-valores.js`: manteve as unidades como `bruto` e o texto cauteloso do master, pois o efeito/unidade não está confirmado. Os valores e cinco parâmetros de ambos os lados permanecem catalogados.
- `app/src/main/assets/ui/index.html`: manteve layout responsivo, scripts e recursos completos do master; a versão lab removia folhas, navegação, campos e scripts existentes.
- `app/src/main/java/com/omegas/prohub/autocal/EcuParameterSnapshot.kt`: preservou os grupos e registros adicionais do master, incluindo `CALIBRACAO_B` e item ausente `0x0164`, além dos grupos lab.
- `app/src/main/java/com/omegas/prohub/ecu/Mp48Protocol.kt`: preservou o byte 10 tipado/documentado do master junto aos dados crus e campos lab.
- `app/src/main/java/com/omegas/prohub/obd/ObdLink.kt`: preservou o bloqueio de comandos OBD vetados do master e não adicionou Mode 09 (inclui VIN/calibração), mantendo o escopo de leitura e privacidade já escolhido.
- `app/src/main/java/com/omegas/prohub/service/TelemetryForegroundService.kt`: preservou processamento de dados derivados e sessão do master, removidos pela versão lab; a lógica de serviço de ambos os lados foi combinada sem retirar recursos existentes.
- `app/src/test/java/com/omegas/prohub/calc/CarScannerCalcsTest.kt`: preservou testes JUnit anotados do master e as verificações de cálculo comuns; não trocou a suíte executável por funções sem anotação.

Os cinco arquivos em `app/src/main/java/com/omegas/prohub/obd/` foram mantidos. O diff do S20 foi aplicado separadamente nos dois arquivos permitidos.

## USB S20

Aplicado `git diff lab/obd-crossref s20/usb-recuperacao-20261203` somente em `NativeRuntimeManager.kt` e `TelemetryForegroundService.kt`, com `git apply --3way` limpo. Inclui callback/função `onReadHandshakeStalled`, flags `readTransportReopenAttempted`/`readTransportReopenQueued`, parada do runtime antigo ao retorno do USB, tratamento `lateStop` sincronizado e orçamento de reinícios condicionado à sessão USB atual.

## Verificações e resultado

- Conflitos: 8 resolvidos; `git diff --name-only --diff-filter=U` vazio.
- Grep: `onReadHandshakeStalled` = 2 no `NativeRuntimeManager.kt`, 2 no serviço; `readTransportReopenAttempted` = 0 no manager, 4 no serviço (a flag pertence ao serviço). `closest('button')` presente na linha 164; mapeamento `[data-card="anti"]` → `[data-adv-switch]` ausente.
- Arquivos: presentes os cinco arquivos `obd/` (ObdLink, ObdPids, ObdBluetoothReader, Protocols, AutoStart) e os três testes pedidos (EquivalenceLearnerTest, CarScannerCalcsTest, ObdProtocolTest).
- Build: `bash tools/local/build.sh` — `BUILD SUCCESSFUL` (35 tarefas, 10 executadas); warnings Kotlin existentes e mensagens AAPT2 “No package ID 7f” durante processamento, sem impedir o build.
- APK: `app/build/outputs/apk/debug/app-debug.apk`, 5.905.005 bytes; SHA-256 `fcc0df112fdaa68c11d080fc8e94813a0463fd3be586b32fa9d4508d47c47187`.
- UI: `node --test tests/ui/*.test.cjs` — saída final TAP: 659 testes, 511 pass, 0 fail, 147 skipped, 1 todo, código 0. Playwright não instalado explica os skips; foi impresso diagnóstico adicional de 63 regras CSS mortas, embora TAP reportasse zero falhas.
- Kotlin: `sh gradlew :app:testDebugUnitTest --no-daemon -Pandroid.aapt2FromMavenOverride=...` — `BUILD SUCCESSFUL` (24 tarefas, 5 executadas, 1 cache). O wrapper não tinha bit executável; executado por `sh`, sem alterar permissões.

## Etapa 5 — Ponytail e consumo calibrado

Branch: `reconciliacao-master-20261205`. Merges concluídos, sem push:

- `1959db9b` — `merge: Ponytail remediation com proteções reconciliadas` (inclui 9e96a613, ff7b21c8, e6ebb099, 68363205).
- `ed7d2022` — merge de `origin/feat/gnv-consumo-calibrado-20261123` (inclui 0135090d, ba84c1f2, f135dc07); sem conflitos.

O Ponytail teve 24 arquivos em conflito. A regra foi preservar a implementação com confirmação por ACK/readback e snapshots duráveis do Ponytail, recombinando invariantes locais que não podiam ser perdidos: callbacks S20 e lock de calibração compartilhado, configuração responsiva/paisagem do manifesto, ponte OBD chamada pela UI, registro único da ponte AutoCal e testes aderentes ao HTML efetivo. Em `DataArchiveManager`, dados antigos continuam indo para quarentena; a origem só é removida depois da cópia bem-sucedida. Em `UsbSerialManager`, foi mantida a recepção serializada com fila limitada. Arquivos em conflito:

`app/src/main/AndroidManifest.xml`; `app/src/main/java/com/omegas/prohub/autocal/{AntiStalloFlagWriter.kt,AntiStalloParamsWriter.kt,AutoCalPreferenceWriter.kt,VoltaGasolinaWriter.kt}`; `app/src/main/java/com/omegas/prohub/calibration/{KFactorManager.kt,KWriteManager.kt,V7CalibrationCoordinator.kt}`; `app/src/main/java/com/omegas/prohub/diagnostics/SessionPartPlanner.kt`; `app/src/main/java/com/omegas/prohub/service/V7CalibrationAccess.kt`; `app/src/main/java/com/omegas/prohub/storage/DataArchiveManager.kt`; `app/src/main/java/com/omegas/prohub/usb/UsbSerialManager.kt`; `app/src/main/java/com/omegas/prohub/util/AtomicJsonFile.kt`; `app/src/main/java/com/omegas/prohub/web/{HubJavascriptBridge.kt,V7JavascriptBridge.kt}`; `app/src/test/java/com/omegas/prohub/web/V7JavascriptBridgeTest.kt`; `docs/progbase/grafo/graph.json`; `tests/test_autocal_reset_safety_gate.py`; `tests/test_red_snapshot_bus_contract.py`; `tests/test_suggestion_readback_lifecycle_contract.py`; `tests/ui/{autocal-cockpit.test.cjs,autocal-test-sensitivity.test.cjs}`; `tools/jvm-local/{rodar-antiapagao.sh,rodar-volta-gasolina.sh}`.

Grafo regenerado por `python3 tools/grafo_producao.py`: 9 abas, 98 evidências, 8 nós Kotlin, 119 pontes, 426 testes, 38 nós UI; arestas chama=118, cobre=684, exibe=39, sustenta=80, usa=14. `E1_ui_chama_ponte_inexistente=0` após restaurar `getObdStatus`/`toggleObd` no bridge.

### Regras obrigatórias verificadas

- **a — recuperação USB:** `NativeRuntimeManager.kt:37` declara `onReadHandshakeStalled`; `:462` invoca-o. `TelemetryForegroundService.kt:92-93` declara `readTransportReopenAttempted`/`readTransportReopenQueued`; `:253` liga o callback; `:881-901` enfileira e limita a reabertura de leitura; `:1395` reinicia o orçamento na nova sessão. A recepção serializada do Ponytail coexiste com a recuperação S20. Nenhum transporte foi acessado nesta execução. Saída literal do grep:

```text
app/src/main/java/com/omegas/prohub/ecu/NativeRuntimeManager.kt:37:    private val onReadHandshakeStalled: (Long) -> Unit = {},
app/src/main/java/com/omegas/prohub/ecu/NativeRuntimeManager.kt:462:        ) onReadHandshakeStalled(currentUsbSessionId)
app/src/main/java/com/omegas/prohub/service/TelemetryForegroundService.kt:92:    private val readTransportReopenAttempted = AtomicBoolean(false)
app/src/main/java/com/omegas/prohub/service/TelemetryForegroundService.kt:93:    private val readTransportReopenQueued = AtomicBoolean(false)
app/src/main/java/com/omegas/prohub/service/TelemetryForegroundService.kt:253:            onReadHandshakeStalled = ::onReadHandshakeStalled,
app/src/main/java/com/omegas/prohub/service/TelemetryForegroundService.kt:881:    private fun onReadHandshakeStalled(sessionId: Long) {
app/src/main/java/com/omegas/prohub/service/TelemetryForegroundService.kt:882:        if (stopping || readTransportReopenAttempted.get() ||
app/src/main/java/com/omegas/prohub/service/TelemetryForegroundService.kt:883:            !readTransportReopenQueued.compareAndSet(false, true)) return
app/src/main/java/com/omegas/prohub/service/TelemetryForegroundService.kt:893:                if (!readTransportReopenAttempted.compareAndSet(false, true)) return@executeOnScheduler
app/src/main/java/com/omegas/prohub/service/TelemetryForegroundService.kt:898:                readTransportReopenQueued.set(false)
app/src/main/java/com/omegas/prohub/service/TelemetryForegroundService.kt:901:        if (!queued) readTransportReopenQueued.set(false)
app/src/main/java/com/omegas/prohub/service/TelemetryForegroundService.kt:1395:            readTransportReopenAttempted.set(false)
app/src/main/assets/ui/components/advanced.js:164:      const t = event.target.closest('button');
app/src/main/assets/ui/components/advanced.js:166:      if (t.matches('[data-adv-switch]')) {
app/src/main/assets/ui/components/advanced.js:407:          <button type="button" class="tool-switch" role="${card.on === null ? 'button' : 'switch'}" ${card.on === null ? '' : 'aria-checked="' + (card.on ? 'true' : 'false') + '"'} aria-label="${escapeHtml(action)}. Estado atual: ${escapeHtml(card.stateText)}" data-adv-switch ${why || busy ? 'disabled' : ''}>
```

- **b — avançado:** `advanced.js:164` usa `event.target.closest('button')`; `:166` testa `[data-adv-switch]`. `git grep` não encontrou mapeamento `data-card="anti"` → `data-adv-switch`.
- **c — OBD:** presentes os cinco arquivos: `AutoStart.kt`, `ObdBluetoothReader.kt`, `ObdLink.kt`, `ObdPids.kt`, `Protocols.kt`.
- **d — legado:** `git diff --name-only --diff-filter=D 44d7fe96..HEAD` vazio; nenhum arquivo legado foi apagado durante a reconciliação. O código de quarentena preserva os dados copiados.

### Verificações finais

- Primeira tentativa de build revelou duplicações de import/propriedade/helpers e assinaturas antigas em conflito; foram reconciliadas e o build repetido passou. `bash tools/local/build.sh`: `BUILD SUCCESSFUL`, 35 tarefas (4 executadas, 31 up-to-date). APK `app/build/outputs/apk/debug/app-debug.apk`, 5.904.499 bytes; SHA-256 `fa84260a673aa1005b746cb99f91b2037cfbb761a15b18100fbf9adf4e0caef2`.
- UI: `node --test tests/ui/*.test.cjs` — código 0, 655 testes, 507 passaram, 0 falharam, 147 ignorados por Playwright ausente, 1 TODO já marcado para CSS legado (diagnóstico reporta 63 seletores mortos).
- Kotlin: `sh ./gradlew :app:testDebugUnitTest --no-daemon -Pandroid.aapt2FromMavenOverride=/data/data/com.termux/files/home/android-sdk/build-tools/35.0.0/aapt2` — `BUILD SUCCESSFUL`; 167 XMLs, 1.098 testes, 0 falhas/erros/ignorados.
- Falhas transitórias de UI eram seletores de teste desatualizados após os ícones/registro único da ponte; os contratos foram atualizados e a suíte ampla repetida com sucesso. O build apresentou warnings preexistentes (AAPT2 “No package ID 7f” e avisos Kotlin); não bloquearam o APK.
