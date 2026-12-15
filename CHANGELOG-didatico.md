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

## 8.3.1-ia (versionCode 804)
- Anti-apagão: só o interruptor (trilha do switch) liga/desliga; toque no cartão, no texto ou na pílula fora da trilha não faz nada (teclado/acessibilidade seguem valendo). Área de toque da trilha ampliada.
- Bins de RPM do mapa K (GIRI_PER_K 0x003D) já editáveis desde 95e2d0ca (Conferir → Gravar, 12 bins, crescente, gap mínimo 100 rpm, 500-8000 rpm); sem mudança nesta versão.
