# Checkpoint — Oppo + foco (2026-11-29)

Branch local: `lab/obd-crossref` (HEAD inicial `bb31458c`). O workspace estava limpo.
Escopo autorizado: apenas arquivos neste repositório; sem ECU/transporte, sem tela S20, sem push.
Em andamento: Tarefas 1 e 5, começando pelos testes.
Limites: fontes/cópias em `~/omegas-lab/...` e `PLANO-ATUAL.md` fora do workspace não serão acessados/criados. Nenhuma sincronização real Oppo será executada nesta rodada.

Resultado local: `sh -n` passou; `sh tools/test_oppo_sync.sh` → `OK n=2`, `PASS test_oppo_sync`; `sh tools/test_estado_curto.sh` → `PASS test_estado_curto`; `git diff --check` passou. Teste Oppo físico e transferência S20→Oppo não executados por limite de workspace/dispositivo.
