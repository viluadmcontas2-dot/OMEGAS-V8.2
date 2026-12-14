# CHANGELOG — branch feat/didatico-bins-k (base: OMEGASCANONICO 5a286bbb)

## Etapa 0 — 95e2d0ca
- Bins de RPM do mapa K editáveis (vetor GIRI_PER_K 0x003D): prévia + 2º toque, validação do vetor inteiro. Nada grava sozinho.
- Anti-apagão: os 5 campos ganham descrição de efeito (sem "efeito desconhecido").

## Etapa 1 — ca81f709 (agy)
- Diagnóstico embarcado SOMENTE LEITURA: OBD persistente (AT/01/03 apenas, travado por teste), eventos com janela 5 s, volta automática à gasolina classificada, aprendizado da gasolina (Welford), sugestões K/anti-apagão (só exibe), rastreio de mudanças de parâmetros, exportação externa em Download/Omegas.

## Etapa 2 — aa314c0c (agy)
- Motor de correlação cruzada configuração×desempenho, linha do tempo unificada com regime, referência de gasolina por linha, OBD virtual (estimado), aprendizado online (RLS/Welford/deriva), confiabilidade de dados.

## Etapa 3 — em andamento (agy)
- Gerador de correção de equivalência: mapa K por rpm×MAP e curva K por petrol_ms (±5%), correção restante, patch em markdown.
