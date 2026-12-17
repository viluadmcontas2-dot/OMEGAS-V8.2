# Handoff — OMEGAS 8.2 · PR #212

Atualizado: 2026-12-17

## Estado

- Repositório: [viluadmcontas2-dot/OMEGAS-V8.2](https://github.com/viluadmcontas2-dot/OMEGAS-V8.2)
- Branch: `codex/omegas-82-autocal-guiado`
- PR: [#212](https://github.com/viluadmcontas2-dot/OMEGAS-V8.2/pull/212), aberto em draft
- Base: `feat/diario-store-hardened`, SHA `7024dd975b1953c7c259a2c923a690ef9b3ea222`
- Os rótulos da barra agora distinguem fonte ativa (“No gás”, “Na gasolina”) de ausência de quadro (“Sem sinal”). Alteração em `d9e0a66f`/`ae33d4e4`; contrato alinhado em `28343a93`.
- `docs/grafo/producao.json` e `PRODUCAO.md` foram regenerados pelo script oficial no checkout de `28343a93`; commits de sincronização culminam em `4d09f413`.
- `docs/progbase/cobertura.json` e `cobertura.html` foram gerados pelos scripts oficiais e ambos passaram a verificação Python no run anterior.

## Escopo

- AutoCal guiado por cobertura de zonas e MAP útil; permite fixar a próxima zona.
- Limpeza seletiva de pontos e zonas com confirmação única, validação de sessão/leitura e API nativa em lote.
- Ajustes frequentes e avançados em Preferências; Sessões acessíveis por Ferramentas sem nova aba principal.
- Barra superior compacta para tensão, MAP, injeção, RPM, temperatura, pressão absoluta e diferencial do gás; gráfico de visão geral ao vivo.
- Anti-apagão acionado só pelo interruptor; estado textual independente.
- Layout automatizado validado em resoluções paisagem/retrato. Sem conexão com ECU física.

## Verificação e pendências

- Run [50134037623](https://github.com/viluadmcontas2-dot/OMEGAS-V8.2/actions/runs/50134037623), SHA `f986a112`: Kotlin/JVM, Android lint, Python e grafo passaram. JS falhou em label de fonte de combustível; foi corrigido na sequência citada acima.
- O head resultante das alterações e documentos gerados precisa de novo ciclo completo de CI. Manter o draft até os checks ficarem verdes.
- Não há revisão independente confirmada no head atual (VVM-16 está preso a SHA antigo).
- Nenhum APK, leitura/gravação real, USB ou uso em veículo foi validado.
- Nenhuma branch antiga foi apagada: o conector não expõe exclusão de refs e o inventário conhecido inclui refs de arquivo/evidência, PR aberto e histórico exclusivo sem descarte seguro comprovado.

## Próximas etapas

1. Acompanhar a CI do head atual e corrigir somente falhas confirmadas.
2. Atualizar esta evidência para o SHA/run final, fazer self-audit do diff e obter revisão independente.
3. Manter draft enquanto CI/revisão estiverem pendentes; não declarar limpeza de branches nem validação em hardware sem prova.
