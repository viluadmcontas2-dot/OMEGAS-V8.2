# Plano de Continuidade Autônoma e Prevenção de Regressões — Ômegas 8.2

Data: **2026-12-10**  
Branch base: `OMEGASCANONICO` (`ce3ad6f15f0c01f1d9c87dfc6c9fbee7c9a27e2d`)  
Branch de trabalho: `chore/finalizacao-omegas-8-2`

---

## 1. Limitação Estrutural do Ambiente de Execução
* **Sem loop infinito ou daemon em segundo plano no MCP:** Cada turno de resposta termina quando a execução atual conclui; não existe *cron* ou *hook* residente no servidor GitHub MCP que dispare trabalho sozinho entre mensagens sem nova entrada do usuário.
* **Como a continuidade é garantida no repositório:** Toda decisão, estado de fila, pontos de risco e próxima ação ficam gravados de forma determinística no repositório (`docs/handoff/FINALIZACAO-OMEGAS-8-2.md` e `docs/handoff/CONTINUIDADE-AUTONOMA.md`), e a cada nova solicitação a execução lê o estado atual no GitHub e prossegue diretamente pela melhor ação técnica sem pedir confirmação desnecessária.

---

## 2. Protocolo de Decisão Autônoma (Sem Perguntas Inúteis)
1. **Prioridade 1 — Segurança da ECU e leitura:** Nunca alterar bytes de protocolo MP48, nunca remover travas de `EcuSomenteLeitura.kt` (`0x02`, `0x12–0x15`, `0x31–0x37`, `Mode 22`, `Mode 09`), nunca permitir escrita sem ação explícita e conferência/readback (`"Conferindo na central"` → `"Gravado"`).
2. **Prioridade 2 — Integridade de dados e persistência:** Preservar escrita atômica (`ATOMIC_MOVE` / temporário + `sync`), nunca converter erro de I/O ou arquivo corrompido em ausência silenciosa de dados, e manter `docs/lab/OMEGAS-TECNOLOGIA/MANIFESTO.sha256` intacto.
3. **Prioridade 3 — Higienização contínua da fila:** Fechar PRs/Issues já absorvidos pela `OMEGASCANONICO` ou obsoletos; manter abertos apenas PRs com código/testes não integrados ainda relevantes (`#185–#189`, `#192–#194`) e issues mestras (`#131`, `#182`).
4. **Prioridade 4 — Limpeza de código morto e acoplamento seguro:** Remover ramos mortos inalcançáveis (`connectObd` em `TelemetryForegroundService.kt`) quando não fizerem parte de fluxo ativo testado, e conectar o `WriteJournal` (#192–#194) somente em unidade isolada com testes.

---

## 3. Fila Executável Imediata (Em Ordem)
* **Etapa A (Concluída):** Auditoria do `OMEGASCANONICO` (`ce3ad6f1`), fechamento dos PRs `#183`, `#190`, `#191`, `#195`, `#199`, `#201`, `#202`, `#204` e Issue `#197`, e registro em `Issue #182` + `docs/handoff/FINALIZACAO-OMEGAS-8-2.md`.
* **Etapa B (Em andamento nesta branch):** Registrar este protocolo de continuidade autônoma e abrir PR de consolidação `chore/finalizacao-omegas-8-2` → `OMEGASCANONICO` para deixar o registro auditado e revisável na branch principal.
* **Etapa C (Próxima ação autônoma na próxima rodada):** Integrar a base endurecida de `WriteJournal.kt` + `WriteJournalTest.kt` (`#192–#194`) e saneamento de código morto em `TelemetryForegroundService.kt` em branch própria sobre `OMEGASCANONICO`.
