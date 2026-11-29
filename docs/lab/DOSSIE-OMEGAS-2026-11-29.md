# Dossiê OMEGAS — estudo de 2026-11-29 (carro: Peugeot 208 1.0 Firefly 2023, manual, GNV)

Fontes cruzadas: USB cru da MP48 (quadro `48 01` de 34 bytes, registros da central, AutoCal nativo) × OBD (26 PIDs, ELM327 Bluetooth) no mesmo relógio, ~160 min de motor ligado e ~85 mil quadros a taxa cheia, mais o inventário do original (ProgBase) e a auditoria estática do app. Regra de leitura: **MEDIDO** = número observado; **INDÍCIO** = coerente mas não fechado; **ABERTO** = não sabemos. Nada foi gravado na central por nenhuma análise (um toque de teste meu desligou o anti-apagão por ~25 s e foi desfeito; regra nova: só tocar nas abas).

## 1. Resumo executivo
1. O Ômegas decodifica certo o essencial (rotação, MAP, tempos de injeção), mas ignora ou rotula errado partes do que vem no USB: ΔRPM por ciclo (bytes 30–31), tensão que só existe no gás (byte 19), água que é do redutor (byte 12), 163 registros da central que o original lê e o app não.
2. A equivalência original da central (curvas de pressão × tempo de injeção, uma por combustível) é reproduzida só com o fluxo ao vivo, erro 0,02–0,03 bar, e **6 pontos bem espalhados bastam para prever a curva inteira** (erro 0,02–0,026 bar).
3. Tempo de injeção pelo OBD (rotação + MAP): erro típico 3–5 %, 9 em 10 casos abaixo de 10–22 %.
4. Descobrir gás × gasolina **só pelo OBD: hoje não é confiável** (fora da amostra o acerto iguala o palpite). A MP48 é a verdade; o OBD só continua a conta quando ela sai.
5. Consumo: o nível do gás acompanha a exposição dos injetores (r = 0,91 em 137 min) e satura perto do vazio; a central pede o mesmo combustível por minuto nos dois modos e o gás abre os injetores 2,43× mais.
6. O app fica cego 5,3 % do tempo (AutoCal e parâmetros dividem o fio com a telemetria): primeira correção a fazer.
7. Mecânicas propostas (seção 7) transformam "rodar horas" em "rodar até cobrir ~6 zonas", com nota de confiança em cada resultado.

## 2. Fatos medidos (o que já é verdade)
| Tema | Fato | Prova |
|---|---|---|
| Rotação | bytes 0–1 = OBD 010C | r 0,996; −0,1 rpm; 12 mil leituras |
| MAP | bytes 17–18; bytes 2–3 = o mesmo MAP cru de 16 bits | r 1,0000 entre eles; −2 kPa contra OBD |
| Tempo de injeção | escala 0,00256 ms/contagem | os eixos do Mapa K lidos da central (781…7031) × 0,00256 = 2…18 ms |
| Queda de rotação | bytes 30–31 = Δrpm por ciclo (2 voltas), com sinal | inclinação 122 ms <1100 rpm e 61 ms >1800 rpm = 120/rpm; é o ΔRPM do rodapé do original (offset 0x1E) |
| Tensão | byte 19 ÷ 16, **só no gás** (zero na gasolina) | 31,5 % dos quadros com motor ligado = 0 em rajadas de minutos, sempre estado 0x80/0xA0 |
| "Água" | é o sensor do **redutor** (original: `TEMP_RID_CAMBIO`, "sensor na tubulação de aquecimento do redutor"), não a água do motor | OBD (ECT) ficou 77–82 °C; byte 12 variou 47–72 °C; r 0,04 |
| Estado (byte 11) | bit 0x10 = gás, 0x04 = corte, 0x08 = transição; 0x91/0x95 existem e o app chama "desconhecido" | corte confirma no OBD (carga 2 %, avanço 0°, estado de malha aberta) |
| Troca de combustível | só mudam bytes 11, 19, 6–7, 24–25 | 4 trocas limpas |
| Pulso do gás | na gasolina os bytes 6–7 e 24–25 são sempre zero | 17 mil quadros |
| Sincronismo OBD×MP48 | 0 ms de defasagem (melhor deslocamento) | erro 5 rpm / 1,1 kPa |
| Leitura OBD | MAP e rotação a cada 0,42 s; demais a 1,7 s; 2 PIDs por consulta (a ECU só devolve o 1º quadro CAN) | medido |
| Registros da central | 257 itens lidos, todos válidos (o app lia 76); 163 confirmados no original estavam sem leitura | lista em `docs/lab/itens-confirmados-nao-lidos.json` |
| Carro | 3 cilindros (sequência 0,1,2), cilindrada 1000 correta, injetores: tempo morto 2,0 ms (fecha) e 2,5 ms (abre) | leitura da central |
| Anti-apagão atual | [1000, 90, 1500 ms, 2, 30]; fábrica [1600, 100, 1500, 2, 20] | param. 0x133 |
| Telemetria | 10,7 quadros/s em média (até ~18 Hz); 5,3 % dos intervalos > 500 ms | 84 mil quadros, 132 min |

## 3. P&D de consumo
**3.1 O que existe.** (a) Nível do gás: byte 13, invertido (255 = vazio), sensor em degraus; a central tem a tabela de LEDs [10, 37, 62, 90 %] e referências [39, 93, 143, 219]. (b) O original tem aba Consumômetro (litros do tanque, tamanho do injetor): a central sabe calcular consumo. (c) O app já acumula "minutos de injetor aberto" (rpm/120, só GNV, buracos ≤ 2 s) e tem, na branch de consumo, um calibrador por abastecimentos (3 ciclos: 2 treinam, 1 valida; erro-limite 5 %; se falhar mostra DIVERGENCIA_MEDIDA e não mostra m³).

**3.2 Medido hoje.**
- Em 137 min sem abastecer o nível foi de 177 a 254; **acompanha a exposição acumulada (r = 0,91)**; fica parado quando o carro está na gasolina; sobe ~0,093 contagem por segundo de injetor aberto na faixa média e **satura em 252–254** (zona de reserva). Reabastecimento = queda ≥ 40 contagens (visto: 254 → 73).
- Exposição do gás: **117 s de injetor aberto por km**; a central **pedia** 48 s/km de gasolina nesses mesmos trechos (razão tempo gás/pedido = **2,43**).
- A **demanda** é a mesma nos dois modos: 13,0 s/min de pedido no gás e 13,8 s/min na gasolina (+6 %).
- Gasolina "gasta" no gás: só aparece na transição (10,7 s de injetor em 1,8 min, ~0,4 % da exposição do gás); a central ainda tem parâmetros de "tiros" de gasolina (`TEMPO_CICCHETTO` 75, `TEMPI_EXTRAINIETTATE`) cujo efeito real ainda não foi medido.
- OBD 2F (nível do tanque de gasolina) oscila 8–46 % (líquido balança): **inutilizável** em trechos curtos.

**3.3 O que ainda não sabemos.** m³ reais (precisa de 3 abastecimentos com volume anotado), vazão do injetor, quanto o liquido real sobe por km de gás, efeito dos "tiros" de gasolina, unidade de `TEMPO_GAS`/`TEMPO_BENZINA` (3031/548: 85 % do tempo no gás).

**3.4 Mecânica proposta — "Consumo honesto".** (1) Nunca mostrar número que não seja validado; mostrar faixa (ex.: "~11–14 km por m³") e o selo de confiança. (2) Autonomia = nível + exposição, em km, com saturação ("reserva") em vez de falsa precisão. (3) Calibração em 3 abastecimentos, **com um toque de "abasteci X m³"** (ou foto do cupom); após o 3º, o app mostra erro do último ciclo. (4) Relação gás/gasolina por km como "economia", comparando exposição equivalente e preço do m³/litro informado pelo usuário. (5) Contar quantos "tiros" de gasolina por 100 km e mostrar "gasolina usada no gás" (meta: ≈ 0). (6) Alertas: nível em reserva, abastecimento detectado, consumo fora do padrão (vazamento/injetor).
**Experimentos que fecham tudo:** 3 abastecimentos completos com volume registrado; 1 trecho parado com gasolina e 1 com gás para medir o consumo de marcha lenta.

## 4. Descobrir o combustível só com o OBD
**Resultado (honesto):** não. Com 31 mil amostras e 27 blocos de 5 min, validando em blocos não vistos: STFT sozinho AUC 0,75 (inverso 0,252), mas em janelas de 15 s o acerto fora da amostra é 62 % contra 76 % do palpite "sempre gás"; resíduo do MAP (quanto o MAP real difere do previsto pela gasolina para o mesmo rpm/borboleta) AUC 0,64; avanço 0,49; carga 0,57; sonda de O₂ 0,62; "carga × rpm" (proxy de consumo) 0,48. O Firefly não anuncia MAF nem consumo instantâneo (5E), e a "carga" da central é calculada do ar, que não muda com o combustível.
**Por que:** a central original não "enxerga" o gás como combustível; o que o gás muda é mistura, e a mistura é compensada pelas correções (que variam com o líquido).
**Caminhos reais (em ordem):**
1. **Assinatura da troca:** com a MP48 ligada, rodar 10 trocas seguidas com o carro parado (3 min). Vemos se a ECU reage de forma única (degrau de correção, avanço, O₂) nos 5 s ao redor. Hoje há só 4 trocas limpas.
2. **Mode 22 (UDS): somente pesquisa documental, NÃO executar** (decisão do dono, 2026-11-29: leitura reduz mas não elimina o risco: carga no barramento, códigos de falha de comunicação, gateway de segurança). Teste futuro só com autorização, lista curta de identificadores conhecidos, carro parado e parada no primeiro erro.
3. **Memória de estado:** usar a MP48 como verdade enquanto conectada e deixar o OBD apenas segurar o último estado até um evento de troca (queda de MAP, corte, partida).
4. **Modo por dica do usuário:** um toque "estou no gás" quando não houver MP48. Simples, honesto e suficiente.

## 5. Tempo de injeção pelo OBD (sensor virtual)
Tabela MAP (40 mbar) × rotação (150 rpm), mediana por célula, só regime estável; entradas = rotação e MAP **do OBD**; treino em outros blocos de 5 min.
| Alvo | Erro mediano | 9 em 10 abaixo de |
|---|---|---|
| Pulso do gás (GNV) | 3,4 % | 10,2 % |
| Pulso pedido pela central (GNV) | 3,7 % | 11,2 % |
| Pulso pedido pela central (gasolina) | 4,9 % | 21,7 % |
Uso: continuar o gráfico do AutoCal e o consumo quando a MP48 sai; sinalizar "estimado". Limite: transitórios e gasolina (poucos dados).

## 6. Ciência da calibração
**6.1 A equivalência original.** Registros da central: `PETR_INJ_TBP` (30 pontos de 0,5 a 22 ms), `PETR_MNFLD_PRESS_RV` e `GAS_MNFLD_PRESS_RV` (pressão obtida em cada ponto, por combustível), `MUL_ACT` (K 1,40–1,52), buffers de aquisição (10 amostras × 16 zonas). A diferença média gás − gasolina é +0,020 bar nas duas medidas.
**6.2 Previsão da curva.** Com N pontos espalhados, polinômio de grau 3: N = 5–6 → erro médio 0,02–0,026 bar (máx 0,05); extrapolar a partir de cargas baixas falha (até 0,5 bar). Regra: **cobrir baixa, média e alta**; as outras zonas saem por suavização.
**6.3 Correção do K pela equivalência (tempo de injeção × MAP).** Mesmo ar → a central pede tempo diferente em cada combustível; razão q = gás/gasolina por faixa de MAP. No carro: marcha lenta (MAP 0,35) o gás pede ~18 % menos que a gasolina (confiança ALTA); 0,55–0,65: 6–11 %; 0,75–0,90: ≤ 3 %. Reproduz em duas metades dos dados (3,2 pontos de diferença). **Não validado no carro** (precisa aplicar e medir de novo). Nota: a correção de longo prazo aprendida no gás entra nos dois combustíveis e ainda não foi isolada.
**6.4 Fluidez.** 432 retomadas (232 gás, 200 gasolina), comparação em situações iguais: no gás o motor **hesita 27 rpm/ciclo mais** (IC95 14–40) e **dá tranco 39 rpm/ciclo maior** (13–64); tempo até o pico e ganho de rotação iguais. Hipótese testada e **descartada**: o filtro `MAPPA_FILTRO_BENZINA` (12×12, valores 41–110) atrasando o gás — o pulso do gás segue o pedido em < 25 ms. Causa provável física (enchimento/pressão); ABERTO.
**6.5 Anti-apagão.** Os números 2, 4 e 5 estão em **rpm por ciclo**, mesma unidade do sinal ao vivo. Quedas ≤ −100 em 1,5 % dos quadros. Efeito de cada número na central: ABERTO (só se mede mexendo, com ordem do dono).

## 7. Tecnologias e mecânicas (catálogo)
Legenda: ganho A/M/B · esforço B/M/A · evidência.
| # | Tecnologia | O que o usuário vê | Como funciona | Evidência | Ganho/Esforço |
|---|---|---|---|---|---|
| 1 | **Prioridade da telemetria** | nada (some o "piscar") | agenda AutoCal/parâmetros nas folgas; leitura só quando algo muda | 5,3 % de lacunas | A/B |
| 2 | **Mapa de cobertura** | tela das zonas × combustível com contagem e uma frase ("falta carga média no gás") | usa todos os quadros, não só as 10 amostras da central | 6.1/6.2 | A/M |
| 3 | **Fim automático** | "Pronto: você cobriu as zonas-chave" | para quando as 6 zonas-chave têm dados nos dois combustíveis | 6.2 | A/M |
| 4 | **Auditor do AutoCal da central** | alerta "a curva dela e a sua divergem nesta zona" | compara curva nativa × ao vivo | erro 0,02–0,03 bar | A/B |
| 5 | **Nota de fluidez** | nota por retomada e mapa de onde acontece | tropeço/tranco por célula | 6.4 | A/M |
| 6 | **Anti-apagão medido** | queda ao vivo, pior queda, "acionamentos à toa por hora" por valor | contagem de quase-apagões × limiares | 6.5 | M/M |
| 7 | **Laudo de instalação** | PDF de 1 página: eixos, injetores, tempos mortos, coerência | lê os 257 itens e confere regras | seção 2 | A/B |
| 8 | **Fusão de fontes** | tensão sempre presente; aviso quando MP48 e OBD divergem | OBD cobre onde MP48 zera | byte 19 | M/B |
| 9 | **Caixa-preta** | "gravei o que aconteceu antes e depois do apagão" | anel de 60 s com MP48+OBD, salva em eventos | — | A/M |
| 10 | **Consumo honesto** | autonomia, km/m³, "gasolina usada no gás" com selo de confiança | seção 3.4 | 3.2 | A/M |
| 11 | **Sensor virtual de injeção** | gráfico continua sem MP48 (selo "estimado") | tabela MAP×rpm | seção 5 | M/B |
| 12 | **Assistente teleguiado** | 4 passos guiados; sem termos técnicos | máquina de estados: gás → gasolina → sugestão → aplicar | todos | A/A |
| 13 | **Conhecimento por motor** | primeira volta já com curva inicial do Firefly | perfis agregados e anônimos por família de motor | 6.1 | A/A |
| 14 | **Aprender das sessões gravadas** | o app já nasce sabendo o histórico | reprocessa `frames_48_01` das sessões | 84 mil quadros | M/B |
| 15 | **Selos de confiança** | ALTA/MÉDIA/BAIXA/"sem diferença" em tudo que sugere | split-half + intervalo de confiança | 6.3 | A/B |
| 16 | **Modo "estou no gás" por toque** | um botão quando não há MP48 | estado manual com memória | seção 4 | M/B |
| 17 | **Pesquisa Mode 22 (documental)** | (laboratório) | só estudo de listas públicas; nenhum pedido ao carro | seção 4 | A/M |
O Gemini fica **só no laboratório** (análise e hipóteses para estudo), fora do produto.

## 8. Didática, UX e interface
**Princípios (do dono):** um toque = ação feita; nada por tempo; zero jargão; tudo em tempo real; o app **só sugere, nunca grava sozinho**; desconhecido é "—", nunca 0.
**Jornada do leigo (assistente teleguiado):** 1) "Dirija normal no gás" (barra de cobertura); 2) "Agora uma volta na gasolina"; 3) "Veja o que o app sugere" (variação por faixa em palavras: "marcha lenta: gás ~18 % mais rico"); 4) "Aplicar" por faixa, com Desfazer e confirmação do resultado; 5) "Pronto". Cada passo diz **o que fazer, por que e quanto falta**.
**Selos de confiança** em todo número sugerido; abaixo de ALTA aparece "dados insuficientes: continue dirigindo".
**Copy a corrigir (semântica):** "Água" → "Água do redutor"; "Tensão" → "Tensão (só no gás)" ou fonte OBD; "Queda de rotação" → unidade rpm/ciclo; "Estado desconhecido" → ler bits; "Curva pronta" → "Curva sugerida (não gravada)"; "apagou" → "queda forte" quando ambíguo; "MAP/RPM/AGORA/Petrol Inj." → "pressão da admissão/rotação/neste instante/injeção da gasolina". "Segura o motor no gás" deve explicar o que a evidência prova.
**Interface multi-resolução (princípios, não remendo):** o layout canônico é 1280×720; os pontos testados vão até 800×480. Em celular em paisagem a altura útil é 360–430: usar densidade proporcional (já aplicada: fator mínimo 0,72, contêiner raiz compensado) e **níveis de conteúdo**: nível 1 (título + estado), nível 2 (+ explicação), nível 3 (+ detalhes); a tela escolhe o nível pela altura. Alvos de toque ≥ 44 px físicos; sem rolagem nas telas principais; teste automático de recorte em 360×800 e 800×360.
**Modos:** leigo (padrão), mecânico (dados e eixos), instalador (laudo e leituras da central).

## 9. Arquitetura de dados
- **Relógio único** (elapsedRealtimeNanos) para MP48, OBD e eventos; OBD carimbado no meio da consulta (± 70 ms).
- **MP48 = verdade; OBD = continuidade e validação cruzada.** Fusão por sinal com tabela de validade por estado de combustível.
- **Prioridade do fio:** telemetria > leitura AutoCal > parâmetros (só em evento ou na conexão).
- **Perfil da central** montado dos registros (eixos, escalas, injetores, 3 cilindros) em vez de constantes.
- **Sessão:** manter `frames_48_01` a taxa cheia + OBD no mesmo arquivo; exportação em um toque abrindo o resumo; privacidade (espelho em Download/Omegas é público hoje: corrigir).
- **Aparelhos:** mesma versão no Oppo (no carro) e no S20; OBD só liga onde existe `lab/obd.enabled`.

## 10. Regras de segurança do estudo
Leitura somente; nenhuma escrita sem ordem do dono; toques de automação só nas abas; adaptador OBD com um único dono; a ECU nunca é "forçada". Itens fora do escopo: root, flash, reset, alteração de mapas por conta própria.

## 11. Como cada coisa será provada
Validação fora da amostra (blocos inteiros de 5 min), duas metades independentes, intervalos de confiança por reamostragem, comparação com a curva nativa da central, testes automáticos com carro sintético, e critérios de aceite por tecnologia (ex.: lacunas < 0,5 %; erro da curva < 0,03 bar com 6 zonas; nota de fluidez estável entre metades; consumo com erro ≤ 5 % no 3º ciclo).

## 12. Plano em ondas
**Onda 1 (base):** 1, 4, 7, 8, 14, 15.  **Onda 2 (calibração):** 2, 3, 5, 6, 9.  **Onda 3 (valor comercial):** 10, 11, 12, 16.  **P&D contínuo:** 17 (Mode 22), 13.
**Preciso de você (experimentos curtos, cada um fecha uma lacuna):** (a) 10 trocas gás↔gasolina com o carro parado em marcha lenta; (b) uma partida a frio com a MP48 ligada (água do redutor); (c) 3 abastecimentos completos de GNV com o volume anotado; (d) autorização para a varredura Mode 22 de leitura com o carro parado.

## 13. Lacunas abertas
Bit 0x01 do byte 11; byte 10; bytes sempre zero (4–5, 20–23, 26–27, 32–33); relação do limiar `TEMP_RID_CAMBIO` (88) com o byte 12 (as duas trocas observadas ocorreram com byte 12 = 61–62); unidade de `TEMPO_GAS`; causa física do tropeço; efeito dos números extras do anti-apagão; assinatura da troca no OBD; m³ reais; efeito dos "tiros" de gasolina; matrizes de avanço e diagnóstico dos injetores (≈130 registros ainda sem leitura).

## 14. Estado do código (branch local `lab/obd-crossref`, nada no GitHub)
Leitor OBD só leitura (26 PIDs, 2 por consulta, watchdog de 4 s, vigia de adaptador); gravação cruzada no mesmo relógio; painel OBD/MP48 (ΔRPM/ΔMAP); decodificação dos bytes 30–31 e exportação da tensão ÷ 16; indicador ao vivo da queda no anti-apagão; cinco números do anti-apagão visíveis com unidade rpm/ciclo; 257 registros lidos; densidade adaptativa para celular; build e instalação locais em ~1 min; conexão ao Oppo por ADB clássico com reconexão automática.
