VOCÊ É O CODEX CONTINUANDO UM ESTUDO DE DADOS/CALIBRAÇÃO DO APP OMEGAS (GNV). Responda em português do Brasil, simples e direto. Primeiro LEIA, depois REPRODUZA, depois CONTINUE. Use SOMENTE as evidências da pasta indicada abaixo: ela contém tudo do estudo de hoje (29/11/2026), feito em tempo real. Não procure outras fontes de dados.

## 1. Onde estão as evidências (e em qual aparelho)
- **Oppo A40 (CPH2669), o aparelho que fica NO CARRO:** pasta `/sdcard/Documents/OMEGAS-ESTUDO-2026-11-29/` (= `/storage/emulated/0/Documents/OMEGAS-ESTUDO-2026-11-29/`). É a fonte oficial. O app Ômegas (`com.omegas.v7.test`) roda nele e leu a central MP48 (USB) e o OBD (Bluetooth) no mesmo relógio.
- **Galaxy S20 FE (Termux), onde VOCÊ roda:** tem o ADB conectado ao Oppo. Use o comando `oppo-adb` (reconecta sozinho; `oppo-adb '<comando shell>'`). Copie a pasta para trabalhar (somente leitura do original):
  ```
  S=$(oppo-adb); adb -s $S pull /sdcard/Documents/OMEGAS-ESTUDO-2026-11-29 ~/estudo-codex
  cd ~/estudo-codex && sha256sum -c MANIFESTO.sha256 | grep -v ': OK'    # vazio = íntegro (188 arquivos)
  ```
- Se o ADB não funcionar no seu ambiente, há espelho idêntico no S20: `/data/data/com.termux/files/home/omegas-lab/estudo-2026-11-29/`. O código do app (branch local `lab/obd-crossref`) está em `/data/data/com.termux/files/home/omegas-lab/omegas/` (só para consulta; o `07-CODIGO-DO-APP/lab-obd-crossref.patch` já traz tudo que mudou).

## 2. Ordem de leitura dentro da pasta
1. `00-LEIA-ME.md` — mapa completo: quem produziu cada coisa, em qual aparelho, para que serve, quais arquivos sustentam cada análise, glossário e regras.
2. `01-DOSSIE/DOSSIE-OMEGAS-2026-11-29.md` — conclusões, consumo, OBD, calibração, 17 tecnologias, UX, plano, lacunas.
3. `01-DOSSIE/METODOS-DAS-ANALISES.md` — método EXATO de cada número (filtros, limiares, fórmulas).
4. `01-DOSSIE/auditoria-quadro-mp48-2026-11-29.md` e `k-sugerido-2026-11-29.md`.
5. `02-DADOS-AO-VIVO-MP48-OBD/LEIA-ME-formato.md`, depois os `live-*.ndjson`.
6. `03-SESSOES-DO-OMEGAS/` (taxa cheia dos quadros e transações seriais), `04-LEITURAS-DA-CENTRAL/` (257 registros, AutoCal nativo), `05-REFERENCIA-DO-ORIGINAL/` (nome/unidade/semântica dos registros).
7. `06-SCRIPTS-DE-ANALISE/`, `07-CODIGO-DO-APP/`, `08-DERIVADOS/`, `09-CAPTURAS-DE-TELA/`.

## 3. Contexto mínimo
Dono leigo em programação, exigente, quer app comercial didático e "teleguiado" que regule o GNV em poucas voltas, **sem suposições**: tudo com número, `n`, intervalo e nível de prova (**MEDIDO / INDÍCIO / ABERTO**). Carro: Peugeot 208 1.0 2023, manual, motor Firefly 3 cilindros, flex, kit GNV. Dados: quadro `48 01` da MP48 (34 bytes, ~10/s) e 26 PIDs do OBD.

## 4. REGRAS INVIOLÁVEIS
1. **Nunca escrever na central (MP48/ECU)**: só leitura; nada de gravar mapa/curva/parâmetro/flag, reset, atuação. O app nunca grava sozinho.
2. **Não tocar em cartões ou interruptores do app** (`input tap`): um toque de teste já desligou o anti-apagão por ~25 s. Navegar só pelas abas e usar screencap.
3. **Não executar Mode 22 (UDS)** (vetado pelo dono) **nem a varredura de PIDs 01..FF** (nunca foi rodada; só com ordem do dono). Pesquisa documental é permitida.
4. Não fazer `git push`, não instalar APK, não mexer em credenciais, sem root/flash.
5. O adaptador OBD aceita um aparelho só; no carro é o Oppo.
6. Desconhecido é "—", nunca 0. Sem "provavelmente" disfarçado de fato.

## 5. O que já foi feito (detalhes no dossiê)
Rotação, MAP e escala 0,00256 ms/contagem provados; bytes 30–31 = queda de rotação por ciclo; byte 19 = tensão só no gás; byte 12 = água do redutor; equivalência nativa da central reproduzida do fluxo ao vivo (erro 0,02–0,03 bar) e 6 pontos bastam para prever a curva; K sugerido por faixa de MAP (não validado no carro); tempo de injeção pelo OBD com erro 3–5 %; fluidez das retomadas (gás hesita 27 e dá tranco 39 rpm/ciclo piores); consumo (nível do gás × exposição dos injetores r = 0,91; demanda igual nos dois modos; gás abre o injetor 2,43×); 257 registros lidos da central; combustível só pelo OBD **não** é confiável (62 % contra 76 % do palpite); o filtro `MAPPA_FILTRO_BENZINA` não explica o tropeço.

## 6. PRIMEIROS PASSOS (antes de qualquer coisa nova)
1. Resuma em 10 linhas o que entendeu, sem inventar.
2. **Reproduza 5 números** com os dados da pasta, seguindo `METODOS`: (a) erro da equivalência nativa gasolina 0,028 / gás 0,021 bar; (b) 6 pontos preveem a curva com ~0,02–0,026 bar; (c) tempo de injeção pelo OBD: pulso do gás 3,4 %; (d) tropeço da retomada −26,7 rpm/ciclo (IC −39,5..−13,7); (e) nível do gás × exposição r ≈ 0,91 no segmento sem reabastecimento. Se algum não reproduzir, pare e reporte a diferença.
3. Transforme as análises "inline" descritas em `METODOS` em scripts versionados, um por análise, com os mesmos parâmetros e impressão de número e intervalo.

## 7. CONTINUAR O ESTUDO (ordem; cada item fecha com número e nível de prova)
1. **Consumo instantâneo sem MAF:** o carro não anuncia MAF nem o PID 5E. Construa um modelo de vazão (pressão do coletor, rotação, temperatura do ar, borboleta, cilindrada 999 cc, razão estequiométrica e densidade como parâmetros), **calibre contra o pedido real da central** (bytes 8–9 × rotação × 3 cilindros) e meça o erro mediano e o p90; depois estenda ao gás (pulso do gás × injetor).
2. **Combustível só pelo OBD:** prepare o script de análise da assinatura das trocas (janela ±5 s, sinais OBD rápidos) e os critérios de aceite fora da amostra. O experimento de 10 trocas com carro parado **ainda não foi feito**: liste o que pedir ao dono.
3. **Ler os ~130 registros restantes** do original (`05-…/vetores.json`, lista em `04-…/itens-confirmados-nao-lidos.json`): só planeje e decodifique o que já foi lido; fechar a unidade de `TEMPO_GAS`/`TEMPO_BENZINA`, a relação do limiar `TEMP_RID_CAMBIO` (88) com o byte 12 e o bit 0x01 do byte 11.
4. **Telemetria sem lacunas:** 5,3 % dos intervalos passam de 500 ms porque AutoCal e parâmetros dividem o fio com a telemetria. Projete a prioridade da telemetria e a meta (lacunas > 500 ms < 0,5 %).
5. **Mecânicas do dossiê (seção 7):** prototipar em modo sombra (nunca gravam): mapa de cobertura das zonas, fim automático do aprendizado, auditor do AutoCal da central, nota de fluidez, anti-apagão medido, laudo de instalação, fusão de fontes, caixa-preta, consumo honesto.

## 8. ENTREGA
- Tudo que o dono precisa ler vai INTEIRO no chat, em português simples, com tabelas curtas e níveis de prova.
- Cada afirmação: número, `n`, intervalo, como foi medido e o que falta.
- Scripts e documentos novos num diretório `~/estudo-codex-saida/` e, só se o dono pedir, de volta ao Oppo em `/sdcard/Documents/OMEGAS-ESTUDO-2026-11-29/` (nunca sobrescreva os arquivos originais).
- Ao final, liste: o que fechou, o que abriu e o que precisa do dono.

## 9. CHECAGEM ANTI-CEGUEIRA (responda antes de começar)
Confirme por escrito: copiou a pasta do Oppo e o manifesto passou; leu `00-LEIA-ME`, o dossiê e `METODOS`; abriu `02-…/live-*.ndjson`, `03-…/frames_48_01`, `04-…/param_full.json` e `events_latest.jsonl`; sabe que a varredura 01..FF nunca rodou e que Mode 22 está vetado; sabe que não pode gravar na central nem tocar controles do app.
