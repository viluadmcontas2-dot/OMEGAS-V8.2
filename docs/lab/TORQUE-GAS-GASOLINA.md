# Potencia na roda: gas x gasolina (29/11/2026, mesma viagem, MP48+OBD no mesmo relogio do Oppo)
Metodo: P_roda = m*a*v + 0,5*rho*CdA*v^3 + Crr*m*g*v (m=1150 kg, CdA=0,61, Crr=0,012; parametros, nao medidos), so aceleracoes (a>0,4 m/s2, rpm>1200, v>3 m/s). Independe do combustivel. Combustivel: byte 11 bit 0x10.
n: gas 95 aceleracoes, gasolina 98.
| MAP (mbar) | combustivel | n | potencia roda (kW, mediana) | MAP*rpm/1e6 |
|---|---|---|---|---|
| 900-999 | gas | 49 | 11,1 | 2,70 |
| 900-999 | gasolina | 54 | 14,8 | 2,71 |
Leitura: no mesmo fluxo de ar, o gas entrega ~25% menos potencia na roda (INDICIO: 1 viagem, massa e arrasto por parametro, estradas diferentes). Demais faixas sem n>=5 nos dois combustiveis ou com fluxo de ar diferente: nao comparaveis.
