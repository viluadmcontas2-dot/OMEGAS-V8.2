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
