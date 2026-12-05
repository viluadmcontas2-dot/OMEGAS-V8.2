# Ponto de calibracao do GNV — abastecimento de 29/11/2026 (n=1)
Informado pelo dono: abasteceu 12,3 m3 de GNV depois de o aviso de gas acabar.
Medido (MP48, byte 13 = nivel do gas; 255 = vazio):
| Hora | Evento | Nivel (byte 13) | Modo |
|---|---|---|---|
| 20:55 | inicio da coleta | 252 | gas (rpm 872, pressao 1914) |
| 21:31 | gas acaba, passa a gasolina | 254 | gasolina (pressao 950) |
| 21:58 | motor desligado no posto, abastecimento | 21 | rpm 0 |
| 22:04 | volta ao gas | 19 | gas (rpm 2162, pressao 1870) |
| 22:10 | motor desligado (ultimo quadro) | 20 | estado 0x90 |
Leitura: 12,3 m3 levaram o byte 13 de ~254 a ~21 (variacao ~233). Se linear, ~0,053 m3 por unidade (INDICIO: 1 abastecimento; sensor satura em 252-254 quando vazio).
Gasolina entre 21:31 e 21:58 (~27 min): foi o trecho de gasolina da comparacao gas x gasolina.
