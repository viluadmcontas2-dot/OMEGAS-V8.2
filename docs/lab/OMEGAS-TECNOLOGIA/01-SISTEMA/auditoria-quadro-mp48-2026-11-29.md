# Auditoria do quadro cru da MP48 × OBD (2026-11-29)
Fonte: 4.042 quadros MP48 (34 bytes) + OBD no mesmo relógio, Oppo/S20, carro em GNV. Scripts: `~/omegas-lab/tools/audit*.py`. Nível: PROVADO (medido, erro baixo) · INDÍCIO (correlação, falta medir) · ABERTO.

| Byte(s) | O Ômegas faz | O que a medição mostra | Nível |
|---|---|---|---|
| 0-1 | rpm | r=0,974 com OBD 010C, desvio médio −3 rpm | PROVADO |
| 17-18 | MAP (mbar) | r=0,78–0,95 com OBD 010B (amostragem lenta), desvio −1,4 kPa | PROVADO (escala) |
| **2-3** | ignora | palavra de 16 bits = MAP cru: MAP(mbar)=0,03829×w+93,83, r=1,0000, erro 0,28 mbar. Redundante com 17-18 | PROVADO |
| 19 | "sem uso" | tensão = byte÷16: r=0,865 com OBD 0142, desvio +0,06 V | PROVADO (escala) |
| 11 | só 0x80/88/90 (+0x20) | 0x91 e 0x95 aparecem e caem em "desconhecido". bit 0x04 = corte (petróleo 0 ms, avanço ≈ 0°, status OBD 4); 0x01 aparece com gás 0 ms | INDÍCIO (bit 0x01 ABERTO) |
| **30-31** | ignora | inteiro com sinal ≈ aceleração da rotação: 0,0566 × (rpm/s), r=0,84 com janela de 3 quadros. Candidato a base da "queda de rotação" do anti-apagão | INDÍCIO |
| 12 | água = 109 − byte | 15,5 °C ABAIXO da água da ECU (OBD 0105) e inclinação 0,32 °C/contagem (não 1). Pode ser outro ponto de medição (redutor) ou escala errada. Precisa de partida a frio | ABERTO |
| 16 | temp. gás = byte − 20 | sem correlação útil com OBD; faixa estreita | ABERTO |
| 13 | nível do gás | OBD não tem equivalente (nível do tanque de gasolina ≠ gás) | sem referência |
| 10 | ignora | vale 0 ou 8; 8 em 4 % dos quadros, sem relação com rpm/carga/velocidade | ABERTO |
| 4, 5, 20-23, 26, 27, 32, 33 | ignora | sempre 0 nesta coleta (falta variar: gasolina, transição, partida) | ABERTO |

## Sensor virtual: tempo de injeção a partir de rotação e MAP (2026-11-29, noite)
Método: tabela (MAP em faixas de 40 mbar × rotação em faixas de 150 rpm), mediana por célula, só quadros estáveis (|bytes 30-31| ≤ 12) e sem corte.
- Validação limpa (deixando blocos de 60 s inteiros de fora, entradas exatas da MP48): gasolina pulso da ECU mediana 1,9 %, p90 9,4 % (cobertura 85 %); GNV pulso da ECU 3,3 % / 10,7 %; **GNV pulso do gás 3,4 % / 10,7 %**.
- Teste só com rotação+MAP lidos do OBD (≤0,3 s): gasolina 3,0 % / 10,2 % (n=308); GNV pulso ECU 4,5 % / 8,6 % (n=467); GNV pulso gás 3,4 % / 7,0 % (n=467). RESSALVA: tabela treinada nos mesmos blocos (não é "fora da amostra"); poucas amostras com OBD rápido.
- Modelo linear (MAP, temperatura do ar, carga) foi pior: mediana 6–20 %, p90 30–60 %. Não usar.
- Conclusão: viável e promissor; ainda NÃO "certeza". Falta: validar com OBD em corridas novas, cobrir mais faixas e medir o efeito das correções de combustível.
