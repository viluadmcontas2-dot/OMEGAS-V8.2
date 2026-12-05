# OMEGAS — Base de conhecimento OBD × MP48 (Peugeot 208 1.0 Firefly, flex + GNV)

Este repositório reúne **tudo o que foi medido, calculado e extraído** em 28–29/11/2026 sobre a leitura simultânea de duas fontes do mesmo carro: o **OBD** (a ECU original, por Bluetooth) e a **central MP48** (o módulo do kit GNV, por USB). Ele existe para que qualquer agente ou pessoa construa tecnologia em cima de dados precisos, sem precisar voltar ao carro.

Regra de leitura: **tudo o que está nas seções 2 a 7 é fato medido ou lido no código**, com `n` e arquivo de origem. O que ainda não tem semântica fechada está listado, de forma explícita, na seção 5.

## 1. O sistema

| Item | Valor |
|---|---|
| Carro | Peugeot 208 1.0 2023, manual, motor Firefly 3 cilindros, 999 cc, aspirado, sem sensor MAF, flex, kit GNV |
| Central do kit | MP48 (resposta de telemetria `48 01`, 34 bytes, ~10,5 quadros/s) |
| Aparelho no carro | Oppo A40 (CPH2669): lê a MP48 por USB e o OBD (adaptador ELM327, nome `OBDII`) por Bluetooth, **no mesmo relógio** |
| Aparelho de análise | Galaxy S20 FE (Termux) |
| App | Ômegas (`com.omegas.v7.test`), branch `lab/obd-crossref` |

**Regras que valem para tudo daqui para frente:** a central e a ECU são **somente leitura** (nada de gravar mapa, curva, reset ou atuação); o Mode 22 (UDS) está **vetado**; nenhum dado pessoal (VIN) é guardado; só entram dados a partir de **28/11/2026**.

## 2. Mapa das pastas

| Pasta | Conteúdo | Use quando |
|---|---|---|
| `01-SISTEMA/` | Dossiê completo, métodos exatos de cada análise, auditoria byte a byte da MP48, os 26 PIDs com status (`26-PIDs-OBD-ledger.json`) | quiser entender como cada número foi obtido |
| `02-SESSOES/` | `pacote-madrugada.tar.xz` e `pacote-noite.tar.xz`: sessões deduplicadas, com manifesto (seção 4) | quiser dados prontos para análise |
| `03-CALCULOS-CAR-SCANNER/` | As 26 contas do Car Scanner em Kotlin (`CarScannerCalcs.kt`), testes, catálogo `CALCULOS-CAR-SCANNER.json` e `FORMULAS-REAIS-CAR-SCANNER.md` (constantes lidas no código dele) | for implementar consumo, potência, torque, boost |
| `04-RESULTADOS/` | Cruzamento MP48 × OBD, consumo, K sugerido, potência na roda gás × gasolina, calibração do GNV | quiser os resultados prontos |
| `05-FERRAMENTAS/` | Scripts: `sessao_bundle.py`, `replay.py`, `torque_gas_gasolina.py`, `ajuste_car_scanner.py`, `equivalencia_nativa.py`, `k_sugerido.py` | quiser reproduzir qualquer número |
| `MANIFESTO.sha256` | Soma de verificação de todos os arquivos | quiser provar que nada foi alterado |

As **sessões brutas completas** (taxa cheia, transações seriais, capturas ao vivo) ficam fora desta pasta, por tamanho: `OMEGAS-SESSOES-BRUTAS/` no Google Drive e `Documents/OMEGAS-TECNOLOGIA` no S20. O `INDEX.md` dela lista cada pasta.

## 3. As duas fontes de dados

### 3.1 OBD — 26 perguntas que a ECU original responde (Mode 01)
Não existem outros PIDs: a varredura completa foi feita. O Car Scanner usa só 6 destes (MAP, rotação, velocidade, borboleta, temperatura do ar, pressão barométrica).

| PID | Dado | Fórmula | Status medido |
|---|---|---|---|
| 010C | Rotação | (256A+B)/4 | **VALIDADO contra a MP48** (erro mediano 4 rpm, n=512) |
| 010B | Pressão do coletor (MAP) | A kPa | **VALIDADO contra a MP48** |
| 0142 | Tensão do módulo | (256A+B)/1000 V | **VALIDADO contra a MP48, só no gás** |
| 0104 | Carga calculada | A·100/255 | coerente |
| 0105 | Temperatura da água (ECU) | A−40 | coerente |
| 010D | Velocidade | A km/h | coerente |
| 010E | Avanço de ignição | A/2−64 | coerente |
| 010F | Temperatura do ar de admissão | A−40 | coerente |
| 0111 / 0145 / 0147 | Borboleta, relativa, B | A·100/255 | coerente |
| 0149 / 014A | Pedal D / E | A·100/255 | coerente |
| 0114 / 0115 | Sonda O₂ B1S1 / B1S2 | A/200 V | coerente |
| 0133 | Pressão barométrica | A kPa | coerente |
| 0103 | Estado do sistema de combustível | 1=aberta, 2=fechada | coerente |
| 0106 / 0107 | Correção rápida / longa, banco 1 | (A−128)·100/128 % | **sem validação** |
| 012F | Nível do tanque de gasolina | A·100/255 % | **ruim** (ver seção 6) |
| 011F | Tempo de motor | 256A+B s | não usado |
| 0101, 0113, 011C, 0121, 0193 | Monitores, sondas presentes, norma OBD, distância com luz acesa, dado do fabricante | — | constantes durante as viagens |

Tempo da amostra: use `midNs` (meio da consulta).

### 3.2 MP48 — quadro `48 01` (34 bytes, índice a partir de 0)
| Byte(s) | Dado | Conversão | Prova |
|---|---|---|---|
| 0–1 | Rotação | inteiro 16 bits, byte 0 = menos significativo | medido (r=0,974 com o OBD) |
| 2–3 | MAP cru | MAP(mbar) = 0,03829 × w + 93,83 | medido (erro 0,28 mbar) |
| 17–18 | MAP | inteiro 16 bits com sinal, mbar | medido |
| **6–7** | **Tempo de injeção do gás** | valor × 0,00256 ms | medido |
| **8–9** | **Pedido de gasolina da ECU** | valor × 0,00256 ms (existe também quando o carro roda a gás) | medido |
| 11 | Estado | 0x80/0x88 = gasolina; 0x90 = gás; bit 0x04 = corte de injeção; bit 0x10 = gás | medido |
| 13 | Nível do gás | 255 = vazio; satura em 252–254; cheio ≈ 19–21 | medido (seção 6) |
| 14–15 | Pressão do gás | inteiro 16 bits, ÷ 800 (unidade não conferida com manômetro) | escala do dossiê |
| 19 | Tensão | byte ÷ 16 V, só válido no gás | medido (OBD 0142) |
| 30–31 | Variação da rotação por ciclo (2 voltas) | inteiro 16 bits com sinal | medido (1,05× o OBD) |
| 24–25, 28–29 | Segunda bancada | — | lidos; sem uso nos resultados |

Os demais bytes (4, 5, 10, 16, 20–23, 26, 27, 32, 33) estão na seção 5.

## 4. As sessões e como ler os arquivos

**Recorte:** 28/11/2026 em diante. Nada anterior foi incluído.

### 4.1 Capturas ao vivo (`live-*.ndjson`) — MP48 + OBD no mesmo relógio
Uma linha JSON por evento: `{"k": tipo, "d": {...}}`.
- `mp48`: `{monoNs, hex}` — `hex` = os 34 bytes do quadro.
- `obd`: `{pid, monoNs, sendNs, midNs, wall, raw, multi, hex, name, value}`.
- `obd_state`: conexão Bluetooth (online/offline).
- `monoNs/1e9` = segundos desde o boot do aparelho: **diferenças são confiáveis; o valor absoluto não é a hora do relógio.** `wall` é a hora real em ms.
- Atenção: as linhas de hoje à noite (`oppo_obd.log`) repetem blocos quando o coletor reiniciou. Para análise use os pacotes de `02-SESSOES/` (deduplicados por `monoNs`/`midNs`) ou o `sessao_bundle.py`.

### 4.2 Pacotes prontos (`02-SESSOES/`)
Cada `.tar.xz` contém `raw/mp48.ndjson`, `raw/obd.ndjson`, `meta.json` e `MANIFESTO.sha256`. `replay.py <pasta>` confere o manifesto e recalcula os totais.

| Pacote | Período (hora local, 29/11) | Quadros MP48 | Leituras OBD | Linhas inválidas |
|---|---|---:|---:|---:|
| `pacote-madrugada` | 01:35 a 04:08 | 95.092 | 79.301 | 0 |
| `pacote-noite` | 19:21 a 22:11 (inclui gás, gasolina e o abastecimento) | 45.298 | 104.294 | 0 |

### 4.3 Sessões do app (`session_records/session_<data>_<hora>_*/`)
- Pasta `raw/`, com `frames_48_01.NNNN.tsv`, `tx.NNNN.tsv`, `heartbeat.NNNN.tsv` e `mm.NNNN.tsv`.
- `frames_48_01`: colunas `e_ms,hex` (`e_ms` em ms desde o início do segmento; `hex` = 34 bytes) — **taxa cheia da MP48**.
- `tx`: colunas `e_ms,class,status,ok,ms,req_hex,resp_hex,reason,error` — todas as transações seriais com a central, todas de classe `READ_ONLY`.
- **Estas sessões não contêm OBD.** O OBD só existe nas capturas ao vivo (4.1).
- No S20: 165 sessões do app, das quais 13 têm quadros da MP48 (36.204 quadros). No estudo (Oppo): 28 sessões de 29/11.

### 4.4 Relógios dos dois aparelhos
- No Oppo, MP48 e OBD usam o mesmo `monoNs`: não há alinhamento a fazer.
- Quando a MP48 está no S20 e o OBD no Oppo, o atraso entre os relógios é de **2,55 s** (2,55–2,60 s em 4 trechos, correlação de rotação ≥ 0,998; erro mediano 4 rpm, p90 31,7 rpm, n=512).

## 5. Campos sem semântica fechada (limites medidos)
| Byte / item | O que se sabe | Status |
|---|---|---|
| 12 | Água do redutor ≈ 109 − byte; fica 15,5 °C abaixo da água da ECU, com inclinação 0,32 °C/contagem | fórmula em aberto |
| 16 | Temperatura do gás = byte − 20; sem correlação útil com o OBD | em aberto |
| 10 | Vale 0 ou 8; 8 em 4 % dos quadros, sem relação com rpm, carga ou velocidade | em aberto |
| bit 0x01 do byte 11 | Aparece com gás = 0 ms | em aberto |
| 4, 5, 20–23, 26, 27, 32, 33 | Sempre 0 nas coletas | sem variação observada |
| Fórmula de vazão do Car Scanner (id 230) | Ajuste empírico R² 0,984; a fórmula está em outra classe do código dele | em aberto |
| Nível de combustível só pelo OBD | Acerta 75 % das janelas de 10 s contra 65 % por acaso | **não confiável** |

## 6. Resultados medidos
| Resultado | Valor | n | Onde conferir |
|---|---|---|---|
| Gás × pedido da ECU | gás(ms) = 2,01 + 2,13 × pedido(ms); R² 0,977; erro mediano 4,2 %, p90 11,2 % | 2.066 quadros | `04-RESULTADOS/cruzamento-s20-oppo/` |
| Estabilidade em dois trechos a gás | inclinação 2,30 (n=19.831) e 2,33 (n=2.469); o termo fixo varia: 1,57 e 0,34 ms; ajustando num trecho e testando no outro, erro mediano 6,7 % e 10,8 % | 22.300 quadros | `05-FERRAMENTAS/estabilidade_trechos.py` |
| Pulso do gás × MAP | R² 0,81; erro mediano 5,7 %; rotação, borboleta e carga não melhoram | 2.066 | idem |
| Pedido de gasolina da ECU nos dois modos | 228 ms/s a gás; 233 ms/s a gasolina | 1.409 s e 1.348 s | `pacote-noite` |
| Tempo de injeção a partir de MAP e rotação (tabela 40 mbar × 150 rpm) | erro mediano 1,9–3,4 %, p90 7–11 % | ver auditoria | `01-SISTEMA/auditoria-quadro-mp48-2026-11-29.md` |
| Equivalência nativa da central (curva pressão × tempo) | erro 0,02–0,03 bar; 6 pontos bem espalhados bastam | ver dossiê | `01-SISTEMA/DOSSIE-OMEGAS-2026-11-29.md` |
| Potência na roda a MAP 900–999 mbar, mesmo fluxo de ar | gás 10,9 kW (n=52); gasolina 14,8 kW (n=55); fluxo de ar (MAP×rpm) 2,67 e 2,72 milhões | 108 e 102 acelerações | `04-RESULTADOS/TORQUE-GAS-GASOLINA.md` |
| Retomadas a gás | tropeço 27 rpm/ciclo pior (IC95 14–40) e pico 39 maior (13–64) | 432 retomadas | dossiê |
| Consumo: velocidade-densidade × pedido da central | correlação 0,965 (Car Scanner: 0,893) | 82.388 quadros | `04-RESULTADOS/consumo_comparacao.md` |
| Tanque de gasolina (OBD) | cai 5,8 pontos/h a gás e 11,3 pontos/h a gasolina; degraus de ~1 ponto | 2 trechos de 33 min | `05-FERRAMENTAS/tanque_por_modo.py` |
| Calibração do GNV | 12,3 m³ levaram o byte 13 de ~254 para ~21 (~0,053 m³ por unidade, se linear) | 1 abastecimento | `04-RESULTADOS/CALIBRACAO-GNV-2026-11-29.md` |

Na comparação de potência as demais faixas de MAP não têm amostras nos dois combustíveis; massa (1.150 kg), CdA (0,61) e Crr (0,012) são **parâmetros informados**, não medidos.

## 7. Car Scanner: o que ele lê e como calcula
- Lê da ECU só: MAP (id 11), rotação (12), velocidade (13), borboleta (17), temperatura do ar (15, a cada ~234 s) e pressão barométrica (67, a cada ~205 s). Taxa dos quatro primeiros: 1,29 Hz (n=1.588).
- Os outros 29 sensores dele são **calculados**. As 26 contas estão em `03-CALCULOS-CAR-SCANNER/CarScannerCalcs.kt` (8 testes) e catalogadas no JSON.
- Constantes lidas direto do código dele (`FORMULAS-REAIS-CAR-SCANNER.md`): consumo l/100 km = vazão × 100 ÷ velocidade; potência kW = vazão(l/h) × 0,73 kg/L × 43,0 MJ/kg × 0,33 ÷ 3,6 (gasolina); torque = potência × 0,73549875 ÷ 1,35962 ÷ (2π·rpm/60) × 1000; boost = MAP − barométrica.

## 8. Como reproduzir
```
tar -xJf 02-SESSOES/pacote-noite.tar.xz -C /tmp/x
python3 05-FERRAMENTAS/replay.py /tmp/x/bundle-noite          # confere o manifesto e recalcula os totais
cat /tmp/x/bundle-noite/raw/mp48.ndjson /tmp/x/bundle-noite/raw/obd.ndjson > /tmp/x/ambos.ndjson
python3 05-FERRAMENTAS/torque_gas_gasolina.py /tmp/x/ambos.ndjson
python3 05-FERRAMENTAS/estabilidade_trechos.py /tmp/x/bundle-noite/raw/mp48.ndjson
python3 05-FERRAMENTAS/ajuste_car_scanner.py                    # reproduz o catálogo das 26 contas
```
Verificação de integridade: `sha256sum -c MANIFESTO.sha256`.

## 9. Tecnologias possíveis com estes dados (a parte aberta do projeto)
1. Sensor virtual de tempo de injeção a partir de MAP e rotação (substitui a leitura da MP48 onde ela não existe).
2. Equivalência e sugestão de K por faixa de MAP, aprovada pelo usuário antes de qualquer gravação.
3. Consumo e potência por combustível, usando as contas do Car Scanner mais o pulso real do gás.
4. Medidor de GNV em m³ calibrado pelo byte 13 e pelos abastecimentos.
5. Nota de fluidez nas retomadas (tropeço e pico em rpm por ciclo).
6. Anti-apagão com a variação de rotação por ciclo (bytes 30–31).
7. Cobertura automática das zonas de calibração e fim automático do aprendizado.
8. Caixa-preta: gravação contínua e reproduzível de MP48 + OBD.
