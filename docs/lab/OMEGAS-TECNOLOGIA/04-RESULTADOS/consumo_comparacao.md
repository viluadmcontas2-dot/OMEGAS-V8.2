# Comparação de consumo: Car Scanner × MP48

BRC: `_saida/carscanner/cs_hoje_19-00.brc`; amostras de treino: 1586. Dia local selecionado: indisponível; usado todo o conjunto MP48 disponível (2026-11-29); MP48 válido: 82388 amostras em 22 arquivos.

Velocidade-densidade: cilindrada 0.999 L, VE=0.8, AFR=14.7, IAT=50 °C; gás ideal e densidade de gasolina 0,745 kg/L.

Teste sintético VD (100 kPa, 2000 rpm, VE=1, AFR=14,7, 50 °C): 5.900 L/h; conferência direta da equação e entradas nulas passou.

(a) Regressão mínimos quadrados l/h ~ MAP + rpm + TPS na gravação Car Scanner; MAP convertido para kPa. Aplicação ao MP48 fixa TPS na mediana BRC (16.47%), pois não há TPS no quadro descrito.

| Modelo | fator único | correlação | R² | erro mediano | p90 erro |
|---|---:|---:|---:|---:|---:|
| Car Scanner | 75.687 | 0.893 | 0.780 | 24.713 | 153.57 |
| Velocidade-densidade | 103.14 | 0.965 | 0.925 | 15.569 | 93.569 |

Referência (c): pulso bytes 8–9 × 0,00256 ms × rpm/120 × 3, isto é, ms de injetor por segundo; não é volume calibrado. O fator de escala por modelo minimiza erro quadrático em relação a essa referência.

| Faixa pulso (ms) | n | pedido mediano (ms/s) | Car Scanner escalado | VD escalada |
|---:|---:|---:|---:|---:|
| 0.0–0.5 | 1 | 3.577 | 10.2 | 46.09 |
| 0.5–1.0 | 41 | 49.74 | 219.5 | 95.73 |
| 1.0–1.5 | 554 | 67.66 | 212.6 | 92.77 |
| 1.5–2.0 | 4269 | 99.27 | 239.8 | 105.2 |
| 2.0–2.5 | 3809 | 119 | 241.5 | 115.8 |
| 2.5–3.0 | 3358 | 119.7 | 200.9 | 137.1 |
| 3.0–3.5 | 5237 | 106.4 | 143 | 119 |
| 3.5–4.0 | 26086 | 83.5 | 91.01 | 96.39 |
| 4.0–4.5 | 7912 | 91.59 | 100 | 104.1 |
| 4.5–5.0 | 4029 | 109.3 | 120.7 | 120.1 |
| 5.0–5.5 | 2570 | 234.9 | 286.9 | 273.5 |
| 5.5–6.0 | 2678 | 308.6 | 370.5 | 385 |
| 6.0–6.5 | 2499 | 334.4 | 377.9 | 399 |
| 6.5–7.0 | 2048 | 354.4 | 373.4 | 391 |
| 7.0–7.5 | 1663 | 382 | 382.5 | 409.6 |
| 7.5–8.0 | 1604 | 421 | 399 | 437.9 |
| 8.0–8.5 | 1898 | 461.6 | 415 | 465.2 |
| 8.5–9.0 | 2135 | 491.8 | 423.7 | 480.5 |
| 9.0–9.5 | 2031 | 508.8 | 422.5 | 480.6 |
| 9.5–10.0 | 1974 | 513 | 411.2 | 468.5 |
| 10.0–10.5 | 1708 | 564.5 | 432.6 | 504.1 |
| 10.5–11.0 | 1478 | 637.9 | 462.7 | 544.7 |
| 11.0–11.5 | 1075 | 686.8 | 477.6 | 570.3 |
| 11.5–12.0 | 671 | 698.5 | 473.3 | 566.6 |
| 12.0–12.5 | 432 | 607.3 | 401.6 | 458.2 |
| 12.5–13.0 | 244 | 460.5 | 314.7 | 336.6 |
| 13.0–13.5 | 169 | 416.1 | 280.8 | 289.4 |
| 13.5–14.0 | 72 | 332.3 | 239.8 | 226.6 |
| 14.0–14.5 | 46 | 358.7 | 243.4 | 233.1 |
| 14.5–15.0 | 54 | 338.1 | 226.3 | 208.6 |
| 15.0–15.5 | 23 | 327.9 | 215.2 | 195.3 |
| 15.5–16.0 | 10 | 286.7 | 198.4 | 169.2 |
| 16.0–16.5 | 5 | 518.8 | 294.2 | 306.2 |
| 16.5–17.0 | 3 | 292.3 | 198.3 | 165.9 |
| 17.0–17.5 | 2 | 269.8 | 182.1 | 146.5 |

## Como varia

Com rpm constante, o pedido por segundo cresce ou cai linearmente com o pulso. Se rpm varia, a direção depende do produto pulso × rpm. Os consumos estimados variam com MAP/rpm: a regressão é linear nesses preditores (TPS fixo na aplicação) e VD é proporcional a MAP × rpm × VE/AFR e inversamente à temperatura absoluta. Assim, subir o pulso não implica por si só que cada estimativa suba.

## Limites e reprodução

Filtrados rpm <500, MAP/pulso não positivos e bit de corte 0x04. Os arquivos MP48 disponíveis são de 2026-11-29, sem captura de 2026-11-28; por isso, quando ontem não existe, as métricas usam o conjunto disponível e não representam o pedido de ontem. O relógio absoluto MP48 usa epoch do nome como âncora aproximada e deve ser confirmado antes de pareamento temporal estrito. O MP48 fornecido não contém TPS neste esquema. O pedido da central não vira vazão real sem calibração de injetor.

Reprodução: `python _saida/consumo_comparacao.py`; opções `--ve`, `--afr`, `--iat`, `--disp`.
