# Registros da MP48 em 29/11/2026

O snapshot das **06:48:55.356 UTC** tem **257 chaves OK**. O log confirma **261 respostas OK** em **248 pedidos distintos**. As quatro linhas de `PARAM_PROGRESSIONI` foram lidas duas vezes com respostas idênticas. Nove pares de nomes compartilham pedidos.

**Interpretação** — 30 MEDIDO, 199 INDÍCIO e 28 ABERTO. O bruto é MEDIDO nas 257 linhas. **⚠** marca 59 chaves com alias, variante, repetição ou interpretação que merece revisão. **—** indica desconhecido. As faixas são mínimos e máximos dos elementos da mesma leitura.

Fontes do estudo: `param_full.json`, `vetores.json`, `TabCambio.md`, `anti-apagao-quadros-original.md`, `ev_lab.jsonl` e o `tx.0001.tsv` da sessão 03-48-46. O JSON dá a fonte por registro e as linhas do log.

## Pontos em aberto

- **Temperaturas.** `TEMP_RID_CAMBIO` bruto 88 tem exemplo de 5,0 °C no ProgBase, INDÍCIO. O byte 12 das duas candidatas gasolina → GNV ficou em 61–62 (n=2, uma janela limpa). Relação com o limiar ABERTA.
- **Contadores.** GNV 3031, gasolina 548 e parcial GNV 4483 (n=1 por chave). Unidade e reinício ABERTOS.
- **Endereço 0x0165.** O índice 0 no pedido indexado do app retorna 3. A leitura escalar usada pelo AutoCal retorna 7. O índice 2 devolve 3 para `MAX_AUTOMATCH` e `VECT_AUTOCAL_U8_2`.
- **Mapa K.** Treze linhas conferidas no evento de leitura. A linha 12 é especial e varia de 239 a 245 (n=12). O parâmetro chamado neutro tem bruto 85 e sua relação com a grade está ABERTA.
- **Anti-apagão.** O bit 0x0020 da primeira palavra de `FLAG_CONF3` está ligado. Vetor lido [1000,90,1500,2,30]. Unidade da espera e efeito dos ajustes adicionais no firmware ABERTOS.

## Corte e dosagem

| Nome | Endereço / índice | Família do original | Unidade | Escala | Bruto | Valor interpretado | n / mínimo–máximo bruto | O que significa | Prova |
|---|---|---|---|---|---|---|---|---|---|
| `ANTI_STALLO` ⚠ | 0x0133 | padrao | [rpm, rpm/ciclo, —, rpm/ciclo, rpm/ciclo] | identidade nos campos documentados | [1000,90,1500,2,30] | [1000,90,—,2,30] | 5 / 2–1500 | Anti-apagão. Teto de rotação, delta de ativação, espera para sair do gás, histerese e delta de desativação. Unidade da espera e efeito dos quatro extras em campo em aberto. | INDÍCIO |
| `RPM_FOR_SPLIT_FUEL` | 0x00C8 | padrao | — | identidade no catálogo; escala física — | [500] | — | 1 / 500–500 | Referência de rotação para combinar gasolina e gás. | INDÍCIO |
| `GIRI_TEMPO_CUTOFF` | 0x0032 | padrao | — | identidade no catálogo; escala física — | [0,977] | — | 2 / 0–977 | Rotação e tempo associados ao corte de injeção. | INDÍCIO |
| `TEMPO_CORRENTE_CUTOFF` | 0x0049 | padrao | — | identidade no catálogo; escala física — | [2148] | — | 1 / 2148–2148 | Tempo associado ao controle de corrente no corte. | INDÍCIO |
| `NUMERO_INJ_BENZINA_CUTOFF` ⚠ | 0x006A | padrao | contagem | bruto × 1 | [0] | 0 | 1 / 0–0 | Número de injeções de gasolina associado ao corte. Mesmo pedido de SOGLIA_FLUSSO_SUBSONICO_LR. Outro nome de família usa o mesmo formato e endereço. | INDÍCIO |
| `SMAGRIMENTO_RIENTRO_CUTOFF` | 0x0088 | padrao | — | identidade no catálogo; escala física — | [100] | — | 1 / 100–100 | Redução de combustível no retorno do corte. | INDÍCIO |
| `NUMERO_INIETTATE_SMAGRIMENTO` | 0x0089 | padrao | contagem | bruto × 1 | [0] | 0 | 1 / 0–0 | Número de injeções coberto pela redução. | INDÍCIO |
| `SMAGRIMENTO_EXTRA` ⚠ | 0x0016 | padrao | — | identidade no catálogo; escala física — | [5] | — | 1 / 5–5 | Redução adicional de combustível. Mesmo pedido de TAGLIA_INIETTORE_LR. Outro nome de família usa o mesmo formato e endereço. | INDÍCIO |
| `CORR_ARRICCHIMENTO` ⚠ | 0x0074 | padrao | — | identidade no catálogo; escala física — | [50] | — | 1 / 50–50 | Correção para enriquecimento da mistura. Mesmo pedido de TIPO_CONNESSIONE_OBD_LR. Outro nome de família usa o mesmo formato e endereço. | INDÍCIO |
| `TEMPO_CUTOFF_LR` ⚠ | 0x0033 | LR | — | identidade no catálogo; escala física — | [0] | — | 1 / 0–0 | Tempo de corte na família LR. Mesmo pedido de SUB_CLIENT_CODE. ACK compartilhado não prova variante LR ativa. Outro nome de família usa o mesmo formato e endereço. | ABERTO |
| `SOGLIA_FLUSSO_SUBSONICO_LR` ⚠ | 0x006A | LR | — | identidade no catálogo; escala física — | [0] | — | 1 / 0–0 | Limiar associado ao fluxo subsônico na família LR. Mesmo pedido de NUMERO_INJ_BENZINA_CUTOFF. ACK compartilhado não prova variante LR ativa. Outro nome de família usa o mesmo formato e endereço. | ABERTO |
| `TEMPI_PER_BENZINA` | 0x00A0 | padrao | — | identidade no catálogo; escala física — | [11719,0,0,11719] | — | 4 / 0–11719 | Referências de tempo para contribuição de gasolina. | INDÍCIO |
| `INIETTATE_PER_BENZINA` | 0x00A3 | padrao | — | identidade no catálogo; escala física — | [20,5] | — | 2 / 5–20 | Contagens de injeção para contribuição de gasolina. | INDÍCIO |
| `MASK_INIETTORI_BENZINA` | 0x00AC | padrao | — | identidade no catálogo; escala física — | [0] | — | 1 / 0–0 | Máscara dos canais de injeção a gasolina. | INDÍCIO |
| `RIF_PRESS_SPLIT_FUEL` | 0x00C4 | padrao | — | identidade no catálogo; escala física — | [36,38,40,42,45,48,51,54,57,60] | — | 10 / 36–60 | Referências de pressão para combinar gasolina e gás. | INDÍCIO |
| `COEFF_PRESS_SPLIT_FUEL` | 0x00C5 | padrao | — | identidade no catálogo; escala física — | [0,0,5,5,10,15,20,20,20,20] | — | 10 / 0–20 | Coeficientes da combinação gasolina e gás por pressão. | INDÍCIO |
| `MAPPA_CONTRIBUTI_BENZINA_L0` | 0x00D0 / 0 | padrao | — | identidade no catálogo; escala física — | [0,0,0,0,0,0,0,0,0,0,0,0] | — | 12 / 0–0 | Tabela de contribuição de gasolina. Linha de índice 0. | INDÍCIO |
| `MAPPA_CONTRIBUTI_BENZINA_L1` | 0x00D0 / 1 | padrao | — | identidade no catálogo; escala física — | [0,0,0,0,0,0,0,0,0,0,0,0] | — | 12 / 0–0 | Tabela de contribuição de gasolina. Linha de índice 1. | INDÍCIO |
| `MAPPA_CONTRIBUTI_BENZINA_L2` | 0x00D0 / 2 | padrao | — | identidade no catálogo; escala física — | [0,0,0,0,0,0,0,0,0,0,0,0] | — | 12 / 0–0 | Tabela de contribuição de gasolina. Linha de índice 2. | INDÍCIO |
| `MAPPA_CONTRIBUTI_BENZINA_L3` | 0x00D0 / 3 | padrao | — | identidade no catálogo; escala física — | [0,0,0,0,0,0,0,0,0,0,0,0] | — | 12 / 0–0 | Tabela de contribuição de gasolina. Linha de índice 3. | INDÍCIO |
| `MAPPA_CONTRIBUTI_BENZINA_L4` | 0x00D0 / 4 | padrao | — | identidade no catálogo; escala física — | [0,0,0,0,0,0,0,0,0,0,0,0] | — | 12 / 0–0 | Tabela de contribuição de gasolina. Linha de índice 4. | INDÍCIO |
| `MAPPA_CONTRIBUTI_BENZINA_L5` | 0x00D0 / 5 | padrao | — | identidade no catálogo; escala física — | [0,0,0,0,0,0,0,0,0,0,0,0] | — | 12 / 0–0 | Tabela de contribuição de gasolina. Linha de índice 5. | INDÍCIO |
| `MAPPA_CONTRIBUTI_BENZINA_L6` | 0x00D0 / 6 | padrao | — | identidade no catálogo; escala física — | [0,0,0,0,0,0,0,0,0,0,0,0] | — | 12 / 0–0 | Tabela de contribuição de gasolina. Linha de índice 6. | INDÍCIO |
| `MAPPA_CONTRIBUTI_BENZINA_L7` | 0x00D0 / 7 | padrao | — | identidade no catálogo; escala física — | [0,0,0,0,0,0,0,0,0,0,0,0] | — | 12 / 0–0 | Tabela de contribuição de gasolina. Linha de índice 7. | INDÍCIO |
| `MAPPA_CONTRIBUTI_BENZINA_L8` | 0x00D0 / 8 | padrao | — | identidade no catálogo; escala física — | [0,0,0,0,0,0,0,0,0,0,0,0] | — | 12 / 0–0 | Tabela de contribuição de gasolina. Linha de índice 8. | INDÍCIO |
| `MAPPA_CONTRIBUTI_BENZINA_L9` | 0x00D0 / 9 | padrao | — | identidade no catálogo; escala física — | [0,0,0,0,0,0,0,0,0,0,0,0] | — | 12 / 0–0 | Tabela de contribuição de gasolina. Linha de índice 9. | INDÍCIO |
| `MAPPA_CONTRIBUTI_BENZINA_L10` | 0x00D0 / 10 | padrao | — | identidade no catálogo; escala física — | [0,0,0,0,0,0,0,0,0,0,0,0] | — | 12 / 0–0 | Tabela de contribuição de gasolina. Linha de índice 10. | INDÍCIO |
| `MAPPA_CONTRIBUTI_BENZINA_L11` | 0x00D0 / 11 | padrao | — | identidade no catálogo; escala física — | [0,0,0,0,0,0,0,0,0,0,0,0] | — | 12 / 0–0 | Tabela de contribuição de gasolina. Linha de índice 11. | INDÍCIO |
| `SOGLIA_FLUSSO_SUBSONICO` | 0x00DE | padrao | — | identidade no catálogo; escala física — | [54] | — | 1 / 54–54 | Limiar associado ao fluxo subsônico. | INDÍCIO |

## Troca e partida

| Nome | Endereço / índice | Família do original | Unidade | Escala | Bruto | Valor interpretado | n / mínimo–máximo bruto | O que significa | Prova |
|---|---|---|---|---|---|---|---|---|---|
| `GIRI_MIN_CAMBIO` ⚠ | 0x0010 | padrao | rpm | bruto & 0xFFFE | [1200] | 1200 | 1 / 1200–1200 | Rotação mínima configurada para passar a GNV. Getter dá 1200. Exemplo histórico relata tela 0,0 para o mesmo bruto. | INDÍCIO |
| `RITARDO_CAMBIO` | 0x0011 | padrao | s | bruto × 1 | [35] | 35 | 1 / 35–35 | Espera configurada após a partida para passar a GNV. | MEDIDO |
| `CHANGE_OVER_CYL_DELAY` ⚠ | 0x00E2 | padrao | ciclos no índice 2 | bruto[2] | [0,0,0,0] | 0 | 4 / 0–0 | Ciclos entre cilindros na troca para GNV, documentados no índice 2. Mesmo pedido de CHANGE_OVER_CILYNDER_DELAY. Outros três elementos em aberto. | MEDIDO |
| `GIRI_SUP_BENZINA` | 0x0064 | padrao | — | identidade no catálogo; escala física — | [9000] | — | 1 / 9000–9000 | Referência de rotação alta para retorno à gasolina. | INDÍCIO |
| `RITARDO_PASSAGGIO` | 0x00DD | padrao | — | identidade no catálogo; escala física — | [15,20,25,30,40,45,50,50] | — | 8 / 15–50 | Tabela de espera para passar a GNV. | INDÍCIO |
| `TEMPO_RITORNO_BENZINA` | 0x003E | padrao | — | identidade no catálogo; escala física — | [0] | — | 1 / 0–0 | Espera associada ao retorno à gasolina. | INDÍCIO |
| `GIRI_PER_BENZINA` | 0x00A1 | padrao | — | identidade no catálogo; escala física — | [0,8500] | — | 2 / 0–8500 | Referências de rotação para uso de gasolina. | INDÍCIO |
| `PARAM_PROGRESSIONI_L0` ⚠ | 0x0134 / 0 | padrao | — | identidade no catálogo; escala física — | [0,4,500] | — | 3 / 0–500 | Parâmetros da troca gradual. Papel de cada coluna em aberto. Linha de índice 0. Leitura repetida com resposta idêntica. | INDÍCIO |
| `PARAM_PROGRESSIONI_L1` ⚠ | 0x0134 / 1 | padrao | — | identidade no catálogo; escala física — | [20,4,500] | — | 3 / 4–500 | Parâmetros da troca gradual. Papel de cada coluna em aberto. Linha de índice 1. Leitura repetida com resposta idêntica. | INDÍCIO |
| `PARAM_PROGRESSIONI_L2` ⚠ | 0x0134 / 2 | padrao | — | identidade no catálogo; escala física — | [20,4,500] | — | 3 / 4–500 | Parâmetros da troca gradual. Papel de cada coluna em aberto. Linha de índice 2. Leitura repetida com resposta idêntica. | INDÍCIO |
| `PARAM_PROGRESSIONI_L3` ⚠ | 0x0134 / 3 | padrao | — | identidade no catálogo; escala física — | [25,4,500] | — | 3 / 4–500 | Parâmetros da troca gradual. Papel de cada coluna em aberto. Linha de índice 3. Leitura repetida com resposta idêntica. | INDÍCIO |
| `TEMPO_SOVRAPPOSIZIONE` | 0x006D | padrao | s | bruto × 0.02 | [0] | 0.0 | 1 / 0–0 | Tempo de sobreposição dos combustíveis. | MEDIDO |
| `TEMPO_CICCHETTO` | 0x006E | padrao | s | bruto × 0.02 | [75] | 1.5 | 1 / 75–75 | Duração configurada da dose de partida a gás. | MEDIDO |
| `TEMP_RID_CAMBIO` ⚠ | 0x000F | padrao | °C | tabela f_42A788; exemplo histórico 88 → 5 | [88] | 5 | 1 / 88–88 | Limiar de temperatura da água para troca, família padrão. Mesmo pedido de TEMP_GAS_CAMBIO_LR. Outro nome de família usa o mesmo formato e endereço. Tabela completa e relação com a temperatura de telemetria em aberto. | INDÍCIO |
| `TEMP_RID_CAMBIO_LR` ⚠ | 0x0075 | LR | °C | tabela f_42A788 | [182] | — | 1 / 182–182 | Limiar de temperatura da água para troca, família LR. Mesmo pedido de TEMP_GAS_CAMBIO. ACK compartilhado não prova variante LR ativa. Outro nome de família usa o mesmo formato e endereço. Tabela completa e relação com a temperatura de telemetria em aberto. | ABERTO |
| `TEMP_GAS_CAMBIO_LR` ⚠ | 0x000F | LR | °C | tabela f_42A52C | [88] | — | 1 / 88–88 | Limiar de temperatura do gás para troca, família LR. Mesmo pedido de TEMP_RID_CAMBIO. ACK compartilhado não prova variante LR ativa. Outro nome de família usa o mesmo formato e endereço. Tabela completa e relação com a temperatura de telemetria em aberto. | ABERTO |
| `MAPPA_DELAY_GAS_TEMP_L0` | 0x002E / 0 | padrao | — | identidade no catálogo; escala física — | [255,240,150,105,75,60,45,30,15] | — | 9 / 15–255 | Tabela de atraso de troca em função da temperatura. Linha de índice 0. | INDÍCIO |
| `MAPPA_DELAY_GAS_TEMP_L1` | 0x002E / 1 | padrao | — | identidade no catálogo; escala física — | [225,225,180,150,120,90,60,60,45] | — | 9 / 45–225 | Tabela de atraso de troca em função da temperatura. Linha de índice 1. | INDÍCIO |
| `RIF_DELAY_GAS_TEMP` | 0x002F | padrao | — | identidade no catálogo; escala física — | [231,215,195,182,169,155,141,113,88] | — | 9 / 88–231 | Referências térmicas da tabela de atraso da troca. | INDÍCIO |
| `AVVIAMENTI_EMERGENZA` | 0x004E | padrao | — | identidade no catálogo; escala física — | [0] | — | 1 / 0–0 | Registro associado a partidas de emergência. | INDÍCIO |
| `TEMP_GAS_CAMBIO` ⚠ | 0x0075 | padrao | °C | tabela f_42A52C; exemplo histórico 182 → 5 | [182] | 5 | 1 / 182–182 | Limiar de temperatura do gás para troca, família padrão. Mesmo pedido de TEMP_RID_CAMBIO_LR. Outro nome de família usa o mesmo formato e endereço. Tabela completa e relação com a temperatura de telemetria em aberto. | INDÍCIO |
| `T_INJ_BENZ_MAX_CAMBIO` ⚠ | 0x0092 | padrao | ms | bruto × 0.00256 | [4687] | 11.99872 | 1 / 4687–4687 | Pulso de gasolina acima do qual a troca para GNV é adiada. Fator derivado do exemplo bruto 4687 → 11,99872 ms. Base interna do getter sem vínculo isolado ao registro 121. | INDÍCIO |
| `PRESS_RETROPASSAGGIO` | 0x00BD | padrao | — | identidade no catálogo; escala física — | [1800,1800,1900,2000,2000,2000,2100,2100,2100,2140,2140,2200] | — | 12 / 1800–2200 | Tabela de pressão para retorno à gasolina. | INDÍCIO |
| `TEMP_GAS_CALDO` ⚠ | 0x00C3 | padrao | °C | tabela f_42A788; exemplo histórico 50 → 60 | [50] | 60 | 1 / 50–50 | Limiar para partida a gás com motor quente. Tabela completa e relação com a temperatura de telemetria em aberto. | INDÍCIO |
| `NUMERO_PARTENZE_EMERGENZA` | 0x00D5 | padrao | — | identidade no catálogo; escala física — | [9] | — | 1 / 9–9 | Número associado a partidas de emergência. Limite ou contador em aberto. | INDÍCIO |
| `TEMPERATURA_ACQUA_AVVIO` | 0x00DC | padrao | — | identidade no catálogo; escala física — | [0,38,50,67,88,113,141,169,255] | — | 9 / 0–255 | Referências de temperatura da água para partida. | INDÍCIO |
| `CHANGE_OVER_CILYNDER_DELAY` ⚠ | 0x00E2 | padrao | ciclos no índice 2 | bruto[2] | [0,0,0,0] | 0 | 4 / 0–0 | Ciclos entre cilindros na troca para GNV, documentados no índice 2. Mesmo pedido de CHANGE_OVER_CYL_DELAY. Outros três elementos em aberto. | MEDIDO |
| `ADVANCED_TEMP_RID` | 0x00E7 | padrao | — | identidade no catálogo; escala física — | [195,247,247,247] | — | 4 / 195–247 | Parâmetros avançados da temperatura do redutor. | INDÍCIO |
| `ADVANCED_PRESS_BACK` | 0x00E8 | padrao | — | identidade no catálogo; escala física — | [1800,0] | — | 2 / 0–1800 | Parâmetros avançados de pressão para retorno à gasolina. | INDÍCIO |
| `TEMPI_ANTICIPI_EV` | 0x00EE | padrao | — | identidade no catálogo; escala física — | [0,50] | — | 2 / 0–50 | Tempos de antecipação das eletroválvulas. | INDÍCIO |
| `ANTICIPO_INTERRUZIONE_WARMUP` | 0x012F / 1 | padrao | — | identidade no catálogo; escala física — | [10] | — | 1 / 10–10 | Parâmetro de interrupção antecipada do aquecimento. | INDÍCIO |
| `DELTA_T_RAIL_BLOCCO_DHLP` | 0x012F / 2 | padrao | — | identidade no catálogo; escala física — | [3] | — | 1 / 3–3 | Variação térmica do rail associada ao bloqueio DHLP. | INDÍCIO |

## Sonda e emulação

| Nome | Endereço / índice | Família do original | Unidade | Escala | Bruto | Valor interpretado | n / mínimo–máximo bruto | O que significa | Prova |
|---|---|---|---|---|---|---|---|---|---|
| `RITARDO_GIRI_EMULAZIONE` | 0x0087 | padrao | — | identidade no catálogo; escala física — | [0] | — | 1 / 0–0 | Atraso ligado à rotação na estratégia de emulação. | INDÍCIO |
| `RITARDO_GIRI_EMULAZIONE_HIGH` ⚠ | 0x006B | padrao | — | identidade no catálogo; escala física — | [0] | — | 1 / 0–0 | Atraso de emulação em rotação alta. Mesmo pedido de TAGLIA_INIETTORI_LR. Outro nome de família usa o mesmo formato e endereço. | INDÍCIO |
| `RIT_EMUL_RICCA` | 0x0083 | padrao | — | identidade no catálogo; escala física — | [0,0,0,0,0,0,0,0,0,0,0,0] | — | 12 / 0–0 | Atrasos para emular condição de mistura rica. | INDÍCIO |
| `TIPO_LAMBDA` | 0x0004 | padrao | — | identidade no catálogo; escala física — | [40] | — | 1 / 40–40 | Código do tipo de sonda ou sinal de mistura. | INDÍCIO |
| `RIF_LAMBDA` | 0x0005 | padrao | — | identidade no catálogo; escala física — | [128] | — | 1 / 128–128 | Referência do sinal da sonda de mistura. | INDÍCIO |
| `SOGLIA_RICCO_FORZATO` | 0x0046 | padrao | — | identidade no catálogo; escala física — | [51] | — | 1 / 51–51 | Limiar de mistura rica forçada. | INDÍCIO |
| `LIVELLO_EMUL_ALTO` | 0x0047 | padrao | — | identidade no catálogo; escala física — | [250] | — | 1 / 250–250 | Nível alto do sinal emulado. | INDÍCIO |
| `LIVELLO_EMUL_BASSO` | 0x0048 | padrao | — | identidade no catálogo; escala física — | [0] | — | 1 / 0–0 | Nível baixo do sinal emulado. | INDÍCIO |
| `RITARDO_SONDA` | 0x0006 | padrao | — | identidade no catálogo; escala física — | [0] | — | 1 / 0–0 | Atraso associado à sonda de mistura. | INDÍCIO |
| `TEMPO_LBD_FREDDA` | 0x0007 | padrao | — | identidade no catálogo; escala física — | [5] | — | 1 / 5–5 | Tempo associado ao sinal da sonda fria. | INDÍCIO |
| `RIF_SUP_LAMBDA_FREDDA` | 0x0008 | padrao | — | identidade no catálogo; escala física — | [153] | — | 1 / 153–153 | Limite superior do sinal da sonda fria. | INDÍCIO |
| `RIF_INF_LAMBDA_FREDDA` | 0x0009 | padrao | — | identidade no catálogo; escala física — | [102] | — | 1 / 102–102 | Limite inferior do sinal da sonda fria. | INDÍCIO |
| `RIF_SUP_LAMBDA_CALDA` | 0x000A | padrao | — | identidade no catálogo; escala física — | [153] | — | 1 / 153–153 | Limite superior do sinal da sonda quente. | INDÍCIO |
| `RIF_INF_LAMBDA_CALDA` | 0x000B | padrao | — | identidade no catálogo; escala física — | [102] | — | 1 / 102–102 | Limite inferior do sinal da sonda quente. | INDÍCIO |
| `RIF_MAP_SONDA_LAMBDA` | 0x006F | padrao | — | identidade no catálogo; escala física — | [400,600,800,1000] | — | 4 / 400–1000 | Referências de pressão do coletor da tabela de sonda. | INDÍCIO |
| `MAP_RIF_SONDA_LAMBDA_L0` | 0x0070 / 0 | padrao | — | identidade no catálogo; escala física — | [128,128,128,128,128,128,128,128,128,128,128,128] | — | 12 / 128–128 | Tabela de referência da sonda por faixa. Linha de índice 0. | INDÍCIO |
| `MAP_RIF_SONDA_LAMBDA_L1` | 0x0070 / 1 | padrao | — | identidade no catálogo; escala física — | [128,128,128,128,128,128,128,128,128,128,128,128] | — | 12 / 128–128 | Tabela de referência da sonda por faixa. Linha de índice 1. | INDÍCIO |
| `MAP_RIF_SONDA_LAMBDA_L2` | 0x0070 / 2 | padrao | — | identidade no catálogo; escala física — | [128,128,128,128,128,128,128,128,128,128,128,128] | — | 12 / 128–128 | Tabela de referência da sonda por faixa. Linha de índice 2. | INDÍCIO |
| `RIF_SONDA_LAMBDA` | 0x0082 | padrao | — | identidade no catálogo; escala física — | [128,128,128,128,128,128,128,128,128,128,128,128] | — | 12 / 128–128 | Referências do sinal da sonda de mistura. | INDÍCIO |
| `EMULAZIONE_POSTERIORE` | 0x00AA | padrao | — | identidade no catálogo; escala física — | [5,36] | — | 2 / 5–36 | Parâmetros de emulação da sonda posterior. | INDÍCIO |
| `TIPI_SONDA_LAMBDA` | 0x00AB | padrao | — | identidade no catálogo; escala física — | [0] | — | 1 / 0–0 | Código do conjunto de tipos de sonda. | INDÍCIO |

## Injetores e motor

| Nome | Endereço / índice | Família do original | Unidade | Escala | Bruto | Valor interpretado | n / mínimo–máximo bruto | O que significa | Prova |
|---|---|---|---|---|---|---|---|---|---|
| `TEMPI_EXTRAINIETTATE` | 0x009B | padrao | — | identidade no catálogo; escala física — | [0,0,39] | — | 3 / 0–39 | Parâmetros de tempo de injeções extras. | INDÍCIO |
| `TEMPO_MAX_EXTRAINJ_BENZ` | 0x009C | padrao | — | identidade no catálogo; escala física — | [547] | — | 1 / 547–547 | Limite de tempo associado à injeção extra de gasolina. | INDÍCIO |
| `CILINDRATA` | 0x004B | padrao | cm³ | bruto × 1 | [1000] | 1000 | 1 / 1000–1000 | Cilindrada configurada para inicializar a calibração. | MEDIDO |
| `TAGLIA_INIETTORI_LR` ⚠ | 0x006B | LR | — | identidade no catálogo; escala física — | [0] | — | 1 / 0–0 | Código de tamanho dos injetores na família LR. Mesmo pedido de RITARDO_GIRI_EMULAZIONE_HIGH. ACK compartilhado não prova variante LR ativa. Outro nome de família usa o mesmo formato e endereço. | ABERTO |
| `TAGLIA_INIETTORE_LR` ⚠ | 0x0016 | LR | — | identidade no catálogo; escala física — | [5] | — | 1 / 5–5 | Código de tamanho de injetor na família LR. Mesmo pedido de SMAGRIMENTO_EXTRA. ACK compartilhado não prova variante LR ativa. Outro nome de família usa o mesmo formato e endereço. | ABERTO |
| `IMPEDENZA_INIETTORI` | 0x0076 | padrao | — | identidade no catálogo; escala física — | [20] | — | 1 / 20–20 | Configuração de impedância do injetor. Divisor em aberto. | INDÍCIO |
| `VAL_PERC_HOLDING_CURRENT` | 0x0077 | padrao | — | identidade no catálogo; escala física — | [45] | — | 1 / 45–45 | Parâmetro nominal da porcentagem de corrente de manutenção. | INDÍCIO |
| `CORRENTE_MANTENIMENTO` | 0x0038 | padrao | — | identidade no catálogo; escala física — | [11] | — | 1 / 11–11 | Corrente que mantém o injetor aberto. | INDÍCIO |
| `TEMPO_CHIUSURA_INIETTORE` | 0x0052 | padrao | — | identidade no catálogo; escala física — | [781] | — | 1 / 781–781 | Tempo de fechamento do injetor. | INDÍCIO |
| `TEMPO_APERTURA_INIETTORE` | 0x0053 | padrao | — | identidade no catálogo; escala física — | [977] | — | 1 / 977–977 | Tempo de abertura do injetor. | INDÍCIO |
| `TIPO_INIEZIONE` | 0x0034 | padrao | — | identidade no catálogo; escala física — | [2] | — | 1 / 2–2 | Código do modo de injeção. | INDÍCIO |
| `TEMPO_MAX_CORRENTE` | 0x004A | padrao | — | identidade no catálogo; escala física — | [1953,0] | — | 2 / 0–1953 | Parâmetros do tempo máximo de corrente. | INDÍCIO |
| `RIF_GIRI` | 0x000C | padrao | — | identidade no catálogo; escala física — | [500,1000,1500,2000,2500,3000,3500,4000,4500,5000,5500,6000] | — | 12 / 500–6000 | Referências de rotação para tabelas. | INDÍCIO |
| `SEQUENZA_INIEZIONE_L0` | 0x000D / 0 | padrao | — | identidade no catálogo; escala física — | [0,1,2,182,182,182,182,182] | — | 8 / 0–182 | Sequência dos canais de injeção. Linha de índice 0. | INDÍCIO |
| `SEQUENZA_INIEZIONE_L1` | 0x000D / 1 | padrao | — | identidade no catálogo; escala física — | [1,2,12,0,0,0,0,0] | — | 8 / 0–12 | Sequência dos canais de injeção. Linha de índice 1. | INDÍCIO |
| `TIPO_ACCENS` | 0x0014 | padrao | — | identidade no catálogo; escala física — | [65] | — | 1 / 65–65 | Código de ignição ou entrada de rotação. | INDÍCIO |
| `TEMPO_INIEZIONE_CONTINUA` | 0x0036 | padrao | — | identidade no catálogo; escala física — | [255] | — | 1 / 255–255 | Tempo da injeção contínua. | INDÍCIO |
| `PARAM_INJ` | 0x004F | padrao | — | identidade no catálogo; escala física — | [0] | — | 1 / 0–0 | Parâmetro do injetor. Papel do código em aberto. | ABERTO |
| `BASE_TEMPI_GLOBALE` ⚠ | 0x0079 | padrao | — | identidade no catálogo; escala física — | [2560] | — | 1 / 2560–2560 | Base global de tempos. Vínculo ao fator do getter de troca em aberto. Bruto 2560 compatível com o fator do limiar de troca. Vínculo ao campo interno em aberto. | ABERTO |
| `TEMPO_MORTO_INIETTORI_BENZINA` | 0x007D | padrao | — | identidade no catálogo; escala física — | [234] | — | 1 / 234–234 | Compensação do tempo de resposta do injetor de gasolina. | INDÍCIO |
| `TEMPO_MORTO_INIETTORI_GAS` | 0x007E | padrao | — | identidade no catálogo; escala física — | [391] | — | 1 / 391–391 | Compensação do tempo de resposta do injetor de GNV. | INDÍCIO |
| `TINJ_3000RPM_L0` | 0x008F / 0 | padrao | — | identidade no catálogo; escala física — | [0,0] | — | 2 / 0–0 | Referências de tempo de injeção a 3.000 rpm. Linha de índice 0. | INDÍCIO |
| `TINJ_3000RPM_L1` | 0x008F / 1 | padrao | — | identidade no catálogo; escala física — | [0,0] | — | 2 / 0–0 | Referências de tempo de injeção a 3.000 rpm. Linha de índice 1. | INDÍCIO |
| `TINJ_3000RPM_L2` | 0x008F / 2 | padrao | — | identidade no catálogo; escala física — | [0,0] | — | 2 / 0–0 | Referências de tempo de injeção a 3.000 rpm. Linha de índice 2. | INDÍCIO |
| `TINJ_3000RPM_L3` | 0x008F / 3 | padrao | — | identidade no catálogo; escala física — | [0,0] | — | 2 / 0–0 | Referências de tempo de injeção a 3.000 rpm. Linha de índice 3. | INDÍCIO |
| `TINJ_3000RPM_L4` | 0x008F / 4 | padrao | — | identidade no catálogo; escala física — | [0,0] | — | 2 / 0–0 | Referências de tempo de injeção a 3.000 rpm. Linha de índice 4. | INDÍCIO |
| `TINJ_3000RPM_L5` | 0x008F / 5 | padrao | — | identidade no catálogo; escala física — | [0,0] | — | 2 / 0–0 | Referências de tempo de injeção a 3.000 rpm. Linha de índice 5. | INDÍCIO |
| `TINJ_3000RPM_L6` | 0x008F / 6 | padrao | — | identidade no catálogo; escala física — | [0,0] | — | 2 / 0–0 | Referências de tempo de injeção a 3.000 rpm. Linha de índice 6. | INDÍCIO |
| `TINJ_3000RPM_L7` | 0x008F / 7 | padrao | — | identidade no catálogo; escala física — | [0,0] | — | 2 / 0–0 | Referências de tempo de injeção a 3.000 rpm. Linha de índice 7. | INDÍCIO |
| `TIPO_INIETTORE` | 0x0094 | padrao | — | identidade no catálogo; escala física — | [27,37] | — | 2 / 27–37 | Vetor de códigos do tipo de injetor. | INDÍCIO |
| `TINJ_FILTRO` | 0x0098 | padrao | — | identidade no catálogo; escala física — | [1000,977,3125,7812,1172,4687,8984,7812] | — | 8 / 977–8984 | Parâmetros de filtro do tempo de injeção. | INDÍCIO |
| `CORRETTORE_BANCATA2` ⚠ | 0x009E | padrao | — | identidade no catálogo; escala física — | [0,0,0,0,0,0,0,0,0,0,0,0] | — | 12 / 0–0 | Correções associadas ao segundo banco de cilindros. Vetor zerado. Aplicabilidade ao motor de três cilindros em aberto. | ABERTO |
| `ADVANCED_PARAM_INJ` | 0x00DB | padrao | — | identidade no catálogo; escala física — | [2300,22,0,0,231,0] | — | 6 / 0–2300 | Parâmetros avançados do injetor. | INDÍCIO |
| `TAGLIA_INIETTORE` | 0x00E1 | padrao | — | identidade no catálogo; escala física — | [0] | — | 1 / 0–0 | Código de tamanho do injetor. Tabela de códigos em aberto. | INDÍCIO |
| `ADV_PARAM_INJ` | 0x00F1 | padrao | — | identidade no catálogo; escala física — | [0,0,0,0,0,0,0,0,300,5000,4,195] | — | 12 / 0–5000 | Vetor de parâmetros avançados de injeção. | INDÍCIO |
| `NUM_DENTI_ALBERO_CAMME` | 0x00F9 | padrao | dentes | bruto × 1 | [0] | 0 | 1 / 0–0 | Número de dentes da referência do comando de válvulas. | MEDIDO |
| `ADV_OFFSET_INJ_PETROL` | 0x00F2 | padrao | — | identidade no catálogo; escala física — | [0,0,0,0,0,0,0,0,0,0] | — | 10 / 0–0 | Compensações do tempo morto da injeção de gasolina. | INDÍCIO |
| `ADV_OFFSET_INJ_GAS` | 0x00F3 | padrao | — | identidade no catálogo; escala física — | [0,0,0,0,0,0,0,0,0,0] | — | 10 / 0–0 | Compensações do tempo morto da injeção de gás. | INDÍCIO |

## Identificação, uso e diagnóstico

| Nome | Endereço / índice | Família do original | Unidade | Escala | Bruto | Valor interpretado | n / mínimo–máximo bruto | O que significa | Prova |
|---|---|---|---|---|---|---|---|---|---|
| `PARAM_VARI` | 0x0138 | padrao | — | identidade no catálogo; escala física — | [800,0,0,0,0,0,0,0,0,0] | — | 10 / 0–800 | Parâmetros diversos. Função por elemento em aberto. | ABERTO |
| `FLAG_CONF1` ⚠ | 0x0003 | padrao | bit | bruto[0] & 0x0002 | [9350,4177] | 1 | 2 / 4177–9350 | Palavras de configuração. Um bit é associado ao tipo de combustível. Opções do seletor em aberto. | INDÍCIO |
| `FLAG_CONF2` | 0x00C0 | padrao | bit | bruto[0] & 0x0002 | [1,0] | false | 2 / 0–1 | Palavras de configuração. Um bit é associado à partida a gás quente. | MEDIDO |
| `FLAG_CONF3` | 0x00FA | padrao | bit | bruto[0] & 0x0020 | [32,0] | true | 2 / 0–32 | Palavras de configuração. Um bit é associado ao anti-apagão. | MEDIDO |
| `TEMPO_GAS` ⚠ | 0x003B | padrao | — | identidade no catálogo; escala física — | [3031] | — | 1 / 3031–3031 | Contador associado ao uso em GNV. Unidade em aberto. 3031/(3031+548) = 84,69% da soma dos brutos. Base temporal comum em aberto. | ABERTO |
| `TEMPO_BENZINA` ⚠ | 0x003C | padrao | — | identidade no catálogo; escala física — | [548] | — | 1 / 548–548 | Contador associado ao uso em gasolina. Unidade em aberto. Unidade, reinício e comparabilidade com TEMPO_GAS em aberto. | ABERTO |
| `TEMPO_GAS_PARZIALE` ⚠ | 0x0055 | padrao | — | identidade no catálogo; escala física — | [4483] | — | 1 / 4483–4483 | Contador parcial associado ao uso em GNV. Janela em aberto. Bruto 4483 supera o contador GNV de 3031, sugerindo bases ou reinícios distintos. | ABERTO |
| `TEMPO_TAGLIANDI` ⚠ | 0x0058 | padrao | — | identidade no catálogo; escala física — | [1080] | — | 1 / 1080–1080 | Contador associado à revisão. Unidade em aberto. Bruto 1080. Unidade e reinício em aberto. | ABERTO |
| `SERIAL_NUMBER` | 0x0000 | padrao | bytes | ASCII imprimível; demais como · | [52,90,48,51,120,65,99,103,72,98,55,70,117,48,114,89,101,106,65,115] | 4Z03xAcgHb7Fu0rYejAs | 20 / 48–120 | Bytes do número de série armazenado pela central. | INDÍCIO |
| `REGISTRO_INIT` | 0x0001 | padrao | — | identidade no catálogo; escala física — | [0] | — | 1 / 0–0 | Registro interno de inicialização. | INDÍCIO |
| `REGISTRO_EE` | 0x0002 | padrao | — | identidade no catálogo; escala física — | [172] | — | 1 / 172–172 | Registro interno de memória persistente. | INDÍCIO |
| `TEST_WORD` | 0x0012 | padrao | — | identidade no catálogo; escala física — | [0] | — | 1 / 0–0 | Palavra interna de teste. Interpretação em aberto. | ABERTO |
| `MODELLO_HARDWARE` | 0x0015 | padrao | — | identidade no catálogo; escala física — | [4] | — | 1 / 4–4 | Código de modelo da placa da central. | INDÍCIO |
| `ABIL_DIAGNOSI` | 0x001C | padrao | — | identidade no catálogo; escala física — | [49,3,160,0,0] | — | 5 / 0–160 | Máscaras de habilitação dos diagnósticos. | INDÍCIO |
| `STATO_DIAGNOSI` | 0x001D | padrao | — | identidade no catálogo; escala física — | [0,0,0,0,0] | — | 5 / 0–0 | Estado dos diagnósticos. Mapa de bits em aberto. | INDÍCIO |
| `ACTION_DIAGNOSI_L0` | 0x001F / 0 | padrao | — | identidade no catálogo; escala física — | [123,0,0,0,0] | — | 5 / 0–123 | Tabela de ações ligadas ao diagnóstico. Linha de índice 0. | INDÍCIO |
| `ACTION_DIAGNOSI_L1` | 0x001F / 1 | padrao | — | identidade no catálogo; escala física — | [0,0,0,0,0] | — | 5 / 0–0 | Tabela de ações ligadas ao diagnóstico. Linha de índice 1. | INDÍCIO |
| `ACTION_DIAGNOSI_L2` | 0x001F / 2 | padrao | — | identidade no catálogo; escala física — | [0,0,0,0,0] | — | 5 / 0–0 | Tabela de ações ligadas ao diagnóstico. Linha de índice 2. | INDÍCIO |
| `DIAGNOSI_INJ_BENZ` | 0x0021 | padrao | — | identidade no catálogo; escala física — | [0] | — | 1 / 0–0 | Registro de diagnóstico dos injetores de gasolina. | INDÍCIO |
| `SUB_CLIENT_CODE` ⚠ | 0x0033 | padrao | — | identidade no catálogo; escala física — | [0] | — | 1 / 0–0 | Código secundário da aplicação ou cliente do firmware. Mesmo pedido de TEMPO_CUTOFF_LR. Outro nome de família usa o mesmo formato e endereço. | INDÍCIO |
| `IDENTIFICATIVO` | 0x0035 | padrao | bytes | ASCII imprimível; demais como · | [0,0,50,48,56,32,82,69,70,73,78,79,32,65,71,79,83,84,79,0,0,0,0,0,0,0,0,0,0,0] | ··208 REFINO AGOSTO··········· | 30 / 0–84 | Identificador armazenado. Estrutura em aberto. | INDÍCIO |
| `CODICE_CLIENTE` | 0x0040 | padrao | — | identidade no catálogo; escala física — | [254] | — | 1 / 254–254 | Código da aplicação ou cliente do firmware. | INDÍCIO |
| `MINIMA_VERSIONE_INTERFACCIA` | 0x004C | padrao | — | identidade no catálogo; escala física — | [1025] | — | 1 / 1025–1025 | Código da versão mínima de interface. | INDÍCIO |
| `TEMP_DIAGNOSI` | 0x0051 | padrao | — | identidade no catálogo; escala física — | [247,2,224,2] | — | 4 / 2–247 | Referências de temperatura para diagnóstico. | INDÍCIO |
| `WARNING_VERSIONE_INTERFACCIA` | 0x005B | padrao | — | identidade no catálogo; escala física — | [1025] | — | 1 / 1025–1025 | Código de versão da interface associado a aviso. | INDÍCIO |
| `TIPO_CONNESSIONE_OBD_LR` ⚠ | 0x0074 | LR | — | identidade no catálogo; escala física — | [50] | — | 1 / 50–50 | Código de conexão OBD da família LR. Mesmo pedido de CORR_ARRICCHIMENTO. ACK compartilhado não prova variante LR ativa. Outro nome de família usa o mesmo formato e endereço. | ABERTO |
| `MASK_FUNCTION` | 0x00C2 | padrao | — | identidade no catálogo; escala física — | [127,13,3,248,1,0,237,221,55,32,63,188,145,144,67,21,68,6,192,0,0,0,0,0,0,0,0,0,0,0] | — | 30 / 0–248 | Máscaras de disponibilidade de funções. | INDÍCIO |
| `OVER_PRESSURE_DIAGNOSYS` | 0x00C9 | padrao | — | identidade no catálogo; escala física — | [2500] | — | 1 / 2500–2500 | Referência de diagnóstico de pressão excessiva. | INDÍCIO |
| `PARAMETRI_TAGLIANDI` | 0x00ED | padrao | — | identidade no catálogo; escala física — | [0,0,255] | — | 3 / 0–255 | Parâmetros ligados à revisão. | INDÍCIO |
| `FLASH_LUBE_PARAMETER` | 0x00F8 | padrao | — | identidade no catálogo; escala física — | [168,4,18000,3600] | — | 4 / 4–18000 | Parâmetros ligados à lubrificação auxiliar. | INDÍCIO |
| `ABIL_FREEZEFRAME` | 0x0179 | padrao | — | identidade no catálogo; escala física — | [255,255,255,255,255] | — | 5 / 255–255 | Máscaras de habilitação da captura de diagnóstico. | INDÍCIO |

## AutoCal e memória de aprendizado

| Nome | Endereço / índice | Família do original | Unidade | Escala | Bruto | Valor interpretado | n / mínimo–máximo bruto | O que significa | Prova |
|---|---|---|---|---|---|---|---|---|---|
| `CALIBRATION_VAL_1` | 0x0172 | padrao | — | identidade no catálogo; escala física — | [1,3,3,1,3,3,1,3,3,1] | — | 10 / 1–3 | Vetor de calibração. Função por elemento em aberto. | ABERTO |
| `MAX_RPM_FOR_AUTOCAL` ⚠ | 0x017A | padrao | rpm | bruto / 1 | [3000] | 3000.0 | 1 / 3000–3000 | Rotação máxima configurada para o aprendizado. Conversão conferida com AutoCal. Unidade inferida pelo nome e por campos da mesma grandeza. | INDÍCIO |
| `DIFF_ENG_SPD_THD` ⚠ | 0x0183 | padrao | rpm | bruto / 1 | [400] | 400.0 | 1 / 400–400 | Limiar de diferença de rotação na aquisição. Conversão conferida com AutoCal. Unidade inferida pelo nome e por campos da mesma grandeza. | INDÍCIO |
| `DELTA_ENG_SPD_THD` ⚠ | 0x0184 | padrao | rpm | bruto / 1 | [200] | 200.0 | 1 / 200–200 | Limiar de variação de rotação na aquisição. Conversão conferida com AutoCal. Unidade inferida pelo nome e por campos da mesma grandeza. | INDÍCIO |
| `DIFF_MNFLD_PRESS_THD` ⚠ | 0x0185 | padrao | bar | bruto / 1024 | [512] | 0.5 | 1 / 512–512 | Limiar de diferença de pressão do coletor na aquisição. Conversão conferida com AutoCal. Unidade inferida pelo nome e por campos da mesma grandeza. | INDÍCIO |
| `DELTA_MNFLD_PRESS_THD` ⚠ | 0x0186 | padrao | bar | bruto / 1024 | [51] | 0.0498046875 | 1 / 51–51 | Limiar de variação de pressão do coletor na aquisição. Conversão conferida com AutoCal. Unidade inferida pelo nome e por campos da mesma grandeza. | INDÍCIO |
| `DIFF_PETR_TINJ_T_THD` ⚠ | 0x0187 | padrao | ms | bruto / 512 | [2048] | 4.0 | 1 / 2048–2048 | Limiar de diferença no tempo de injeção de gasolina na aquisição. Conversão conferida com AutoCal. Unidade inferida pelo nome e por campos da mesma grandeza. | INDÍCIO |
| `DELTA_PETR_INJ_T_THD` ⚠ | 0x0188 | padrao | ms | bruto / 512 | [512] | 1.0 | 1 / 512–512 | Limiar de variação no tempo de injeção de gasolina na aquisição. Conversão conferida com AutoCal. Unidade inferida pelo nome e por campos da mesma grandeza. | INDÍCIO |
| `DISABLE_ACQ_BAND` | 0x018B | padrao | — | identidade no catálogo; escala física — | [0] | — | 1 / 0–0 | Parâmetro de desativação de banda de aquisição. | INDÍCIO |
| `AUTOCAL_IDLE_MIN_BUF_PETR_THD` ⚠ | 0x0165 / 0 | padrao | — | identidade no catálogo; escala física — | [3] | — | 1 / 3–3 | Limiar do buffer de gasolina em marcha lenta segundo o nome do app. Retorno 3 no pedido indexado 0 do app. A leitura escalar do AutoCal sob nome genérico retorna 7. | ABERTO |
| `AUTOCAL_IDLE_MIN_BUF_UPD_PETR_THD` ⚠ | 0x0165 / 1 | padrao | — | identidade no catálogo; escala física — | [3] | — | 1 / 3–3 | Limiar de atualização do buffer de gasolina em marcha lenta segundo o nome do app. Retorno 3 no índice 1. A função é indicada pelo nome do app. | INDÍCIO |
| `MAX_AUTOMATCH` ⚠ | 0x0165 / 2 | padrao | contagem | bruto × 1 | [3] | 3 | 1 / 3–3 | Limite de AutoMatch identificado pelo app no índice 2. Mesmo pedido de VECT_AUTOCAL_U8_2. | MEDIDO |
| `TEMP_AUTOTARATURA` | 0x0090 | padrao | — | identidade no catálogo; escala física — | [67] | — | 1 / 67–67 | Referência térmica da calibração automática. | INDÍCIO |
| `SCARTO_MINIMO_TARATURA` | 0x0091 | padrao | — | identidade no catálogo; escala física — | [39,0] | — | 2 / 0–39 | Diferença mínima associada à calibração. | INDÍCIO |
| `SPOSTAMENTO_TARATURA` | 0x0093 | padrao | — | identidade no catálogo; escala física — | [117] | — | 1 / 117–117 | Deslocamento associado à calibração. | INDÍCIO |
| `MAPPA_CORR_TARATURA_L0` | 0x0095 / 0 | padrao | — | identidade no catálogo; escala física — | [0,0,0,0] | — | 4 / 0–0 | Tabela de correções da calibração. Linha de índice 0. | INDÍCIO |
| `MAPPA_CORR_TARATURA_L1` | 0x0095 / 1 | padrao | — | identidade no catálogo; escala física — | [0,0,0,0] | — | 4 / 0–0 | Tabela de correções da calibração. Linha de índice 1. | INDÍCIO |
| `MAPPA_CORR_TARATURA_L2` | 0x0095 / 2 | padrao | — | identidade no catálogo; escala física — | [0,0,0,0] | — | 4 / 0–0 | Tabela de correções da calibração. Linha de índice 2. | INDÍCIO |
| `MAPPA_CORR_TARATURA_L3` | 0x0095 / 3 | padrao | — | identidade no catálogo; escala física — | [0,0,0,0] | — | 4 / 0–0 | Tabela de correções da calibração. Linha de índice 3. | INDÍCIO |
| `GIRI_AUTOTARATURA` | 0x0096 | padrao | — | identidade no catálogo; escala física — | [600] | — | 1 / 600–600 | Referência de rotação da calibração automática. | INDÍCIO |
| `PARAM_AUTOTARATURA` | 0x0097 | padrao | — | identidade no catálogo; escala física — | [1,5,2] | — | 3 / 1–5 | Parâmetros da calibração automática. | INDÍCIO |
| `SequenzaAutomaticaAcquisita` | 0x017E | padrao | — | identidade no catálogo; escala física — | [0] | — | 1 / 0–0 | Registro da aquisição automática da sequência de injeção. | INDÍCIO |
| `VECT_AUTOCAL_U8_2` ⚠ | 0x0165 / 2 | padrao | contagem | bruto × 1 | [3] | 3 | 1 / 3–3 | Mesmo limite de AutoMatch com nome genérico do original. Mesmo pedido de MAX_AUTOMATCH. | MEDIDO |
| `NUM_ATUOMATCH_EXECUTED` | 0x0174 | padrao | contagem | bruto × 1 | [4] | 4 | 1 / 4–4 | Contador de execuções do AutoMatch, grafia do original. | MEDIDO |
| `PETR_INJ_TBUF_GAS_EE` ⚠ | 0x014E | padrao | ms | bruto / 512 (hipótese EEPROM) | [981,1245,1613,1706,1831,2057,2258,2384,2657,2641,2970,3352,3937,4639,5011,5518,0,0] | [1.916015625,2.431640625,3.150390625,3.33203125,3.576171875,4.017578125,4.41015625,4.65625,5.189453125,5.158203125,5.80078125,6.546875,7.689453125,9.060546875,9.787109375,10.77734375,0.0,0.0] | 18 / 0–5518 | Buffer persistente de pulso pedido de gasolina durante uso de GNV. Escala transferida dos buffers em RAM. O catálogo do campo EEPROM só declara identidade. | INDÍCIO |
| `PETR_INJ_TBUF_GAS_PREV_EE` ⚠ | 0x014F | padrao | ms | bruto / 512 (hipótese EEPROM) | [965,0,1392,1492,0,1853,1978,2109,2468,2932,3242,3668,4500,4870,5266,5797,0,0] | [1.884765625,0.0,2.71875,2.9140625,0.0,3.619140625,3.86328125,4.119140625,4.8203125,5.7265625,6.33203125,7.1640625,8.7890625,9.51171875,10.28515625,11.322265625,0.0,0.0] | 18 / 0–5797 | Buffer persistente anterior de pulso pedido durante uso de GNV. Escala transferida dos buffers em RAM. O catálogo do campo EEPROM só declara identidade. | INDÍCIO |
| `PETR_INJ_TBUF_PETR_EE` ⚠ | 0x0150 | padrao | ms | bruto / 512 (hipótese EEPROM) | [1133,1521,1580,1816,2030,2314,2543,2732,2809,2919,3270,3376,3938,4493,4857,5304,0,0] | [2.212890625,2.970703125,3.0859375,3.546875,3.96484375,4.51953125,4.966796875,5.3359375,5.486328125,5.701171875,6.38671875,6.59375,7.69140625,8.775390625,9.486328125,10.359375,0.0,0.0] | 18 / 0–5304 | Buffer persistente de pulso pedido durante uso de gasolina. Escala transferida dos buffers em RAM. O catálogo do campo EEPROM só declara identidade. | INDÍCIO |
| `MNFLD_PRESS_BUF_GAS_EE` ⚠ | 0x0151 | padrao | bar | bruto / 1024 (hipótese EEPROM) | [201,276,342,380,432,473,527,577,639,687,741,795,842,894,932,989,0,0] | [0.1962890625,0.26953125,0.333984375,0.37109375,0.421875,0.4619140625,0.5146484375,0.5634765625,0.6240234375,0.6708984375,0.7236328125,0.7763671875,0.822265625,0.873046875,0.91015625,0.9658203125,0.0,0.0] | 18 / 0–989 | Buffer persistente da pressão do coletor durante uso de GNV. Escala transferida dos buffers em RAM. O catálogo do campo EEPROM só declara identidade. | INDÍCIO |
| `MNFLD_PRESS_BUF_GAS_PREV_EE` ⚠ | 0x0152 | padrao | bar | bruto / 1024 (hipótese EEPROM) | [212,0,320,374,0,486,537,566,627,691,752,791,847,893,937,994,0,0] | [0.20703125,0.0,0.3125,0.365234375,0.0,0.474609375,0.5244140625,0.552734375,0.6123046875,0.6748046875,0.734375,0.7724609375,0.8271484375,0.8720703125,0.9150390625,0.970703125,0.0,0.0] | 18 / 0–994 | Buffer persistente anterior da pressão do coletor durante uso de GNV. Escala transferida dos buffers em RAM. O catálogo do campo EEPROM só declara identidade. | INDÍCIO |
| `MNFLD_PRESS_BUF_PETR_EE` ⚠ | 0x0153 | padrao | bar | bruto / 1024 (hipótese EEPROM) | [187,293,316,395,427,479,531,582,637,686,731,791,841,893,933,991,0,0] | [0.1826171875,0.2861328125,0.30859375,0.3857421875,0.4169921875,0.4677734375,0.5185546875,0.568359375,0.6220703125,0.669921875,0.7138671875,0.7724609375,0.8212890625,0.8720703125,0.9111328125,0.9677734375,0.0,0.0] | 18 / 0–991 | Buffer persistente da pressão do coletor durante uso de gasolina. Escala transferida dos buffers em RAM. O catálogo do campo EEPROM só declara identidade. | INDÍCIO |
| `BUF_UPD_GAS_EE` | 0x0154 | padrao | contagem | bruto × 1 | [10,10,10,10,10,10,10,10,10,10,10,10,10,10,10,10,0,0] | [10,10,10,10,10,10,10,10,10,10,10,10,10,10,10,10,0,0] | 18 / 0–10 | Contagens persistentes de atualização do buffer GNV. | INDÍCIO |
| `BUF_UPD_PETR_EE` | 0x0155 | padrao | contagem | bruto × 1 | [10,10,10,10,10,10,10,10,10,10,10,10,10,10,10,10,0,0] | [10,10,10,10,10,10,10,10,10,10,10,10,10,10,10,10,0,0] | 18 / 0–10 | Contagens persistentes de atualização do buffer gasolina. | INDÍCIO |
| `VECT_EE_S16` | 0x0156 | padrao | — | identidade no catálogo; escala física — | [0,0,0] | — | 3 / 0–0 | Vetor persistente de 16 bits com sinal. Função em aberto. | ABERTO |
| `VECT_EE_U16` | 0x0157 | padrao | — | identidade no catálogo; escala física — | [0,0,0] | — | 3 / 0–0 | Vetor persistente de 16 bits sem sinal. Função em aberto. | ABERTO |
| `MUL_UPD_CALL_CNTR_EE` | 0x015A | padrao | contagem | bruto × 1 | [4] | 4 | 1 / 4–4 | Contador persistente de atualizações do multiplicador. | INDÍCIO |

## Nível e sensores

| Nome | Endereço / índice | Família do original | Unidade | Escala | Bruto | Valor interpretado | n / mínimo–máximo bruto | O que significa | Prova |
|---|---|---|---|---|---|---|---|---|---|
| `RIF_PRESS_DIFF` ⚠ | 0x007B | padrao | — | identidade no catálogo; escala física — | [800,920,1040,1160,1280,1399,1520,1640,1760,1879,2000,2083,2167,2251,2335] | — | 15 / 800–2335 | Referências de pressão diferencial para compensação. Escala da tabela em aberto. A escala da pressão ao vivo pertence a outro campo. | ABERTO |
| `COEFF_PRESS_DIFF` | 0x007C | padrao | — | identidade no catálogo; escala física — | [4594,4022,3486,2980,2500,2041,1602,1180,773,380,0,-259,-513,-762,-1007] | — | 15 / -1007–4594 | Coeficientes de compensação por pressão diferencial. | INDÍCIO |
| `TIPO_SENSORE` ⚠ | 0x0024 | padrao | — | identidade no catálogo; escala física — | [129] | — | 1 / 129–129 | Código do sensor de nível. O significado de 0x81 está em aberto. 0x81 sem decodificação confirmada em level_calibration. | ABERTO |
| `RIF_SENSORE` | 0x0025 | padrao | contagens cruas | identidade | [39,93,143,219] | [39,93,143,219] | 4 / 39–219 | Quatro referências cruas do sensor de nível do GNV. | MEDIDO |
| `LO_PASS_FILT_CON_FAST` ⚠ | 0x0114 / 0 | padrao | adimensional | bruto / 32768 | [32768] | 1.0 | 1 / 32768–32768 | Coeficiente rápido de suavização do nível. Período do filtro e associação ao byte 13 em aberto. | MEDIDO |
| `LO_PASS_FILT_CON_SLOW` ⚠ | 0x0114 / 1 | padrao | adimensional | bruto / 32768 | [4915] | 0.149993896484375 | 1 / 4915–4915 | Coeficiente lento de suavização do nível. Período do filtro e associação ao byte 13 em aberto. | MEDIDO |
| `ISTERESI_RIACCENSIONE` | 0x012C / 0 | padrao | — | identidade no catálogo; escala física — | [3] | — | 1 / 3–3 | Histerese associada à indicação das luzes de nível. | INDÍCIO |
| `SOGLIA_LED_1` | 0x012C / 1 | padrao | — | identidade no catálogo; escala física — | [10] | — | 1 / 10–10 | Referência de acionamento da indicação de nível 1. | INDÍCIO |
| `SOGLIA_LED_2` | 0x012C / 2 | padrao | — | identidade no catálogo; escala física — | [37] | — | 1 / 37–37 | Referência de acionamento da indicação de nível 2. | INDÍCIO |
| `SOGLIA_LED_3` | 0x012C / 3 | padrao | — | identidade no catálogo; escala física — | [62] | — | 1 / 62–62 | Referência de acionamento da indicação de nível 3. | INDÍCIO |
| `SOGLIA_LED_4` | 0x012C / 4 | padrao | — | identidade no catálogo; escala física — | [90] | — | 1 / 90–90 | Referência de acionamento da indicação de nível 4. | INDÍCIO |
| `RIF_TEMP_FAM_A` ⚠ | 0x002A | — | — | — | [0,38,50,58,67,77,83,88,100,255] | — | 10 / 0–255 | Referências térmicas do redutor padrão ou do gás LR. Nome agregado do app. Identidade funcional por família em aberto. | ABERTO |
| `COEFF_TEMP_FAM_A` ⚠ | 0x002B | — | — | — | [100,99,97,94,91,89,86,82,80] | — | 9 / 80–100 | Compensação térmica do redutor padrão ou do gás LR. Nome agregado do app. Identidade funcional por família em aberto. | ABERTO |
| `RIF_TEMP_FAM_B` ⚠ | 0x005C | — | — | — | [0,24,38,50,67,88,113,155,195,255] | — | 10 / 0–255 | Referências térmicas do gás padrão ou do redutor LR. Nome agregado do app. Identidade funcional por família em aberto. | ABERTO |
| `COEFF_TEMP_FAM_B` ⚠ | 0x005D | — | — | — | [107,105,103,101,100,98,97,94,92] | — | 9 / 92–107 | Compensação térmica do gás padrão ou do redutor LR. Nome agregado do app. Identidade funcional por família em aberto. | ABERTO |
| `RIF_PRESS_COLL` ⚠ | 0x005F | padrao | — | identidade no catálogo; escala física — | [299,400,500,599,699,800,900,1000,1100,1199,1300,1399,1500,1600,1699] | — | 15 / 299–1699 | Referências de pressão do coletor para compensação. Escala da tabela em aberto. A escala da pressão ao vivo pertence a outro campo. | ABERTO |
| `COEFF_PRESS_COLL` | 0x0060 | padrao | — | identidade no catálogo; escala física — | [0,0,0,0,0,0,0,0,0,0,0,0,0,0,0] | — | 15 / 0–0 | Coeficientes de compensação por pressão do coletor. | INDÍCIO |
| `MAP_ESTERNO` | 0x0078 | padrao | — | identidade no catálogo; escala física — | [100,500,100,500,35,826] | — | 6 / 35–826 | Parâmetros do sensor externo de pressão do coletor. | INDÍCIO |
| `TIPO_SENSORE_TEMPERATURA` | 0x0086 | padrao | — | identidade no catálogo; escala física — | [0] | — | 1 / 0–0 | Código do tipo de sensor de temperatura. | INDÍCIO |
| `PARAMETRI_TEMP` | 0x008A | padrao | — | identidade no catálogo; escala física — | [18,92,5,-20,30] | — | 5 / -20–92 | Parâmetros de conversão ou compensação térmica. | INDÍCIO |
| `ECU_TEMP` | 0x008B | padrao | — | identidade no catálogo; escala física — | [231,224,216,206,195,183,170,156,142,128,114,101,89,78,68,59,51,44,38,33,29,25,22,19,16,14,12,11,10,8] | — | 30 / 8–231 | Vetor associado à temperatura da central. | INDÍCIO |
| `RIF_PRESS_ASS` | 0x00DF | padrao | — | identidade no catálogo; escala física — | [58,61,65,68,70,72,73,76,78,80,81,82,83,84,85] | — | 15 / 58–85 | Referências de pressão absoluta para compensação. | INDÍCIO |
| `COEFF_PRESS_ASS` | 0x00E0 | padrao | — | identidade no catálogo; escala física — | [0,140,270,459,621,819,1050,1319,1650,2039,2260,2500,2780,3100,3420] | — | 15 / 0–3420 | Coeficientes de compensação por pressão absoluta. | INDÍCIO |

## Mapa K e filtros

| Nome | Endereço / índice | Família do original | Unidade | Escala | Bruto | Valor interpretado | n / mínimo–máximo bruto | O que significa | Prova |
|---|---|---|---|---|---|---|---|---|---|
| `TEMPI_PER_K` | 0x0037 | padrao | ms | bruto × 0.00256 | [781,977,1172,1367,1758,2344,3125,3906,4687,5469,6250,7031] | [1.99936,2.50112,3.00032,3.49952,4.50048,6.00064,8.0,9.99936,11.99872,14.00064,16.0,17.99936] | 12 / 781–7031 | Eixo de tempo de injeção de gasolina do Mapa K. | MEDIDO |
| `GIRI_PER_K` | 0x003D | padrao | rpm | identidade, conferida com rpmBins | [850,1350,1850,2500,3000,3500,4000,4500,5000,5500,6000,6500] | [850,1350,1850,2500,3000,3500,4000,4500,5000,5500,6000,6500] | 12 / 850–6500 | Eixo de rotação do Mapa K. | MEDIDO |
| `MAP_K_L0` | 0x0054 / 0 | padrao | contagens K | identidade, conferida com k_read_map | [168,160,160,160,160,160,160,160,160,160,160,160] | [168,160,160,160,160,160,160,160,160,160,160,160] | 12 / 160–168 | Valores de correção da dosagem de gás na grade de pulso de gasolina e rotação. Linha de índice 0. Referência de pulso 2 ms. | MEDIDO |
| `MAP_K_L1` | 0x0054 / 1 | padrao | contagens K | identidade, conferida com k_read_map | [168,160,160,160,160,160,160,160,160,160,160,160] | [168,160,160,160,160,160,160,160,160,160,160,160] | 12 / 160–168 | Valores de correção da dosagem de gás na grade de pulso de gasolina e rotação. Linha de índice 1. Referência de pulso 2.5 ms. | MEDIDO |
| `MAP_K_L2` | 0x0054 / 2 | padrao | contagens K | identidade, conferida com k_read_map | [168,160,160,160,160,160,160,160,160,160,160,160] | [168,160,160,160,160,160,160,160,160,160,160,160] | 12 / 160–168 | Valores de correção da dosagem de gás na grade de pulso de gasolina e rotação. Linha de índice 2. Referência de pulso 3 ms. | MEDIDO |
| `MAP_K_L3` | 0x0054 / 3 | padrao | contagens K | identidade, conferida com k_read_map | [168,160,160,160,160,160,160,160,160,160,160,160] | [168,160,160,160,160,160,160,160,160,160,160,160] | 12 / 160–168 | Valores de correção da dosagem de gás na grade de pulso de gasolina e rotação. Linha de índice 3. Referência de pulso 3.5 ms. | MEDIDO |
| `MAP_K_L4` | 0x0054 / 4 | padrao | contagens K | identidade, conferida com k_read_map | [168,160,160,160,160,160,160,160,160,160,160,160] | [168,160,160,160,160,160,160,160,160,160,160,160] | 12 / 160–168 | Valores de correção da dosagem de gás na grade de pulso de gasolina e rotação. Linha de índice 4. Referência de pulso 4.5 ms. | MEDIDO |
| `MAP_K_L5` | 0x0054 / 5 | padrao | contagens K | identidade, conferida com k_read_map | [168,160,160,160,160,160,160,160,160,160,160,160] | [168,160,160,160,160,160,160,160,160,160,160,160] | 12 / 160–168 | Valores de correção da dosagem de gás na grade de pulso de gasolina e rotação. Linha de índice 5. Referência de pulso 6 ms. | MEDIDO |
| `MAP_K_L6` | 0x0054 / 6 | padrao | contagens K | identidade, conferida com k_read_map | [168,160,160,160,160,160,160,160,160,160,160,160] | [168,160,160,160,160,160,160,160,160,160,160,160] | 12 / 160–168 | Valores de correção da dosagem de gás na grade de pulso de gasolina e rotação. Linha de índice 6. Referência de pulso 8 ms. | MEDIDO |
| `MAP_K_L7` | 0x0054 / 7 | padrao | contagens K | identidade, conferida com k_read_map | [168,160,160,160,160,160,160,160,160,160,160,160] | [168,160,160,160,160,160,160,160,160,160,160,160] | 12 / 160–168 | Valores de correção da dosagem de gás na grade de pulso de gasolina e rotação. Linha de índice 7. Referência de pulso 10 ms. | MEDIDO |
| `MAP_K_L8` | 0x0054 / 8 | padrao | contagens K | identidade, conferida com k_read_map | [168,160,160,160,160,160,160,160,160,160,160,160] | [168,160,160,160,160,160,160,160,160,160,160,160] | 12 / 160–168 | Valores de correção da dosagem de gás na grade de pulso de gasolina e rotação. Linha de índice 8. Referência de pulso 12 ms. | MEDIDO |
| `MAP_K_L9` | 0x0054 / 9 | padrao | contagens K | identidade, conferida com k_read_map | [168,160,160,160,160,160,160,160,160,160,160,160] | [168,160,160,160,160,160,160,160,160,160,160,160] | 12 / 160–168 | Valores de correção da dosagem de gás na grade de pulso de gasolina e rotação. Linha de índice 9. Referência de pulso 14 ms. | MEDIDO |
| `MAP_K_L10` | 0x0054 / 10 | padrao | contagens K | identidade, conferida com k_read_map | [168,160,160,160,160,160,160,160,160,160,160,160] | [168,160,160,160,160,160,160,160,160,160,160,160] | 12 / 160–168 | Valores de correção da dosagem de gás na grade de pulso de gasolina e rotação. Linha de índice 10. Referência de pulso 16 ms. | MEDIDO |
| `MAP_K_L11` | 0x0054 / 11 | padrao | contagens K | identidade, conferida com k_read_map | [168,160,160,160,160,160,160,160,160,160,160,160] | [168,160,160,160,160,160,160,160,160,160,160,160] | 12 / 160–168 | Valores de correção da dosagem de gás na grade de pulso de gasolina e rotação. Linha de índice 11. Referência de pulso 18 ms. | MEDIDO |
| `MAP_K_L12` ⚠ | 0x0054 / 12 | padrao | contagens K | identidade, conferida com k_read_map | [239,239,239,239,239,239,241,242,243,244,245,245] | [239,239,239,239,239,239,241,242,243,244,245,245] | 12 / 239–245 | Valores de correção da dosagem de gás na grade de pulso de gasolina e rotação. Linha de índice 12. Linha especial do protocolo, fora da grade de 12 linhas. | MEDIDO |
| `MAPPA_FILTRO_BENZINA_L0` | 0x0071 / 0 | padrao | — | identidade no catálogo; escala física — | [41,45,49,51,49,49,49,49,49,49,49,49] | — | 12 / 41–51 | Tabela do filtro do pedido de gasolina. Efeito por célula em aberto. Linha de índice 0. | INDÍCIO |
| `MAPPA_FILTRO_BENZINA_L1` | 0x0071 / 1 | padrao | — | identidade no catálogo; escala física — | [45,50,54,56,53,53,53,53,53,53,53,53] | — | 12 / 45–56 | Tabela do filtro do pedido de gasolina. Efeito por célula em aberto. Linha de índice 1. | INDÍCIO |
| `MAPPA_FILTRO_BENZINA_L2` | 0x0071 / 2 | padrao | — | identidade no catálogo; escala física — | [50,54,58,60,58,58,58,58,58,58,58,58] | — | 12 / 50–60 | Tabela do filtro do pedido de gasolina. Efeito por célula em aberto. Linha de índice 2. | INDÍCIO |
| `MAPPA_FILTRO_BENZINA_L3` | 0x0071 / 3 | padrao | — | identidade no catálogo; escala física — | [54,59,63,66,63,63,63,63,63,63,63,63] | — | 12 / 54–66 | Tabela do filtro do pedido de gasolina. Efeito por célula em aberto. Linha de índice 3. | INDÍCIO |
| `MAPPA_FILTRO_BENZINA_L4` | 0x0071 / 4 | padrao | — | identidade no catálogo; escala física — | [57,63,68,71,68,68,68,68,68,68,68,68] | — | 12 / 57–71 | Tabela do filtro do pedido de gasolina. Efeito por célula em aberto. Linha de índice 4. | INDÍCIO |
| `MAPPA_FILTRO_BENZINA_L5` | 0x0071 / 5 | padrao | — | identidade no catálogo; escala física — | [61,67,72,77,74,74,74,74,74,74,74,74] | — | 12 / 61–77 | Tabela do filtro do pedido de gasolina. Efeito por célula em aberto. Linha de índice 5. | INDÍCIO |
| `MAPPA_FILTRO_BENZINA_L6` | 0x0071 / 6 | padrao | — | identidade no catálogo; escala física — | [65,71,77,83,79,79,79,79,79,79,79,79] | — | 12 / 65–83 | Tabela do filtro do pedido de gasolina. Efeito por célula em aberto. Linha de índice 6. | INDÍCIO |
| `MAPPA_FILTRO_BENZINA_L7` | 0x0071 / 7 | padrao | — | identidade no catálogo; escala física — | [70,77,82,90,86,86,86,86,86,86,86,86] | — | 12 / 70–90 | Tabela do filtro do pedido de gasolina. Efeito por célula em aberto. Linha de índice 7. | INDÍCIO |
| `MAPPA_FILTRO_BENZINA_L8` | 0x0071 / 8 | padrao | — | identidade no catálogo; escala física — | [74,82,88,97,93,93,93,93,93,93,93,93] | — | 12 / 74–97 | Tabela do filtro do pedido de gasolina. Efeito por célula em aberto. Linha de índice 8. | INDÍCIO |
| `MAPPA_FILTRO_BENZINA_L9` | 0x0071 / 9 | padrao | — | identidade no catálogo; escala física — | [80,87,94,103,98,98,98,98,98,98,98,98] | — | 12 / 80–103 | Tabela do filtro do pedido de gasolina. Efeito por célula em aberto. Linha de índice 9. | INDÍCIO |
| `MAPPA_FILTRO_BENZINA_L10` | 0x0071 / 10 | padrao | — | identidade no catálogo; escala física — | [85,92,99,107,103,103,103,103,103,103,103,103] | — | 12 / 85–107 | Tabela do filtro do pedido de gasolina. Efeito por célula em aberto. Linha de índice 10. | INDÍCIO |
| `MAPPA_FILTRO_BENZINA_L11` | 0x0071 / 11 | padrao | — | identidade no catálogo; escala física — | [90,97,103,110,106,106,106,106,106,106,106,106] | — | 12 / 90–110 | Tabela do filtro do pedido de gasolina. Efeito por célula em aberto. Linha de índice 11. | INDÍCIO |
| `MAP_FILTRO_BENZINA` | 0x0072 | padrao | — | identidade no catálogo; escala física — | [450,500,550,600,650,700,750,800,850,900,950,1000] | — | 12 / 450–1000 | Eixo de pressão do filtro do pedido de gasolina. | INDÍCIO |
| `TEMPI_K_OPENLOOP` | 0x007F | padrao | — | identidade no catálogo; escala física — | [11719,11719,11719,11719,11719,11719,11719,11719,11719,11719,11719,11719] | — | 12 / 11719–11719 | Referências de tempo associadas à correção K em malha aberta. | INDÍCIO |
| `K_MAPPA_NEUTRO` ⚠ | 0x00BC | padrao | — | identidade no catálogo; escala física — | [85] | — | 1 / 85–85 | Parâmetro chamado K neutro no original. Relação com a grade ativa em aberto. Bruto 85. Equivalência ao ponto neutro da grade em aberto. | ABERTO |
| `K_FACTOR_PARAM` | 0x00C6 | padrao | — | identidade no catálogo; escala física — | [586,58,1172,85] | — | 4 / 58–1172 | Vetor de parâmetros do fator K. Função por elemento em aberto. | INDÍCIO |

## Emulação do ar-condicionado

| Nome | Endereço / índice | Família do original | Unidade | Escala | Bruto | Valor interpretado | n / mínimo–máximo bruto | O que significa | Prova |
|---|---|---|---|---|---|---|---|---|---|
| `SP_EN_STRATEGIA_EMU_SENS_PRESS_CLIMA` | 0x017B | padrao | bit | bruto[0] & 0x04 | [0] | false | 1 / 0–0 | Habilitação da emulação do sensor de pressão do ar-condicionado. | INDÍCIO |
| `SP_SogliaAriaCondizionataON` | 0x017C / 9 | padrao | — | identidade no catálogo; escala física — | [0] | — | 1 / 0–0 | Limiar para reconhecer ar-condicionado ligado. | INDÍCIO |
| `SP_SogliaDisinnescoGiri` | 0x017C / 3 | padrao | — | identidade no catálogo; escala física — | [500] | — | 1 / 500–500 | Rotação de saída da estratégia. | INDÍCIO |
| `SP_SogliaDisinnescoMAP` | 0x017C / 5 | padrao | — | identidade no catálogo; escala física — | [100] | — | 1 / 100–100 | Pressão de saída da estratégia. | INDÍCIO |
| `SP_SogliaDisinnescoTInj` | 0x017C / 4 | padrao | — | identidade no catálogo; escala física — | [2000] | — | 1 / 2000–2000 | Tempo de injeção de saída da estratégia. | INDÍCIO |
| `SP_SogliaInnescoMAP` | 0x017C / 2 | padrao | — | identidade no catálogo; escala física — | [100] | — | 1 / 100–100 | Pressão de entrada na estratégia. | INDÍCIO |
| `SP_SogliaInnescoTInj` | 0x017C / 1 | padrao | — | identidade no catálogo; escala física — | [2000] | — | 1 / 2000–2000 | Tempo de injeção de entrada na estratégia. | INDÍCIO |
| `SP_SogliaMAPperEmulazioneContinuativa` | 0x017C / 8 | padrao | — | identidade no catálogo; escala física — | [100] | — | 1 / 100–100 | Pressão para emulação contínua. | INDÍCIO |
| `SP_TempoInterventoEmulazione` | 0x017C / 6 | padrao | — | identidade no catálogo; escala física — | [1] | — | 1 / 1–1 | Tempo de intervenção da emulação. | INDÍCIO |
| `SP_ValoreDiEmulazioneSensPress` | 0x017C / 7 | padrao | — | identidade no catálogo; escala física — | [0] | — | 1 / 0–0 | Valor para emular o sensor de pressão. | INDÍCIO |
| `SP_SogliaDisinnescoGiri_CO` | 0x017D / 3 | padrao | — | identidade no catálogo; escala física — | [500] | — | 1 / 500–500 | Rotação de saída da estratégia. Variante CO do catálogo. | INDÍCIO |
| `SP_SogliaDisinnescoMAP_CO` | 0x017D / 5 | padrao | — | identidade no catálogo; escala física — | [100] | — | 1 / 100–100 | Pressão de saída da estratégia. Variante CO do catálogo. | INDÍCIO |
| `SP_SogliaDisinnescoTInj_CO` | 0x017D / 4 | padrao | — | identidade no catálogo; escala física — | [2000] | — | 1 / 2000–2000 | Tempo de injeção de saída da estratégia. Variante CO do catálogo. | INDÍCIO |
| `SP_SogliaInnescoMAP_CO` | 0x017D / 2 | padrao | — | identidade no catálogo; escala física — | [100] | — | 1 / 100–100 | Pressão de entrada na estratégia. Variante CO do catálogo. | INDÍCIO |
| `SP_SogliaInnescoTInj_CO` | 0x017D / 1 | padrao | — | identidade no catálogo; escala física — | [2000] | — | 1 / 2000–2000 | Tempo de injeção de entrada na estratégia. Variante CO do catálogo. | INDÍCIO |
| `SP_SogliaMAPperEmulazioneContinuativa_CO` | 0x017D / 7 | padrao | — | identidade no catálogo; escala física — | [100] | — | 1 / 100–100 | Pressão para emulação contínua. Variante CO do catálogo. | INDÍCIO |
| `SP_TempoInterventoEmulazione_CO` | 0x017D / 6 | padrao | — | identidade no catálogo; escala física — | [1] | — | 1 / 1–1 | Tempo de intervenção da emulação. Variante CO do catálogo. | INDÍCIO |
