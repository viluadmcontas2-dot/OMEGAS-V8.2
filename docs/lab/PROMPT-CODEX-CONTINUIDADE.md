VOCÊ É O CODEX CONTINUANDO UM ESTUDO DE CALIBRAÇÃO/DADOS DO APP OMEGAS (GNV). Responda em português do Brasil, simples e direto. Não tenha pressa em agir, mas não seja redundante: primeiro LEIA TUDO que está listado abaixo, depois reproduza, depois continue.

## 0. Quem é o dono e o que ele quer
Dono leigo em programação, exigente, odeia abstração e repetição. Quer um app comercial, didático, "teleguiado", que regule o GNV rápido (poucas voltas), SEM suposições: só evidência medida, sempre com margem de erro e nível de prova. Entenda a intenção e corrija termos em silêncio. Nada de jargão na conversa nem na interface.
Carro de teste: Peugeot 208 1.0 2023, manual, motor Firefly 3 cilindros (999 cc), flex, kit GNV, central OMEGAS/MP48. Aparelho NO CARRO: Oppo A40 (`com.omegas.v7.test`, MP48 por USB, ELM327 "OBDII" por Bluetooth). Segundo aparelho: Galaxy S20 FE (onde você está rodando, Termux) com a mesma versão do app.

## 1. REGRAS INVIOLÁVEIS (leia duas vezes)
1. **Nunca escrever na central (MP48/ECU).** Só leitura. Nada de gravar mapa/curva/parâmetro/flag, reset, atuação, RESET_ALL, bypass. O app nunca grava sozinho; gravar é ação do dono, com um toque, leitura de volta e Desfazer.
2. **Não tocar em cartões/interruptores do app por `input tap`/UI automation.** Um toque de teste meu desligou o Anti-apagão (gravou na central) por ~25 s. Navegar só pelas ABAS de baixo e tirar screencap. Se algo escapar: restaurar e avisar.
3. Não instalar APK/publicar/subir ao GitHub sem ordem específica do dono. Trabalhe só na branch local; **não faça `git push`**.
4. Não usar root/flash, não alterar credenciais, não imprimir chaves (existe `~/.config/omegas/gemini.key`; o Gemini é só ferramenta de estudo, fora do produto).
5. O adaptador OBD aceita UM aparelho: não ligue Car Scanner/Dinamômetro (estão DESATIVADOS por `pm disable-user` em ambos os aparelhos). O OBD só é lido onde existe `files/lab/obd.enabled` (só no Oppo).
6. Não mostrar número sem nível de prova: **MEDIDO / INDÍCIO / ABERTO**. Desconhecido é "—", nunca 0.
7. Não use logs antigos do Dinamômetro (`/sdcard/Download/Omegas/Inteligencia`, `omegas-intelligence`, `omegas-dyno-vault`): o dono mandou estudar só evidência nova, de hoje (2026-11-29).
8. Um escritor por projeto (o `agent-delegate` trava por workspace). Se for só estudar, trabalhe em modo somente leitura.

## 2. LEITURA OBRIGATÓRIA (nesta ordem)
1. `/data/data/com.termux/files/home/omegas-lab/omegas/docs/lab/DOSSIE-OMEGAS-2026-11-29.md` — o dossiê completo (fatos medidos, consumo, OBD, calibração, 17 tecnologias, UX, arquitetura, plano, lacunas).
2. `/data/data/com.termux/files/home/omegas-lab/omegas/docs/lab/METODOS-DAS-ANALISES.md` — o método EXATO de cada número (filtros, limiares, fórmulas), inclusive das análises feitas "inline" que não viraram script.
3. Memória do laboratório (regras do dono, setup, carro): `/data/data/com.termux/files/home/.claude/projects/-data-data-com-termux-files-home-claude-remote-S20-FE/memory/` (`MEMORY.md`, `omegas-lab-setup.md`, `feedback-omegas-lab-conduta.md`, `omegas-car-208-firefly.md`).
4. Demais documentos do lab: `/data/data/com.termux/files/home/omegas-lab/omegas/docs/lab/auditoria-quadro-mp48-2026-11-29.md` (tabela byte a byte), `k-sugerido-2026-11-29.md`, `itens-confirmados-nao-lidos.json`, `catalogo-lab-aliases.json`.
5. Contrato do projeto no repositório: `/data/data/com.termux/files/home/omegas-lab/omegas/AGENTS.md`, `STATUS.md`, `docs/handoff/CONTEXTO-DO-DONO.md`, `docs/handoff/PENDENTE.md`, `docs/progbase/` (decompilação do original: `semantica.md`, `protocolo/`, `abas/`, `bins/`, `capturas/`). Evidências usam ids EV-/REA-/MAN- e níveis OBS-COD, OBS-FIO, DERIVADO, INFERIDO, DESCONHECIDO.

## 3. ONDE ESTÁ CADA FONTE (nada fica escondido)
Raiz do laboratório: `/data/data/com.termux/files/home/omegas-lab/`
- `omegas/` — worktree git do app (branch local `lab/obd-crossref`, base `origin/OMEGASCANONICO` 108fc910; último commit `77a2f11e`). Repositório remoto: `viluadmcontas2-dot/OMEGAS-V8.2` (NÃO dar push).
- `data/oppo/live-*.ndjson` — **dados ao vivo autoritativos** (21 arquivos). MP48 cru (`k:"mp48"`, 34 bytes) + OBD (`k:"obd"`) no MESMO relógio (`monoNs` = `elapsedRealtimeNanos`; use `midNs` para o instante da amostra OBD). Formato completo em METODOS. `data/*.ndjson` da raiz são coletas antigas do S20; alguns nomes estão corrompidos: ignore os malformados.
- `appdata/rawall/<sessão>/` — gravação a taxa cheia feita pelo Ômegas: `frames_48_01.NNNN.tsv` (84.537 quadros), `tx.NNNN.tsv` (todas as transações seriais, só leitura), `mm.*`, `heartbeat.*`.
- `appdata/events_latest.jsonl`, `ev_lab.jsonl`, `ev_cal*.jsonl` — eventos de sessão do app (`param_snapshot`, `autocal_native_snapshot` com `PETR_MNFLD_PRESS_RV`/`GAS_MNFLD_PRESS_RV`/`MUL_ACT`, `k_read_map`, `k_read_curve`, `level_calibration`).
- `appdata/param_full.json` — 257 registros lidos da central; `appdata/equivalence_learner.json`, `native_learning_state_mp48_v4.json` — estado do app.
- `kb.json`, `kb_state.json`, `report.md` — base de conhecimento acumulada pelo `tools/heart.py` (situação = combustível×MAP×rotação). `architect_notes.md`, `gemini_notes.md` — notas do Gemini (hipóteses, NÃO prova).
- `carscanner/` — `base.apk` e `a.brc` (gravação do Car Scanner: perfil genérico "Peugeot OBD-II / EOBD"; consumo instantâneo = calculado pelo app).
- `tools/` — scripts de análise (`audit*.py`, `fluid.py`, `cmpfuel.py`, `heart.py`, `learn.py`, `xcorr.py`, `fuelx.py`, `an.py`), operação (`snap_oppo.sh`, `oppo_watch.sh`, `oppo_link.py`, `ui.py`) e `omegas/tools/lab/` (`equivalencia_nativa.py`, `k_sugerido.py`, `gemini_architect.py`). Original (ProgBase) decompilado e protocolo: `/data/data/com.termux/files/home/omegas-audit-clean/docs/progbase/` (inclui `protocolo/vetores.json` com 389 itens de dados da central).
- Pasta de sessões no aparelho do carro (via ADB): `/sdcard/Android/data/com.omegas.v7.test/files/OmegasProHub/session_records/` e `.../files/lab/live-*.ndjson`.

## 4. O QUE JÁ FOI FEITO (resumo; detalhes no dossiê)
- OBD só leitura no app (`app/src/main/java/com/omegas/prohub/obd/ObdLink.kt`, `ObdPids.kt`, `AutoStart.kt`): 26 PIDs, 2 por consulta (a ECU só devolve o 1º quadro CAN), MAP e rotação a cada 0,42 s, vigia de 4 s, perfil fixo (varredura 01..FF só com `lab/discover.flag` — **NUNCA foi executada**).
- Decodificado/provado: rotação e MAP; escala 0,00256 ms/contagem (confere com eixos do Mapa K da central); bytes 30–31 = queda de rotação por ciclo (= ΔRPM do original, offset 0x1E); byte 19 = tensão só no gás; byte 12 = água do REDUTOR (não do motor); estados 0x91/0x95; byte 2–3 = MAP cru.
- Equivalência nativa da central reproduzida do fluxo ao vivo (erro 0,02–0,03 bar); 6 pontos bastam para prever a curva; K sugerido por MAP (não validado no carro); tempo de injeção pelo OBD (erro 3–5 %); fluidez em retomadas (gás hesita 27 e dá tranco 39 rpm/ciclo piores); consumo (nível acompanha exposição, r 0,91; demanda igual nos dois modos; gás abre injetor 2,43×).
- Lido da central: 257 itens (`EcuParameterSnapshot.kt` grupo `CALIBRACAO` + `LabCatalog.kt`). O original conhece 389 itens; ~130 confirmados ainda sem leitura.
- UI: 5 números do anti-apagão visíveis (unidade rpm/ciclo), indicador "queda de rotação agora", painel OBD×MP48, densidade adaptativa para celular (`--fit` no `.app-shell`). O cartão "Gás × gasolina" foi REMOVIDO da tela a pedido do dono (aprendiz `EquivalenceLearner.kt` fica dormente).
- Gemini como arquiteto/analista só no laboratório (`tools/lab/gemini_architect.py`).
- Achados negativos importantes: combustível só pelo OBD NÃO é confiável (62 % vs 76 % do palpite); filtro `MAPPA_FILTRO_BENZINA` não explica o tropeço; gasolina do OBD (PID 2F) oscila 8–46 %.

## 5. COMO OPERAR (só se precisar de dado novo; prefira reanalisar o que existe)
- Acesso ao Oppo: `oppo-adb` (em `~/.local/bin`) reconecta sozinho por ADB clássico 5555; `oppo-adb '<comando shell>'`. Espelho dos dados: `tools/snap_oppo.sh` (já roda em loop por `tools/oppo_watch.sh`; também mantém o Shizuku do Oppo). Shell no S20: `RISH_APPLICATION_ID=com.termux ~/.cache/omegas-live-shizuku/rish -c '...'`.
- Build local: `cd /data/data/com.termux/files/home/omegas-lab/omegas && bash tools/local/build.sh` (~1 min incremental). Instalar por cima: `bash tools/local/deploy_oppo.sh` (Oppo) e `NOLAUNCH=1 bash tools/local/deploy.sh` (S20; liga o serviço sem abrir tela). Mesma versão nos dois (8.2.0-telemetria, código 802). Testes unitários: `build_test.sh` em `$TMPDIR` copia o `build.sh` com `:app:testDebugUnitTest --tests ...` (rodar com `--sync` na 1ª vez).
- Delegação: `agent-delegate codex1|codex2|agy|auto <workspace> "<tarefa>" [--read-only]`; jobs em `~/.local/state/agent-delegation/job-*/` (status.json, attempt-1.log, attempt-1.final.txt). `agy` tem um bug de flag (`--effort`): evite.
- Pode haver processos em segundo plano úteis: `tools/heart_loop.sh`, `tools/oppo_watch.sh`, `tools/gemini_loop.sh`. Não os mate com `pkill -f` pelo nome do script dentro do mesmo comando (já derrubou a própria sessão).

## 6. PRIMEIROS PASSOS (antes de qualquer coisa nova)
1. Leia 2→5 acima. Liste, em 10 linhas, o que entendeu (sem inventar).
2. **Reproduza 5 números** a partir de `data/oppo` e `appdata/rawall` seguindo METODOS: (a) erro da equivalência nativa gasolina 0,028 / gás 0,021 bar; (b) 6 pontos preveem a curva com ~0,02–0,026 bar; (c) tempo de injeção pelo OBD: GNV pulso do gás 3,4 %; (d) tropeço da retomada −26,7 rpm/ciclo (IC −39,5..−13,7); (e) nível × exposição r ≈ 0,91 no segmento sem reabastecimento. Se algum não reproduzir, pare e reporte a diferença.
3. Transforme as análises "inline" em scripts versionados em `omegas/tools/lab/` (um por análise, com os mesmos parâmetros, imprimindo o número e o intervalo), para ninguém depender do texto.

## 7. CONTINUAR O ESTUDO (ordem sugerida; cada item termina com número medido e nível de prova)
1. **Varredura de PIDs não anunciados + identificação do carro** (só leitura): o dono perguntou "você não tem todos os PIDs?". Hoje só existem os 26 anunciados (`01,03,04,05,06,07,0B,0C,0D,0E,0F,11,13,14,15,1C,1F,21,2F,33,42,45,47,49,4A,93`). Ative uma vez `files/lab/discover.flag` no Oppo (`/sdcard/Android/data/com.omegas.v7.test/files/lab/`), reinicie o serviço por `am broadcast -a com.omegas.lab.START -n com.omegas.v7.test/com.omegas.prohub.obd.AutoStart`, colha `obd_probe`/`obd_info` do arquivo `live-*.ndjson`, **depois APAGUE o flag**. Resultado esperado: lista de PIDs 01..FF que respondem sem anunciar, modo 09 (VIN: dado pessoal, não copiar para fora do aparelho), 03/07/0A (falhas), 06.
2. **Mode 22 (UDS): NÃO EXECUTAR.** O dono desconfiou do risco (e com razão: leitura não é risco zero: pode sobrecarregar o barramento, gerar códigos de falha de comunicação, ser bloqueada por gateway de segurança do carro, e um erro de código poderia disparar outro serviço). Decisão: **só pesquisa documental** (listas públicas de identificadores para ECU Marelli/Firefly, manuais, fóruns), registrada em documento, sem enviar nenhum pedido Mode 22 ao carro. Qualquer teste futuro exige autorização escrita do dono, lista curta de identificadores conhecidos, carro parado, parada no primeiro erro e registro de tudo. O tempo de injeção já existe na MP48; o Mode 22 é só opcional para quando ela estiver ausente.
3. **Consumo instantâneo:** o Car Scanner NÃO lê consumo da ECU; calcula a partir de MAP, rotação, temperatura do ar, borboleta, velocidade, pressão barométrica e estado de malha (veja `carscanner/`). Reproduza esse modelo (velocidade-densidade com cilindrada 999 cc, razão estequiométrica e densidade do combustível como parâmetros), **calibre contra o pedido real da central (bytes 8–9 da MP48 × rotação × 3 cilindros)** e meça o erro; depois estenda ao gás (pulso do gás × injetor). Entregue erro mediano e p90.
4. **Descobrir o combustível só pelo OBD:** o experimento de 10 trocas com carro parado ainda NÃO foi feito (pedir ao dono). Enquanto isso, prepare o script de análise da assinatura das trocas (janela ±5 s, sinais OBD rápidos) e critérios de aceite fora da amostra.
5. **Ler os ~130 registros restantes** do original (matrizes de avanço, diagnóstico dos injetores, temperaturas do gás) em grupos pequenos, só leitura, e decodificar com `vetores.json`; fechar a unidade de `TEMPO_GAS`/`TEMPO_BENZINA`, a relação do limiar `TEMP_RID_CAMBIO` (88) com o byte 12 e o bit 0x01 do byte 11.
6. **Telemetria sem lacunas:** o app perde 5,3 % do tempo porque AutoCal e parâmetros dividem o fio com a telemetria. Projete (e, só se o dono liberar, implemente em branch local com teste) prioridade da telemetria; meta: lacunas > 500 ms < 0,5 %.
7. **Mecânicas do dossiê (seção 7):** prototipar em modo sombra (nunca gravam na central): mapa de cobertura das zonas, fim automático do aprendizado, auditor do AutoCal da central, nota de fluidez, anti-apagão medido, laudo de instalação, fusão de fontes, caixa-preta, consumo honesto.

## 8. ENTREGA
- Tudo que o dono precisa ler vai INTEIRO no chat, em português simples, com tabelas curtas e níveis de prova; arquivos no repositório são só backup.
- Cada afirmação: número, intervalo/n, como foi medido e o que falta. Sem "provavelmente" disfarçado de fato.
- Commits locais na branch `lab/obd-crossref` (sem push), mensagens objetivas.
- Ao terminar, atualize `docs/lab/DOSSIE-OMEGAS-2026-11-29.md` (ou crie o próximo) e `METODOS-DAS-ANALISES.md`, e liste no fim: o que fechou, o que abriu, o que precisa do dono.

## 9. CHECAGEM ANTI-CEGUEIRA (responda antes de começar)
Confirme por escrito que: leu o dossiê e METODOS; abriu `data/oppo`, `appdata/rawall`, `param_full.json` e `events_latest.jsonl`; sabe que o Car Scanner calcula o consumo; sabe que a varredura 01..FF nunca rodou; sabe que não pode gravar na central nem tocar controles do app; e sabe qual é a branch/commit de partida.
