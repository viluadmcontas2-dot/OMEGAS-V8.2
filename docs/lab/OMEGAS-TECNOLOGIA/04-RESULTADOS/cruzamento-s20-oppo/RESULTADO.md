# Cruzamento ao vivo MP48 (S20) x OBD (Oppo) - 29/11/2026, carro em movimento, a gas
- Relogios: atraso fixo de 2,55 s (faixa 2,55-2,60) entre os aparelhos. 4 trechos independentes, correlacao de rotacao >= 0,998. Erro rotacao MP48 x OBD apos alinhar: mediana 4 rpm, p90 31,7 (n=512). MEDIDO.
- Quadros cruzados: 2.462 (2.066 a gas, 0 em gasolina). Rotacao 612-4374, MAP 16-101 kPa.
- Pulso do gas ~ MAP (OBD): R2 0,81, erro mediano 5,7%, p90 36% (n=2066). Rotacao, TPS e carga nao melhoram (R2 0,82). MEDIDO.
- Pedido da ECU (bytes 8-9) ~ MAP: R2 0,84; com rotacao+TPS+carga 0,855 (n=2066). MEDIDO.
- Gas ~ pedido da ECU: R2 0,977, erro mediano 4,2%, p90 11,2%; gas = 2,01 + 2,13 x pedido (ms). MEDIDO (so 1 viagem, a gas).
- Limites: sem gasolina nesta viagem; 1 viagem; coeficientes nao validados fora da amostra.
