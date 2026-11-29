# Oppo + Car Scanner + Foco — Plano de Implementação

> **Para agentes:** SUB-SKILL OBRIGATÓRIA: superpowers:executing-plans (método já escolhido pelo dono). Passos com checkbox (`- [ ]`).

**Objetivo:** aprender, com o Oppo no carro, como o Car Scanner lê PIDs e calcula consumo; absorver esse conhecimento (e o de projetos abertos) no Ômegas sem complexidade nova; e travar uma disciplina que elimina redundância e dispersão.

**Arquitetura:** o Oppo (ADB clássico 5555, já conectado em 10.203.203.139) vira a bancada: Car Scanner e Ômegas se revezam no adaptador, nunca juntos. Tudo que sai do carro vai para `estudo-2026-11-29/` e espelha no S20 (o que estiver acessível primeiro, sincroniza depois). Delegação máxima: Codex 1 (consumo), Codex 2 (tráfego Bluetooth), Antigravity (pesquisa). A disciplina vive em um arquivo de estado único + skill local + hook.

**Stack:** adb, Python 3 (stdlib), Shizuku/rish, Kotlin só se o dono liberar, `agent-delegate`.

**Spec:** `docs/lab/ESCOPO-DO-DONO-2026-11-29.md` + `docs/lab/DOSSIE-OMEGAS-2026-11-29.md`.

## Restrições Globais
- S20: **nada na tela do dono**; tudo em segundo plano. Oppo: uso autorizado ("o Opus está pronto").
- **Nunca escrever na central**; não tocar cartões/interruptores do Ômegas; sem Mode 22; sem `git push`; sem APK novo sem ordem.
- No Car Scanner só se toca em **Conectar** (nunca em apagar falhas, reset ou ajustes de ECU).
- Evidência só de hoje (29/11/2026); nada de logs antigos.
- Tudo que o dono lê vai **inteiro no chat**, curto, sem jargão. Número com `n`, intervalo e nível de prova.
- Mesma versão e mesmos dados nos dois aparelhos. Conexões/permissões persistentes (sem pedir código de novo).

## Foco do Revisor (cada linha vira teste na tarefa dona)
1. Oppo sai da rede de novo → reconexão sozinha (Tarefa 1).
2. Toque errado dentro do Car Scanner → só rótulos permitidos (Tarefa 2).
3. Dois apps disputando o adaptador OBD → um dono por vez (Tarefa 2).
4. VIN/dado pessoal vazando nos arquivos copiados → redação antes de qualquer cópia (Tarefa 1).
5. Sincronização sobrescrevendo dado mais novo → manifesto e nunca sobrescrever (Tarefa 1).

---

### Tarefa 1: Oppo permanente e sincronização S20 ⇄ Oppo
**Estado:** passos 1–2 já feitos (5555 ativo, `oppo-adb` aponta para .139).
**Files:** Create `tools/oppo_sync.sh`; Test `tools/test_oppo_sync.sh`.
**Interfaces:** Produces `oppo_sync.sh [S20->OPPO|OPPO->S20]`: copia só arquivos ausentes/mais novos, confere `MANIFESTO.sha256`, imprime `OK n=<arquivos>` ou `FALHA <motivo>`.
- [x] Passo 1: conectar ao Oppo e abrir 5555.
- [x] Passo 2: apontar `oppo-adb` para o IP novo.
- [ ] Passo 3 (teste): `test_oppo_sync.sh` derruba a conexão (`adb disconnect`) e exige `oppo-adb 'echo ok'` = `ok` em < 40 s; grava um arquivo com `VIN: XXXX` e exige que o sync o recuse (redação).
- [ ] Passo 4: implementar `oppo_sync.sh` (manifesto por sha256, `--ignore-existing`, filtro que apaga linhas de VIN antes da cópia).
- [ ] Passo 5: rodar S20→Oppo para `estudo-2026-11-29/`, `painel/` e `pendente-oppo.md`; esperado `OK n=` ≥ 190.
- [ ] Passo 6: commit `feat(lab): sincronia S20-Oppo com redação`.

### Tarefa 2: Car Scanner no Oppo — conectar, capturar, decodificar
**Files:** Create `tools/cs_connect_oppo.py`, `tools/cs_watch_oppo.sh`; Modify `carscanner/parse_cs.py` (aceitar o formato do arquivo novo); Test `tools/test_cs_connect.py`.
**Interfaces:** Consumes `adb -s <oppo> shell`; Produces `cs_connect_oppo.py` → imprime `CONECTADO <adaptador>` ou `FALHA <tela vista>`; `parse_cs.py <brc>` → tabela `id, sensor, n, taxa, mín, mediana, máx`.
- [ ] Passo 1 (teste): `test_cs_connect.py::test_so_toca_em_conectar` — lista de rótulos permitidos = {"Conectar","Connect"}; qualquer outro texto sob o toque ⇒ levantar erro antes de tocar.
- [ ] Passo 2: garantir um dono por vez: `pm enable com.ovz.carscanner`, `force-stop com.omegas.v7.test`, remover `files/lab/obd.enabled` no Oppo.
- [ ] Passo 3: implementar `cs_connect_oppo.py` (abre o app, `uiautomator dump`, acha "Conectar", toca, confere conexão pelo crescimento do `.brc`).
- [ ] Passo 4: capturar o tráfego Bluetooth: `bugreportz` no Oppo e extrair o `btsnoop_hci.log` (roteiro e decodificador do Codex 2).
- [ ] Passo 5 (verificação): `.brc` cresce ≥ 10 KB/min e `parse_cs.py` lista ≥ 25 sensores; lista de comandos AT/OBD reconstruída do tráfego.
- [ ] Passo 6: devolver o adaptador ao Ômegas (`obd.enabled` de volta, Car Scanner `force-stop`); commit.

### Tarefa 3: Absorver o conhecimento (Car Scanner + código aberto)
**Files:** Create `docs/lab/ALGORITMOS-ABSORVIDOS.md`, `tools/lab/consumo_comparacao.py`; Test `tools/lab/test_consumo_comparacao.py`.
**Interfaces:** Consumes dados do Oppo (MP48 + OBD) e `.brc` decodificado; Produces tabela `modelo | erro mediano | p90` contra o pedido da central (bytes 8–9 × rpm × 3 × 0,00256 ms).
- [ ] Passo 1: delegar ao Antigravity a pesquisa documental (AndrOBD, python-OBD, fórmulas de consumo sem MAF); clonar só o necessário em `~/omegas-lab/ref-opensource/`.
- [ ] Passo 2 (teste): sintético — para MAP, rpm e temperatura conhecidos o modelo velocidade-densidade deve reproduzir a vazão teórica com erro < 1 %.
- [ ] Passo 3: implementar `consumo_comparacao.py` com 3 modelos: (a) Car Scanner (regressão dos dados dele), (b) velocidade-densidade padrão, (c) calibrado na MP48 (Codex 1).
- [ ] Passo 4: rodar nos dados de ontem; esperado: tabela com os 3 erros e veredito.
- [ ] Passo 5: escrever `ALGORITMOS-ABSORVIDOS.md` (PIDs que ele lê, taxa, ordem, fórmulas, o que reaproveitar); commit.

### Tarefa 4: OBD do Oppo no Ômegas com o que aprendemos
**Files:** Modify `app/src/main/java/com/omegas/prohub/obd/ObdLink.kt` (somente se a Tarefa 3 mostrar ganho; ordem e taxa dos PIDs); Test `ObdLinkOrderTest.kt`.
**Interfaces:** Produces `ObdLink.schedule(): List<List<Int>>` (grupos de PIDs por volta).
- [ ] Passo 1 (teste): `schedule()` sempre inclui `0x0C` e `0x0B` em toda volta e não repete PID na mesma volta.
- [ ] Passo 2–4: ajustar, build local, instalar no Oppo **sem abrir a tela**; verificar `obd_state online` e taxa de MAP/rotação ≤ 0,5 s.
- [ ] Passo 5: commit. (Só executa com ordem do dono para novo APK.)

### Tarefa 5: Disciplina anti-redundância (skill + hook + estado único)
**Files:** Create `~/omegas-lab/PLANO-ATUAL.md`, `/data/data/com.termux/files/home/claude-remote/S20-FE/.claude/skills/omegas-foco/SKILL.md`, `.claude/settings.json` (hook `UserPromptSubmit`), `tools/estado_curto.sh`.
**Interfaces:** Produces `estado_curto.sh` → 5 linhas: tarefa atual, última decisão do dono, o que está rodando, o que está bloqueado, próxima ação.
- [ ] Passo 1 (teste): `estado_curto.sh` imprime exatamente 5 linhas e nenhuma contém "TODO".
- [ ] Passo 2: escrever a skill com as regras do dono + Ponytail (`docs/PONYTAIL.md`): ler `PLANO-ATUAL.md` antes de responder, nunca refazer o que está `FEITO`, uma tarefa por vez, números com prova.
- [ ] Passo 3: hook que injeta a saída de `estado_curto.sh` a cada mensagem do dono.
- [ ] Passo 4 (verificação): nova mensagem de teste mostra as 5 linhas no contexto; commit.

### Tarefa 6: Painel visual (servidor + atalho)
**Files:** Create `painel/server.py`, `painel/static/index.html`, `painel/static/manifest.webmanifest`; Test `painel/test_server.py`.
**Interfaces:** `GET /api/state|ledger|graph|jobs` → JSON; `GET /` → página (um olhar: PIDs, tecnologias, trabalhos em andamento, lacunas).
- [ ] Passo 1 (teste): `/api/ledger` retorna 26 PIDs; `/api/jobs` lista jobs do `agent-delegation`.
- [ ] Passo 2–3: servidor stdlib em 127.0.0.1:8787 + página escura de uma tela; PWA para "Adicionar à tela inicial".
- [ ] Passo 4: inicialização automática (Termux:Boot se existir); commit.

### Tarefa 7: Fechar o escopo de tecnologias (decisão do dono)
**Files:** Modify `painel/build_ledger.py`; Create `docs/lab/ESCOPO-TECNOLOGIAS-FECHADO.md`.
- [ ] Passo 1: apresentar 1 página (CONSTRUIR / DEPOIS / ESTRATÉGIA / VETADO) com custo e prova; aguardar o "ok" do dono.
- [ ] Passo 2: gravar o escopo fechado; o que ficou fora não volta sem pedido.

### Tarefa 8: Sessão enxuta
**Files:** Create `docs/lab/ESTADO-DA-SESSAO.md`.
- [ ] Passo 1: resumir em ≤ 60 linhas: decisões, números provados, arquivos-chave, bloqueios.
- [ ] Passo 2: o dono roda `/compact` (não consigo rodar daqui); após compactar, ler só este arquivo e `PLANO-ATUAL.md`.

## Autorrevisão
Cobertura: Oppo (T1), Car Scanner e PIDs (T2, T3), algoritmos e código aberto (T3), importar configuração S20→Oppo (T1), skill/hook/foco (T5), painel (T6), escopo (T7), contexto (T8). Nomes consistentes (`oppo_sync.sh`, `cs_connect_oppo.py`, `estado_curto.sh`). Fora do plano de propósito: Mode 22, GitHub push, APK novo sem ordem.
