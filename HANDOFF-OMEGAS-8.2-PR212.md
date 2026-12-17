# Handoff — OMEGAS 8.2 · PR #212

Atualizado: 2026-12-17

## Estado

- Repositório: [viluadmcontas2-dot/OMEGAS-V8.2](https://github.com/viluadmcontas2-dot/OMEGAS-V8.2)
- Branch ativa: `codex/omegas-82-autocal-guiado`
- PR: [#212](https://github.com/viluadmcontas2-dot/OMEGAS-V8.2/pull/212), aberto como draft
- Base: `feat/diario-store-hardened`, SHA `7024dd975b1953c7c259a2c923a690ef9b3ea222`
- Último head observado antes deste handoff: `6ee2ff0adc80a466de448f31a398789011b96f3e`
- A pasta local desta sessão não é clone do projeto. O conector do GitHub atualiza arquivos, mas não oferece terminal de checkout nem exclusão de branches.

## Escopo implementado no PR

- AutoCal orientado por zonas Gasolina/GNV ausentes, MAP recomendado e zona fixável.
- Seleção e limpeza de pontos/zonas com uma confirmação e validação de sessão/leitura antes da API nativa em lote.
- Preferências concentram ajustes e ações avançadas; Sessões fica sob Ferramentas para encurtar a navegação principal.
- Barra compacta de telemetria e visão geral com amostras ao vivo.
- Anti-apagão só alterna pelo controle próprio; o card mostra estado separado.
- Cobertura automatizada de navegação e layout em resoluções paisagem/retrato. Nenhum teste com ECU física.

## Validação do head

Runs [50129471494](https://github.com/viluadmcontas2-dot/OMEGAS-V8.2/actions/runs/50129471494) e [50129482355](https://github.com/viluadmcontas2-dot/OMEGAS-V8.2/actions/runs/50129482355), no SHA `6ee2ff0`:
- Kotlin/JVM e Android lint passaram.
- JavaScript/navegador continuava em execução na última consulta.
- Python e grafo falharam porque `docs/grafo/producao.json` não corresponde à saída atual de `tools/grafo_producao.py`.
- O teste de rota que falhou no ciclo anterior foi corrigido em `27a1b5eefc29d69211319b9ea2ac98315e2d45e8`.
- Corrijo o registro anterior: o artefato `omegas-grafo` contém o checkout após a checagem, não a saída regenerada do script. Copiar esse artefato para `docs/grafo` não validou nem sincronizou os documentos. É necessário executar `python3 -B tools/grafo_producao.py` no checkout da branch e enviar os arquivos realmente gerados; depois repetir CI no SHA resultante.

## Revisão e limites

- Não há revisão independente confirmada no head atual; VVM-16 se refere a SHA antigo.
- APK, leitura/gravação real, USB e uso em veículo não foram validados.
- Nenhuma branch antiga foi excluída. O conector não oferece a operação e o inventário conhecido inclui branches de arquivo/evidência, PR aberto e histórico exclusivo sem descarte seguro confirmado.

## Próximas etapas

1. Abrir o checkout real da branch e executar o gerador do grafo sem `--check`; revisar o diff e enviar apenas as saídas geradas.
2. Esperar a conclusão de JavaScript/navegador para o SHA atual.
3. Repetir toda a CI após sincronizar o grafo e resolver somente falhas confirmadas.
4. Obter revisão independente do SHA final.
5. Manter o PR draft até CI e revisão atualizadas. Registrar limites de hardware; não declarar branches limpas enquanto a auditoria/exclusão não puder ser feita.
