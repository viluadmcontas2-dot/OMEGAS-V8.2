# OMEGAS — Base de tecnologia (OBD + MP48), 29/11/2026
Carro: Peugeot 208 1.0 Firefly 3 cil. 999 cc, manual, flex + GNV, central MP48. Aparelho no carro: Oppo A40 (MP48 por USB e OBD por Bluetooth, mesmo relogio). Tudo somente leitura.

## Pastas
| Pasta | Conteudo |
|---|---|
| 01-SISTEMA | Dossie, metodos de cada analise, auditoria byte a byte da MP48, os 26 PIDs do OBD com status de validacao |
| 02-SESSOES | Sessao completa reproduzivel (`.tar.xz`): MP48 33.261 quadros a 10,7 Hz + OBD 93.302 leituras, a gas e a gasolina. `replay.py` confere o manifesto e recalcula os totais |
| 03-CALCULOS-CAR-SCANNER | As 26 contas do Car Scanner em Kotlin (`CarScannerCalcs.kt`), testes e catalogo `CALCULOS-CAR-SCANNER.json` (formula, entradas, coeficientes, R2, n) |
| 04-RESULTADOS | Cruzamento MP48 x OBD, consumo, K sugerido, potencia gas x gasolina |
| 05-FERRAMENTAS | Scripts: gravador de sessao, replay, ajuste das contas, equivalencia, K, torque |

## Fontes de dados
- **OBD (26 PIDs):** rotacao, MAP e tensao validados contra a MP48; os demais coerentes ou constantes (tabela em 01-SISTEMA). O Car Scanner le so 6 deles (MAP, rotacao, velocidade, borboleta, IAT, barometrica) a 1,29 Hz; os outros 29 sensores dele sao calculados.
- **MP48 (quadro `48 01`, 34 bytes, ~10 Hz):** unica fonte do tempo de injecao do gas (bytes 6-7), do pedido de gasolina da ECU (bytes 8-9), do estado (byte 11: 0x10 = gas), nivel e pressao do gas.

## Resultados medidos (um trajeto, 29/11/2026)
| Resultado | Valor | n |
|---|---|---|
| Atraso de relogio entre dois aparelhos (so quando separados) | 2,55 s; rotacao MP48 x OBD: erro mediano 4 rpm, p90 31,7 rpm | 512 pares |
| Gas (pulso) x pedido da ECU | R2 0,977; gas = 2,01 + 2,13 x pedido (ms); erro mediano 4,2 %, p90 11,2 % | 2.066 quadros |
| Pulso do gas x MAP | R2 0,81, erro mediano 5,7 % (rotacao, TPS e carga nao melhoram) | 2.066 |
| Potencia na roda a MAP 900-999 mbar, mesmo fluxo de ar (MAP x rpm 2,70 x 2,65 milhoes) | gas 11,1 kW; gasolina 13,8 kW | 49 e 38 aceleracoes |
| Consumo: velocidade-densidade x pedido da central | correlacao 0,965 (Car Scanner: 0,893) | 82.388 quadros |
| Potencia do Car Scanner (codigo dele, `PID_PowerFromFuelConsumption`) | kW = vazao(l/h) x 0,73 kg/L x 43,0 MJ/kg x 0,33 / 3,6 (gasolina; diesel 0,832 e 42,7) | codigo |

Niveis de prova: MEDIDO = observado nos dados; os parametros de massa (1.150 kg), CdA (0,61) e Crr (0,012) da potencia na roda sao informados, nao medidos.

## Como reproduzir
`tar -xJf 02-SESSOES/*.tar.xz -C /tmp/x && python3 05-FERRAMENTAS/replay.py /tmp/x/sessao-2026-11-29-oppo-gas-gasolina`
Regras: nunca escrever na central; sem Mode 22; sem dados pessoais (VIN) nos arquivos.
