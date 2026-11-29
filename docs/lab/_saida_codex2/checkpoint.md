# Checkpoint do estudo de 29/11/2026

Espelho local verificado, 188 de 188 arquivos conferem com o manifesto. Iniciadas a reprodução das quatro trocas e a associação das 257 leituras ao catálogo. Resultados pendentes. Nenhum acesso ao veículo.

## Primeiros resultados

- Assinatura executada nos 22 arquivos. Seis candidatos pela regra curta e quatro com a janela ±5 s sem corte ou transição (3 GNV → gasolina e 1 gasolina → GNV). Três têm OBD. O detector exploratório disparou em 0/3. Controles fora do arquivo de ajuste tiveram 15/293 disparos. JSON e script salvos.
- Snapshot tem 257 chaves com estado OK. O contador do exportador informa 261. A tabela está em montagem.
- Reprodução da equivalência divergente. O script fornecido retorna 0,029/0,027 bar (n=21 pontos). Incluindo a tolerância escrita no método, retorna 0,026/0,020 bar (n=20). Dossiê esperava 0,028/0,021 bar.

## Fechamento

- **MEDIDO na MP48** — bytes 6–7 em 4/4 janelas. A mediana do pulso por evento em GNV ficou entre 9,33 e 17,81 ms. Na gasolina foi 0 ms nas quatro. O byte 11 fornece a referência da troca. Os limites dos eventos no relógio da captura estão no JSON.
- **ABERTO no OBD** — 0/3 alertas nas trocas com cobertura (IC95 de Wilson exploratório 0–56,2%). Uma das quatro sem respostas OBD na janela. Controles fora do arquivo de ajuste 15/293 alertas (5,1%, IC95 exploratório 3,1–8,3%, janelas com dependência serial). A avaliação recebeu o centro da MP48 e não estima alertas por hora.
- **MEDIDO no inventário** — os 257 brutos conferem com o log serial. São 261 respostas OK, 248 pedidos distintos, quatro repetições das linhas de progressão e nove pares de aliases. Interpretação de 30 MEDIDO, 199 INDÍCIO e 28 ABERTO. Há 59 chaves sinalizadas para revisão. Arquivos `registros_decodificados.json` e `registros_decodificados.md`.
- **Verificações** — execução do script nas 22 capturas, conferência dos 34 bytes por janela, paridade dos 257 nomes e brutos entre fonte, JSON e tabela, e manifesto com 188/188 hashes. A divergência preliminar da equivalência continuou em outros snapshots. As outras quatro reproduções preliminares ficaram pendentes.
- **Próximo passo** — piloto novo com 10 trocas pelo dono, 5 por direção em marcha lenta, com MP48 e OBD sincronizados. Aplicar depois os critérios prospectivos do JSON a sessões novas, incluindo períodos sem troca.

## Decodificador Bluetooth do ELM327 — início

Escopo desta rodada: três artefatos locais em `docs/lab/_saida_codex2/` (decodificador, teste sintético e guia). Arquivos anteriores preservados. HEAD remoto consultado em `108fc910f0c296e16f0a309498104ea60339a446`. Graphify indisponível neste ambiente. Validação planejada só por arquivo sintético, sem aparelho nem veículo.

### Fechamento do decodificador

- Arquivos entregues: `btsnoop_rfcomm.py`, `test_btsnoop_rfcomm.py` e `btsnoop_rfcomm.md`.
- Resultado: 11 testes sintéticos passaram. O teste recuperou os dois sentidos e os instantes UTC, juntou texto dividido e mediu 2 envios de `010C` com período de 1,5 s na amostra. Leitura do caminho padrão dentro de um ZIP sintético e saída via linha de comando também conferidas.
- Falhas de teste corrigidas: um intervalo esperado atravessava uma perda e o vetor de FCS juntava o endereço de um quadro ao FCS de outro. A suíte final está verde. Graphify indisponível. HEAD canônico conferido no início e no fim, sem mudança.
- Próximo passo: conferir o formato em um `btsnoop_hci.log` já coletado pelo dono, se houver. Sem acesso ao aparelho ou ao veículo, sem Mode 22, sem publicação e sem conclusão sobre o carro.
