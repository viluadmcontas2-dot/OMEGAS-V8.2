# Brief — gasolina durante o "modo gás" (Peugeot 208 Firefly 1.0 flex + GNV, central OMEGAS MP48)
Dono: Uber, muita parada e arranque. Queixa: gasta muito combustível líquido mesmo no gás. Regras: ECU e central SOMENTE LEITURA; nenhuma escrita; sem tocar na tela do S20.

## Quadro MP48 (34 bytes, 'k':'mp48', d.hex, d.monoNs)
b0-1 rpm | b6-7 pulso do gás (x0,00256 ms; 0 = gás parado) | b8-9 pulso pedido pela ECU (gasolina, x0,00256 ms) | b10 desconhecido (0, 8 ou 16; 8/16 quase só com gás=0) | b11 estado: 0x10=gás, 0x04=corte de desaceleração, 0x08=transição, 0x80 base | b12 temp redutor | b13 nível do gás (255=vazio, invertido) | b17-18 MAP mbar | b19 tensão/16 | b30-31 dRPM por ciclo (int16 LE).

## Medido até agora (ver tools/liquido-rascunho/*.py)
- "Líquido em modo gás" = b11&0x10 e não corte e b6-7==0 e rpm>=400 e pedido>=1 ms. Hoje (4/12): 6,9% do tempo, 3,4% do combustível pedido, ~405 episódios/h (mediana 0,6 s, p90 2 s, máx 3,5 s). 29/11: 0,7% do combustível. Início típico: rpm<1000 com dRPM<=-30 (anti-apagão), marcha lenta, queda forte; ~35% ocorrem a ~1850-2150 rpm e MAP~200 (desaceleração leve; não confirmado se é gasolina).
- Partidas: em 4 de 7 trocas líquido->gás, o carro ficou em marcha lenta (~865-880 rpm) em gasolina e só passou ao gás quando a rotação cruzou ~1200 rpm (1201, 1268, 1286, 1321).
- Parâmetros lidos da central em 29/11 (appdata/param_full.json): ANTI_STALLO [1000,90,1500,2,30]; GIRI_MIN_CAMBIO 1200; RITARDO_CAMBIO 35; TEMP_RID_CAMBIO 88; RPM_FOR_SPLIT_FUEL 500; TEMPI_EXTRAINIETTATE [0,0,39]; TEMPO_CICCHETTO 75; PRESS_RETROPASSAGGIO [1800..2200]; flags: split fuel OFF, partida a gás com motor quente OFF, troca por temperatura da água ON, corte das injeções extras ON, injetores flex OFF.
- Em 30/11 houve escritas (curva K do gás e FLAG_CONF3); o último registro mostra anti-apagão ligado (0x20). Estado atual da central NÃO relido.
- OBD (ELM327 'OBDII', 26 PIDs): marcha lenta gás STFT-12,6/LTFT-14,0 vs gasolina +6,2/-19,3. Sugestão de correção da curva K: gás ~8-18% mais rico que o necessário em MAP 0,35-0,65 (confiança ALTA em 0,35/0,55-0,65/0,75-0,85).
- Link USB com a MP48 cai muito hoje (21 quedas, 17 sessões em 34 min); S20 não carrega em OTG.
