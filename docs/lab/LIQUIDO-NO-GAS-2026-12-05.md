# Gasolina durante o "modo gás" — resultado de 2026-12-04/05 (Peugeot 208 Firefly 1.0 flex + GNV, MP48)
Só leitura. Nada foi gravado na ECU nem na central. Scripts em `tools/liquido-rascunho/` (a consolidação em `tools/liquido_audit.py` está delegada ao Codex, parada por limite de cota até 22:07).
Níveis: MEDIDO = número observado · INDÍCIO = coerente, não fechado · PESQUISA = vem de fonte externa resumida pelo Anti-Gravity (não verificada por mim) · ABERTO.

## 1. Quanto líquido entra no "modo gás" (MEDIDO)
Definição: byte 11 com bit 0x10 (gás), sem bit 0x04 (corte), pulso do gás (bytes 6-7) = 0, rpm ≥ 400 e ECU pedindo ≥ 1 ms. Peso = pedido da ECU × rpm/120 × 3 cilindros.
| Conjunto | Motor ligado medido | Tempo em "líquido no gás" | Combustível pedido que saiu líquido (no gás) | Episódios/h |
|---|---|---|---|---|
| 4/12 (S20, 3 partidas) | 19 min | 6,9 % | **3,4 %** (+1,3 % em modo líquido) | ~405 (mediana 0,6 s, p90 2,1 s, máx 3,5 s) |
| 29/11 (Oppo, 16 trechos) | 122 min | 1,0 % | **0,7 %** (+ partidas e testes em líquido) | 80–275 |
Leitura: com estes dados, o líquido medido é **pequeno (≈ 1–5 % do combustível)**. Se o gasto real é bem maior, ele não aparece como troca de modo nem como episódio no gás; falta a medida na bomba (seção 6).
Limite: só 19 min de 4/12 (o link USB caiu muito), então a amostra é pequena.

## 2. O que dispara os episódios (4/12, 159 episódios; 29/11, 234)
| Gatilho | 4/12 | 29/11 | Leitura |
|---|---|---|---|
| rpm < 1000 e dRPM ≤ −30 (queda no baixo giro) | 26 % | 29 % | INDÍCIO de anti-apagão (limiar atual [1000, 90, 1500 ms, 2, 30]; dRPM mediano −114/−149) |
| marcha lenta sem queda | 16 % | 20 % | pós-efeito do anti-apagão ou outra proteção (ABERTO) |
| queda forte com rpm ≥ 1000 | 18 % | 6 % | INDÍCIO de anti-apagão |
| "outro": ~1850–2150 rpm, MAP ~200 mbar | 35 % | 39 % | desaceleração leve; **não confirmado que é gasolina** (a ECU pede ≥ 1 ms, mas o corte pode estar só atrasado) |
| depois de corte | 3 % | 5 % | retomada |
| carga alta (MAP ≥ 800) | 3 % | 0 % | desprezível |
Byte 10 vale 8 ou 16 quase só nesses momentos (994 de 9644 quadros hoje), com pulso do gás = 0. É forte candidato a "flag de intervenção". ABERTO (precisa de OBD no mesmo instante).

## 3. Partidas (MEDIDO)
- Parâmetros lidos em 29/11: `GIRI_MIN_CAMBIO` = 1200 rpm; "Partida a gás com motor quente" desligada; troca por temperatura da água ligada; `RITARDO_CAMBIO` = 35 (unidade ABERTA).
- De 7 trocas líquido→gás, **4 ocorreram quando a rotação cruzou ~1200** (1201, 1268, 1286, 1321 rpm) depois de dezenas de segundos a 740–880 rpm em gasolina. As outras 3 (rotação já alta) esperaram 19, 91 e 492 s: outro limitante (temperatura/atraso/pressão), ABERTO.
- Duração medida em gasolina após a partida: 13 s e 19 s (4/12), 91–98 s (partida fria de 29/11).
- Consequência: se o carro fica parado em marcha lenta depois da partida, ele **permanece na gasolina até alguém acelerar**.

## 4. Gás mais rico que o necessário (MEDIDO em 29/11, não revalidado)
Marcha lenta: gás STFT −12,6 / LTFT −14,0 contra gasolina +6,2 / −19,3. `k-sugerido-2026-11-29.md`: K 8–18 % alto em MAP 0,35 (ALTA), 0,55–0,65 (ALTA), 0,75–0,85 (ALTA). Gás rico gasta mais GNV e esvazia o cilindro mais cedo, o que empurra o carro para a gasolina.
**Atenção:** o cache do app (`k_factor_cache.json`) e o diário de refinamento mostram a curva K **plana em 1,55** (25395 em todos os 30 pontos), diferente da curva de 29/11 (1,40–1,52) e do último "conferência" de 30/11 (≈1,45–1,51). Não sei qual é o valor real hoje: precisa ser relido da central antes de qualquer proposta.

## 5. Conexão USB (MEDIDO, afeta tudo)
Em 4/12: 21 erros "Connection closed / get_status failed", 17 sessões em 34 min, leituras da central "incompletas", laço de 30+ tentativas de abrir sessão às 21:00. O S20 estava **sem carregar** (bateria 46→41 % em minutos). A central do carro funciona sozinha, então isso não muda o consumo, mas deixa o app cego. Causa provável: cabo/OTG instável e alimentação (INDÍCIO). Ação feita: Ômegas adicionado à exceção de economia de bateria (`deviceidle whitelist`).

## 6. Propostas (NÃO aplicadas; escrita na central é só com "grava" do dono)
| # | Mudança | Ganho esperado | Risco | Evidência |
|---|---|---|---|---|
| 1 | Reler a central inteira com USB estável (parâmetros e curva K) | base para tudo | nenhum (leitura) | seções 4–5 |
| 2 | Ligar "Partida a gás com motor quente" | menos gasolina em partidas quentes (13–19 s cada; mais se o carro ficar parado) | afogamento se bico de gás vazar (PESQUISA) | seção 3 |
| 3 | `GIRI_MIN_CAMBIO` 1200 → ~1000 | troca ao gás com pequena aceleração, sem exigir 1200 | troca instável em marcha lenta fria (PESQUISA: faixa típica 1200–1600) | 4 de 7 trocas |
| 4 | Corrigir K só nas faixas de confiança ALTA, depois de reler a curva | −5 a −15 % no gás nessas faixas (estimativa) | mistura pobre se errar (precisa medir de novo) | seção 4 |
| 5 | **Não mexer no anti-apagão** esta noite | — | enfraquecer pode apagar o motor com passageiro | anti-apagão custa só ~2 % do combustível (seção 2) |
Medida que decide: **abastecer o tanque de gasolina até o mesmo ponto, anotar km e litros por 3 abastecimentos**. Sem isso não existe medida objetiva do líquido (OBD 2F oscila 8–46 %; o relógio de consumo do painel PSA é calculado pela injeção que a ECU "pede", não pelo que sai do tanque: PESQUISA/INFERIDO).

## 7. Fontes e pendências
Pesquisa externa: job `agent-delegation/job-76f353b46337` (Anti-Gravity). Pendente: Codex consolidar `tools/liquido_audit.py` (jobs `job-120820531130` / `job-be8cbcbc3770`, limite de cota até 22:07).

## 8. Auditoria consolidada (`tools/liquido_audit.py`)
Script consolidado em `tools/liquido_audit.py` (Python 3 puro, somente leitura de `.ndjson`), usando exatamente as definições do brief (`BRIEF-LIQUIDO-2026-12-05.md`).

### 8.1 Saída em `data/s20-dez/live-1796421491276.ndjson`
```text
$ python3 tools/liquido_audit.py data/s20-dez/live-1796421491276.ndjson
[live-1796421491276.ndjson] quadros=9644 dur=18.8 min | tempo: gas 964.8s (85.5%), corte 68.2s (6.0%), liq_no_gas 78.2s (6.9%), modo_liq 16.7s (1.5%)
  combustivel pedido: liq_no_gas 3.4% (+modo_liq 1.3%) | episodios=127 (405/h)
  ep dur: med 0.62s, p90 2.06s, max 3.5s | rpm0 med 1087, rmin med 980, dRPM0 med -59
  gatilhos: queda_rotacao_baixa(rpm<1000,dRPM<=-30)=35 (28%), marcha_lenta_sem_queda=12 (9%), queda_forte_rpm>=1000=27 (21%), outro=44 (35%), apos_corte(<1s)=5 (4%), carga_alta(MAP>=800)=4 (3%)
  partida_gasolina (seg 2): 18.9s ate 1a troca | rpm_troca=2384 (antes 1109..3057, inicio 862) | b12 39->39
================================================================================
TOTAL (1 sessoes, 18.8 min = 1127.8s):
  tempo: gas 964.8s (85.5%), corte 68.2s (6.0%), liq_no_gas 78.2s (6.9%), modo_liq 16.7s (1.5%)
  combustivel pedido: liq_no_gas 3.4% (+modo_liq 1.3%)
  episodios: 127 (405/h) | dur med 0.62s, p90 2.06s, max 3.5s
  classificacao dos gatilhos:
    outro                                      n= 44 (34.6%) | rpm med 1861 | MAP med  198 | dRPM med    0
    queda_rotacao_baixa(rpm<1000,dRPM<=-30)    n= 35 (27.6%) | rpm med  872 | MAP med  600 | dRPM med -118
    queda_forte_rpm>=1000                      n= 27 (21.3%) | rpm med 1094 | MAP med  384 | dRPM med  -95
    marcha_lenta_sem_queda                     n= 12 ( 9.4%) | rpm med  864 | MAP med  697 | dRPM med  114
    apos_corte(<1s)                            n=  5 ( 3.9%) | rpm med 1756 | MAP med  178 | dRPM med  -97
    carga_alta(MAP>=800)                       n=  4 ( 3.1%) | rpm med 1109 | MAP med  889 | dRPM med   68
  partidas em gasolina: 1 com troca para gas, 0 sem troca no trecho
    live-1796421491276.ndjson seg 2: 18.9s em gasolina -> troca a 2384 rpm (antes 1109..3057, b12 39->39)
```

### 8.2 Saída em `data/oppo/*.ndjson`
```text
$ python3 tools/liquido_audit.py data/oppo/*.ndjson
[live-1795926900510.ndjson] quadros=3022 dur=4.0 min | tempo: gas 219.0s (90.7%), corte 12.5s (5.2%), liq_no_gas 9.9s (4.1%), modo_liq 0.0s (0.0%)
  combustivel pedido: liq_no_gas 2.5% (+modo_liq 0.0%) | episodios=27 (403/h)
  ep dur: med 0.46s, p90 0.86s, max 1.6s | rpm0 med 1782, rmin med 1711, dRPM0 med -16
  gatilhos: queda_rotacao_baixa(rpm<1000,dRPM<=-30)=8 (30%), marcha_lenta_sem_queda=3 (11%), outro=14 (52%), apos_corte(<1s)=2 (7%)
[live-1795927305466.ndjson] quadros=11756 dur=15.7 min | tempo: gas 539.5s (57.1%), corte 56.3s (6.0%), liq_no_gas 8.1s (0.9%), modo_liq 341.0s (36.1%)
  combustivel pedido: liq_no_gas 0.4% (+modo_liq 27.1%) | episodios=23 (88/h)
  ep dur: med 0.44s, p90 0.69s, max 0.9s | rpm0 med 1398, rmin med 1398, dRPM0 med -39
  gatilhos: queda_rotacao_baixa(rpm<1000,dRPM<=-30)=6 (26%), marcha_lenta_sem_queda=4 (17%), queda_forte_rpm>=1000=4 (17%), outro=8 (35%), apos_corte(<1s)=1 (4%)
[live-1795928463440.ndjson] quadros=3209 dur=4.1 min | tempo: gas 0.0s (0.0%), corte 0.0s (0.0%), liq_no_gas 0.0s (0.0%), modo_liq 245.1s (100.0%)
  combustivel pedido: liq_no_gas 0.0% (+modo_liq 100.0%) | episodios=0 (0/h)
  partida_gasolina (seg 1): 292.3s SEM troca no trecho | rpm_inicio=872 | b12=58
[live-1795928762264.ndjson] quadros=3478 dur=4.6 min | tempo: gas 195.9s (70.4%), corte 0.0s (0.0%), liq_no_gas 0.3s (0.1%), modo_liq 82.3s (29.5%)
  combustivel pedido: liq_no_gas 0.3% (+modo_liq 34.9%) | episodios=1 (13/h)
  ep dur: med 0.57s, p90 0.57s, max 0.6s | rpm0 med 1286, rmin med 1286, dRPM0 med 177
  gatilhos: outro=1 (100%)
  partida_gasolina (seg 1): 98.0s ate 1a troca | rpm_troca=1286 (antes 855..1115, inicio 1345) | b12 43->45
[live-1795929110736.ndjson] quadros=8648 dur=10.6 min | tempo: gas 551.0s (86.5%), corte 6.3s (1.0%), liq_no_gas 6.1s (1.0%), modo_liq 73.7s (11.6%)
  combustivel pedido: liq_no_gas 0.8% (+modo_liq 7.7%) | episodios=17 (96/h)
  ep dur: med 0.44s, p90 0.79s, max 0.9s | rpm0 med 2063, rmin med 1997, dRPM0 med -6
  gatilhos: queda_rotacao_baixa(rpm<1000,dRPM<=-30)=4 (24%), marcha_lenta_sem_queda=2 (12%), outro=11 (65%)
[live-1795929876893.ndjson] quadros=3981 dur=5.3 min | tempo: gas 0.0s (0.0%), corte 0.0s (0.0%), liq_no_gas 0.0s (0.0%), modo_liq 320.8s (100.0%)
  combustivel pedido: liq_no_gas 0.0% (+modo_liq 100.0%) | episodios=0 (0/h)
  partida_gasolina (seg 1): 391.4s SEM troca no trecho | rpm_inicio=874 | b12=37
[live-1795930274173.ndjson] quadros=7974 dur=10.7 min | tempo: gas 507.3s (79.2%), corte 50.1s (7.8%), liq_no_gas 6.6s (1.0%), modo_liq 76.9s (12.0%)
  combustivel pedido: liq_no_gas 0.7% (+modo_liq 17.2%) | episodios=23 (129/h)
  ep dur: med 0.36s, p90 0.68s, max 0.7s | rpm0 med 801, rmin med 794, dRPM0 med -49
  gatilhos: queda_rotacao_baixa(rpm<1000,dRPM<=-30)=10 (43%), marcha_lenta_sem_queda=5 (22%), queda_forte_rpm>=1000=1 (4%), outro=6 (26%), apos_corte(<1s)=1 (4%)
  partida_gasolina (seg 1): 91.3s ate 1a troca | rpm_troca=1938 (antes 1808..1982, inicio 2621) | b12 60->62
[live-1795931067336.ndjson] quadros=12428 dur=16.7 min | tempo: gas 464.5s (46.5%), corte 67.4s (6.7%), liq_no_gas 6.4s (0.6%), modo_liq 461.1s (46.1%)
  combustivel pedido: liq_no_gas 0.5% (+modo_liq 20.1%) | episodios=20 (72/h)
  ep dur: med 0.35s, p90 0.81s, max 0.8s | rpm0 med 1946, rmin med 1838, dRPM0 med -12
  gatilhos: queda_rotacao_baixa(rpm<1000,dRPM<=-30)=5 (25%), marcha_lenta_sem_queda=2 (10%), queda_forte_rpm>=1000=2 (10%), outro=9 (45%), apos_corte(<1s)=2 (10%)
  retorno_gasolina (seg 1): 567.3s ate 1a troca | rpm_troca=1201 (antes 866..1177, inicio 1933) | b12 52->43
[live-1795932299760.ndjson] quadros=3087 dur=3.8 min | tempo: gas 229.3s (100.0%), corte 0.0s (0.0%), liq_no_gas 0.0s (0.0%), modo_liq 0.0s (0.0%)
  combustivel pedido: liq_no_gas 0.0% (+modo_liq 0.0%) | episodios=0 (0/h)
[live-1795932577948.ndjson] quadros=3164 dur=4.2 min | tempo: gas 250.8s (100.0%), corte 0.0s (0.0%), liq_no_gas 0.0s (0.0%), modo_liq 0.0s (0.0%)
  combustivel pedido: liq_no_gas 0.0% (+modo_liq 0.0%) | episodios=0 (0/h)
[live-1795932962814.ndjson] quadros=2069 dur=2.5 min | tempo: gas 152.1s (100.0%), corte 0.0s (0.0%), liq_no_gas 0.0s (0.0%), modo_liq 0.0s (0.0%)
  combustivel pedido: liq_no_gas 0.0% (+modo_liq 0.0%) | episodios=0 (0/h)
[live-1795933150576.ndjson] quadros=1784 dur=2.2 min | tempo: gas 125.7s (95.9%), corte 0.9s (0.7%), liq_no_gas 4.5s (3.4%), modo_liq 0.0s (0.0%)
  combustivel pedido: liq_no_gas 2.8% (+modo_liq 0.0%) | episodios=10 (275/h)
  ep dur: med 0.42s, p90 1.24s, max 1.2s | rpm0 med 742, rmin med 678, dRPM0 med -4
  gatilhos: queda_rotacao_baixa(rpm<1000,dRPM<=-30)=4 (40%), marcha_lenta_sem_queda=4 (40%), queda_forte_rpm>=1000=1 (10%), outro=1 (10%)
[live-1795933311296.ndjson] quadros=12983 dur=15.9 min | tempo: gas 605.4s (63.5%), corte 100.7s (10.6%), liq_no_gas 18.4s (1.9%), modo_liq 229.4s (24.1%)
  combustivel pedido: liq_no_gas 0.8% (+modo_liq 28.8%) | episodios=61 (230/h)
  ep dur: med 0.27s, p90 0.73s, max 1.1s | rpm0 med 1624, rmin med 1561, dRPM0 med -1
  gatilhos: queda_rotacao_baixa(rpm<1000,dRPM<=-30)=14 (23%), marcha_lenta_sem_queda=12 (20%), queda_forte_rpm>=1000=4 (7%), outro=24 (39%), apos_corte(<1s)=6 (10%), carga_alta(MAP>=800)=1 (2%)
  retorno_gasolina (seg 1): 207.2s ate 1a troca | rpm_troca=3048 (antes 2743..3114, inicio 2915) | b12 55->61
[live-1795934453299.ndjson] quadros=1256 dur=1.7 min | tempo: gas 0.0s (0.0%), corte 0.0s (0.0%), liq_no_gas 0.0s (0.0%), modo_liq 101.2s (100.0%)
  combustivel pedido: liq_no_gas 0.0% (+modo_liq 100.0%) | episodios=0 (0/h)
  partida_gasolina (seg 1): 121.4s SEM troca no trecho | rpm_inicio=2239 | b12=54
[live-1795934580822.ndjson] quadros=3471 dur=4.6 min | tempo: gas 234.6s (84.3%), corte 40.8s (14.7%), liq_no_gas 3.0s (1.1%), modo_liq 0.0s (0.0%)
  combustivel pedido: liq_no_gas 1.0% (+modo_liq 0.0%) | episodios=10 (129/h)
  ep dur: med 0.27s, p90 0.77s, max 0.8s | rpm0 med 802, rmin med 770, dRPM0 med 80
  gatilhos: queda_rotacao_baixa(rpm<1000,dRPM<=-30)=2 (20%), marcha_lenta_sem_queda=6 (60%), outro=2 (20%)
[live-1795934926397.ndjson] quadros=11466 dur=15.4 min | tempo: gas 404.1s (43.7%), corte 39.5s (4.3%), liq_no_gas 11.3s (1.2%), modo_liq 470.1s (50.8%)
  combustivel pedido: liq_no_gas 1.3% (+modo_liq 5.4%) | episodios=30 (117/h)
  ep dur: med 0.47s, p90 1.03s, max 1.3s | rpm0 med 864, rmin med 828, dRPM0 med -79
  gatilhos: queda_rotacao_baixa(rpm<1000,dRPM<=-30)=14 (47%), marcha_lenta_sem_queda=4 (13%), queda_forte_rpm>=1000=2 (7%), outro=10 (33%)
  retorno_gasolina (seg 1): 577.9s ate 1a troca | rpm_troca=1321 (antes 741..882, inicio 418) | b12 48->49
(ignoradas 6 sessoes com < 500 quadros MP48 ou duracao 0s)
================================================================================
TOTAL (16 sessoes, 122.2 min = 7329.6s):
  tempo: gas 4479.0s (61.1%), corte 374.5s (5.1%), liq_no_gas 74.6s (1.0%), modo_liq 2401.5s (32.8%)
  combustivel pedido: liq_no_gas 0.7% (+modo_liq 28.4%)
  episodios: 222 (109/h) | dur med 0.39s, p90 0.77s, max 1.6s
  classificacao dos gatilhos:
    outro                                      n= 86 (38.7%) | rpm med 2160 | MAP med  227 | dRPM med    2
    queda_rotacao_baixa(rpm<1000,dRPM<=-30)    n= 67 (30.2%) | rpm med  735 | MAP med  933 | dRPM med -148
    marcha_lenta_sem_queda                     n= 42 (18.9%) | rpm med  803 | MAP med  864 | dRPM med  157
    queda_forte_rpm>=1000                      n= 14 ( 6.3%) | rpm med 2017 | MAP med  222 | dRPM med  -76
    apos_corte(<1s)                            n= 12 ( 5.4%) | rpm med 1728 | MAP med  183 | dRPM med  -15
    carga_alta(MAP>=800)                       n=  1 ( 0.5%) | rpm med 1009 | MAP med  825 | dRPM med  144
  partidas em gasolina: 2 com troca para gas, 3 sem troca no trecho (+3 retornos liq->gas no meio do trecho)
    live-1795928762264.ndjson seg 1: 98.0s em gasolina -> troca a 1286 rpm (antes 855..1115, b12 43->45)
    live-1795930274173.ndjson seg 1: 91.3s em gasolina -> troca a 1938 rpm (antes 1808..1982, b12 60->62)
    live-1795931067336.ndjson seg 1 (retorno): 567.3s em gasolina -> troca a 1201 rpm (antes 866..1177, b12 52->43)
    live-1795933311296.ndjson seg 1 (retorno): 207.2s em gasolina -> troca a 3048 rpm (antes 2743..3114, b12 55->61)
    live-1795934926397.ndjson seg 1 (retorno): 577.9s em gasolina -> troca a 1321 rpm (antes 741..882, b12 48->49)
```

## 9. Anti-apagão decifrado (2026-12-04 noite)
Pesquisa externa (Anti-Gravity, job-008f4d13a1b6; fóruns RU/IT/PL + manuais Zavoli BORA/AEB): `ANTI_STALLO` (0x0133) = [0] rpm abaixo do qual atua · [1] queda de rotação (rpm/ciclo) que dispara · [2] tempo máximo em ms · [3] histerese · [4] queda que libera antes do tempo. [CONFIRMADO só rótulos; efeito interno INFERIDO].
Teste nos dados de 29/11 (parâmetros conhecidos [1000, 90, 1500, 2, 30]), 95 inícios de episódio: 97% tiveram queda ≤ −90 rpm/ciclo nos 5 quadros anteriores e a rotação mediana no início foi 753 rpm → o limiar [1]=90 em rpm/ciclo e o [0]=1000 batem 1:1 (MEDIDO). Duração até voltar ao gás: mediana 0,35 s, máx 0,72 s; nenhum chegou ao teto de 1,5 s. Volta quando a rotação sobe (dRPM mediano +492).
Hoje (4/12; parâmetros atuais DESCONHECIDOS, último registro 30/11 = [1000, 100, 1500, 2, 20]): 79% dos inícios com queda ≤ −90, rotação mediana no início 920 rpm, duração mediana 0,52 s; em marcha lenta estável o gás zerou 5,4% do tempo contra 0,2% em 29/11. Indício de que está mais sensível hoje, mas só relendo a central (somente leitura) fecha.
Custo medido do anti-apagão: ~0,35–0,5 s por disparo; 100/h (29/11) a 405/h (4/12) → 0,7% a 3,4% do combustível pedido. Não explica sozinho um gasto alto de líquido.
