# Handoff — OMEGAS 8.2 · PR #212

Atualizado: 2026-12-17

## Estado

- Repositório: [viluadmcontas2-dot/OMEGAS-V8.2](https://github.com/viluadmcontas2-dot/OMEGAS-V8.2)
- Branch: `codex/omegas-82-autocal-guiado`
- PR: [#212](https://github.com/viluadmcontas2-dot/OMEGAS-V8.2/pull/212), draft/aberto
- Base: `feat/diario-store-hardened`, SHA `7024dd975b1953c7c259a2c923a690ef9b3ea222`
- Barra: fonte de combustível “No gás”/“Na gasolina”; sem quadro “Sem sinal”.
- Responsividade: teste contempla 6 destinos principais, incluindo Visão geral, e 17 combinações de tela/fonte.
- Limpeza conservadora de CSS removeu 63 regras sem referência, reduzindo aproximadamente 4,2 KB; ferramenta oficial agora relata zero seletores/regras mortos.
- Geradores oficiais de grafo e cobertura rodam em checkout temporário completo. Últimos arquivos gerados no head anterior passaram em `grafo_producao.py --check`, `cobertura_re.py --check` e `cobertura_html.py --check`.

## Escopo entregue

- AutoCal guiado por cobertura de zonas e MAP útil, com opção de fixar zona.
- Limpeza seletiva de pontos/zonas com confirmação única e validação de sessão/leitura antes da API nativa em lote.
- Preferências concentram ajustes e ações avançadas; Sessões permanece acessível por Ferramentas.
- Barra compacta de tensão, MAP, injeção, RPM, temperatura, pressão absoluta e diferencial do gás; visão geral com amostras ao vivo.
- Anti-apagão só alterna pelo interruptor; estado textual separado.
- Layout projetado e automatizado para resoluções paisagem/retrato. Sem ECU física conectada.

## Verificação e pendências

- Run [50135525466](https://github.com/viluadmcontas2-dot/OMEGAS-V8.2/actions/runs/50135525466), SHA `9a8c2e36`: Python, grafo, Kotlin/JVM e Android lint passaram. JS apontou um contrato que ainda listava cinco abas sem `overview` e 63 seletores CSS mortos; array de rotas foi corrigido, CSS podado com script oficial, e o relatório local ficou em zero. O último ajuste de rótulos da barra e dos testes ocorreu depois desse run.
- Novo ciclo completo ainda precisa confirmar o head que contém as correções de rótulos, teste responsivo e CSS.
- Não há revisão independente confirmada no head atual (VVM-16 está associado a SHA anterior).
- APK, leitura/gravação real, USB e uso em veículo não foram validados.
- Nenhuma branch antiga foi excluída. O conector GitHub usado não expõe exclusão de refs; o inventário conhecido preserva branch de PR aberto, evidência/arquivo e histórico exclusivo sem descarte seguro comprovado.

## Próximas etapas

1. Acompanhar CI no head final e resolver falhas confirmadas.
2. Fazer self-audit do diff e atualizar esta evidência com o run final.
3. Manter o PR draft até CI e revisão independente atualizada passarem. Não declarar limpeza de branches ou validação em ECU sem prova.
