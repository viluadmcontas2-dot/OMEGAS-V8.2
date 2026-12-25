# Pesquisa fora do GitHub (Sofia)

Base lida: `2b9ff56`. Links abertos em 2026-12-25. Nenhum código foi usado, então não há licença a registrar.
Caminhos curtos: `ui/` = `app/src/main/assets/ui/`, `kt/` = `app/src/main/java/com/omegas/prohub/`.

## Recomendações (ordem de impacto)

### 1. Tirar "Recomeçar tudo" da tela — ADOTAR (segurança)
- **Problema:** `ui/screens/autocal-cockpit.js:775` mostra `RESET_ALL`. Um toque executa (`:1164-1166`). Sem cópia (`kt/autocal/AutoCalNativeActionManager.kt:236`, `automaticBackup=false`) e sem Desfazer. `AGENTS.md` e `docs/REGRAS-DO-DONO.md:16`: "não é exposto".
- **Fontes:** [NN/g](https://www.nngroup.com/articles/confirmation-dialog/): "consider a confirmation dialog before actions that cannot be undone". [WCAG 2.2, 3.3.4](https://www.w3.org/TR/WCAG22/): apagar dados guardados deve ser reversível, conferido ou confirmado.
- **Prova no app:** Playwright 1280×720, AutoCal > Ações avançadas: botão visível. Não testei na central.
- **Custo:** pequeno (botão e testes que o exigem: `tests/ui/autocal-reacquisition-ux.test.cjs:34`, `autocal-cockpit.test.cjs:50`, `textos-leigo.test.cjs:91`). Mudar teste exige decisão do orquestrador.
- **Teste:** `[data-autocal-action="RESET_ALL"]` não existe no DOM.

### 2. "Reaprender GNV / gasolina": guardar cópia antes e não apagar no 1º toque — ADOTAR
- **Problema:** `autocal-cockpit.js:763-764`, um toque apaga o aprendizado. Não há Desfazer. `AutoCalNativeActionManager.kt:87,93`: "Nenhum backup automático é exigido". `AGENTS.md` pede cópia antes no reset do GNV.
- **Fontes:** as mesmas do item 1. NN/g também: "Do not use confirmation dialogs for routine actions" e, no perigoso, pedir um gesto diferente.
- **Proposta:** o mesmo botão vira "Toque de novo para apagar o que aprendeu" (sem janela, sem relógio). Muda a regra "1 toque" só onde não existe Desfazer: decisão do dono.
- **Custo:** pequeno. **Teste:** 1 toque = 0 quadros; 2º toque = 1 quadro, depois da cópia.

### 3. Dizer qual pressão faz voltar à gasolina — ADOTAR
- **Problema:** `ui/core/volta-gasolina.js:48` diz "Pressão do gás abaixo da qual…". O topo mostra duas: `PRESS. dif.` e `PRESS.` (`ui/index.html:64-65`). O leigo pode comparar com a errada ou com o relógio do cilindro.
- **Fontes:** [manual Landi OMEGAS 2.16.4](https://landi.pl/assets/files/OMEGAS/MANUALE_SW_2164C_gb1.pdf): pressão é "differential between the intake manifold and the gas". [Manual de instalação Landi](https://hybridsupply.de/wp-content/uploads/hsd_9459.pdf): redutor entrega "0.95 bar (95 kPa) more than the pressure in the intake manifolds" (**relativa ao coletor**).
- **Proposta:** "Compare com PRESS. dif. no topo (não é o relógio do cilindro)."
- **Os níveis 1,0 / 1,25 / 1,5 bar não se contradizem:** o mesmo manual de software aceita 0,4 a 2 bar e cita trabalho de 2 bar em GNV; a central do dono já foi lida com 1,25 (`docs/progbase/protocolo/volta-automatica-gasolina.md` §5). Nenhuma fonte diz que 1,0/1,5 são "o certo": mostrar como escolha, não como recomendação de fábrica.
- **Custo:** 1 frase. **Teste:** o cartão contém "PRESS. dif.".

### 4. Avisar "motor quente primeiro" antes de aprender ou gravar — ADOTAR
- **Problema:** não achei "aquec", "motor quente" ou "motor frio" em `ui/screens/autocal*.js`, `refino.js`, `map.js`, `curve.js`, `index.html`. Só a tela Ferramentas fala de temperatura de troca.
- **Fontes:** manual Landi 2.16.4, autocalibração: "Has the engine temperature reached 80-90 °C?". [Manual STAG-4 Q-Box, 2.6](https://www.stag.gr/sites/default/files/stag-4_q-box_-_manual_eng_ver.1.6.pdf): "After starting and warming up the engine, when Lambda sensor starts operating".
- **Limite:** essas fontes falam da autocalibração parada, não do aprendizado andando. Não afirmar que o app confere a temperatura.
- **Proposta:** "Regule com o motor já quente."
- **Custo:** 1 frase. **Teste:** AutoCal, Refino, Mapa K e Curva K contêm a frase.

### 5. Toque e letra pequenos — ADOTAR
- **Medido (Playwright, sem central):** Mapa K em 1280×720: células e rótulos de 21 px de altura. Mapa K 640×360: alvos de 30 px. Pontos da Curva K em 640×360: 20 px (há alternativa na lista "Escolher ponto"). Menor letra: 8–9 px (`ui/styles-refine.css:34`).
- **Fontes:** [WCAG 2.2](https://www.w3.org/TR/WCAG22/) 2.5.8: mínimo 24×24; [Google Android](https://support.google.com/accessibility/android/answer/7101858?hl=en): "at least 48x48dp"; [Android para carros](https://developers.google.com/cars/design/android-auto/design-system/sizing): 76×76dp; [texto em carro](https://developers.google.com/cars/design/design-foundations/visual-principles): 32dp principal, 24dp secundário. O plano do projeto já pede ≥ 44 px.
- **Proposta:** primeiro os botões de ação e as linhas do Mapa K; letra mínima 12 px. 76dp não cabe na grade: não copiar.
- **Custo:** médio (CSS). **Teste:** alvos visíveis ≥ 44 px (grade: ≥ 24) e texto ≥ 12 px em 640×360 e 1280×720.

### 6. Serviço pode falhar ao abrir no Android 14+ — ADAPTAR (conferir em aparelho)
- **Problema:** `kt/service/TelemetryForegroundService.kt:456` chama `startForeground` como `connectedDevice` **antes** de `usb.connect()` (`:465`). Sem Bluetooth concedido, falta o pré-requisito.
- **Fonte:** [tipos de serviço](https://developer.android.com/develop/background-work/services/fgs/service-types): connectedDevice exige uma permissão da lista, Bluetooth concedido, ou "Call UsbManager.requestPermission()".
- **Não verificado:** não rodei em Android 14/15. É leitura de código contra a regra.
- **Teste:** instalação limpa em API 34+, sem Bluetooth, abrir: aviso fixo aparece e o log não tem "Falha ao iniciar ForegroundService".

### 7. Não pedir "acesso a todos os arquivos" ao abrir — ADAPTAR
- **Problema:** `kt/MainActivity.kt:211,324` leva o leigo às configurações do sistema na abertura. O app já grava em `Download/Omegas` por MediaStore (`kt/diagnostico/ExternalSessionStorage.kt:636`).
- **Fonte:** [Android](https://developer.android.com/training/data-storage/manage-all-files): pedir "only when your app can't effectively make use of the more privacy-friendly APIs".
- **Custo:** pequeno: pedir só quando a pessoa tocar em exportar para a pasta `Omegas`. **Teste:** primeira abertura não lança a tela de permissão.

### 8. Uma linha sobre instalador e inspeção — ADAPTAR
- **Problema:** não achei no app aviso de que regular pelo celular não substitui o instalador.
- **Fonte:** [INMETRO, pergunta oficial](https://www.gov.br/inmetro/pt-br/acesso-a-informacao/perguntas-frequentes/avaliacao-da-conformidade/servico-de-instalacao-de-gnv-em-veiculos/qualquer-pessoa-pode-instalar-o-sistema-gnv): instalação só por registrado (Portaria 130/2022) e inspeção depois (Portaria 147/2022).
- **Limite:** a página fala de **instalação**, não proíbe nem libera regulagem. Só uma fonte aberta. Não escrever que a regulagem é proibida.
- **Proposta, no primeiro uso:** "Instalação e inspeção do GNV: oficina registrada no Inmetro."

### 9. Três textos com contraste baixo — ADOTAR
- **Medido em 640×360** (cálculo aproximado, fundo por cor sólida): "Curva K toda em 1,0" 3,5:1 (`autocal-cockpit.js:774`); "Atual" 4,4:1 em 10 px (Curva K); "Pedir análise ao Antigravity" 3,3:1 (`ui/screens/diagnostico.js:370`, o plano já manda tirar).
- **Fonte:** WCAG 2.2, 1.4.3: 4,5:1.
- **Teste:** o mesmo cálculo ≥ 4,5 nesses três.

### 10. O que já está bom — IGNORAR
- WebView com ponte: só carrega o que vem no app, bloqueia o resto (`kt/MainActivity.kt:427-477`). Atende o [guia de pontes nativas](https://developer.android.com/privacy-and-security/risks/insecure-webview-native-bridges) (não expor a ponte a conteúdo de fora).
- "Desligado: o motor falha até apagar" (`volta-gasolina.js`) bate com o manual Landi: sem retorno automático, "the engine will run irregularly until it cuts out".
- "Curva K toda em 1,0" **na tela Ajuste global** tem cópia antes (`ui/screens/curve.js:248`). O botão igual na tela AutoCal não tem (tabela abaixo, linha 8).

## Respostas curtas às 5 perguntas

1. **Manuais:** motor quente (item 4); pressão sempre relativa ao coletor (item 3). Ordem Landi: parâmetros iniciais, autocalibração em marcha lenta, teste a 3000 rpm, depois ajuste manual. Sem contradição achada na volta à gasolina.
2. **Normas:** INMETRO no item 8. A ECE R110 trata de peças e instalação; não sustento nenhuma frase do app com ela.
3. **Android:** itens 6, 7 e 10. `compileSdk`/`targetSdk` 35, `minSdk` 26 (`app/build.gradle.kts`).
4. **Clareza:** itens 5 e 9. [W3C COGA](https://www.w3.org/TR/coga-usable/) apoia o que o projeto já faz: frases curtas, voz ativa, Desfazer. [NHTSA 2013](https://www.govinfo.gov/content/pkg/FR-2013-04-26/pdf/2013-09883.pdf): olhadas de até 2 s, 12 s no total (voluntário). Não medi tempo de olhada.
5. **Desfazer ou confirmar:** 1 toque + Desfazer está certo quando o Desfazer existe. Insuficiente nos itens 1 e 2 e nas linhas marcadas na tabela abaixo.

## Pergunta 5: tudo que grava na central

Lido no código (`2b9ff56`), não testado em central. `ui/` e `kt/` como acima; `Manager` = `kt/autocal/AutoCalNativeActionManager.kt`.
**Cópia** = valor de antes guardado. **Volta** = leitura de volta. **Desfazer** = há botão.

| # | Ação (onde toca) | Cópia antes | Volta | Desfazer |
|---|---|---|---|---|
| 1 | Mapa K manual (`ui/screens/map.js:719`) | Arquivo (`kt/calibration/KWriteManager.kt:367`); o app não restaura | Sim (`:564`) | **Não** |
| 2 | Mapa K pelo Refino (`ui/core/map-fix.js:83`) | Arquivo (idem) | Sim | Sim (`map-fix.js:83-86`) |
| 3 | Curva K manual (`ui/screens/curve.js:866`) | **Não** automática (`kt/calibration/KFactorManager.kt:381`); só "Guardar backup" | Sim (`:484,548`) | **Não** (só restaurar backup guardado) |
| 4 | Restaurar backup da Curva K (`curve.js:300`) | **Não** da curva atual | Sim | **Não** |
| 5 | Curva K pelo Refino (`ui/screens/refino.js:519`) | Diário (antes/depois) | Sim | Sim (`refino.js:155`) |
| 6 | Curva K → Mapa K (`map.js:719` + `ui/core/balance-runner.js:33`) | Só o mapa, em arquivo | Sim, nas 2 etapas | **Não** |
| 7 | Curva K em 1,0, Ajuste global (`curve.js:246`) | Sim (`:248`) | Sim | Restaurar backup |
| 8 | Curva K em 1,0, AutoCal (`ui/screens/autocal-cockpit.js:774`) | **Não** (`Manager:534`) | Sim | **Não** |
| 9 | AutoMatch manual (`autocal-cockpit.js:761`) | **Não** | Sim (curva, `Manager:896`) | **Não** (não testei se o Refino oferece) |
| 10 | Reaprender GNV / gasolina (`autocal-cockpit.js:763-764`) | **Não** | Sim | **Não** |
| 11 | Recomeçar tudo (`autocal-cockpit.js:775`) | **Não** | Sim | **Não** |
| 12 | Apagar ponto ou zona (`autocal-cockpit.js:2028,2080`) | **Não** | Sim (`Manager:625-637`) | **Não** |
| 13 | **Filtro de giro baixo: apaga SEM TOQUE** (`autocal-cockpit.js:1077-1106`) | **Não** | Sim | **Não** |
| 14 | Pausar / retomar aprendizado (`kt/autocal/AutoCalJavascriptBridge.kt:137`) | Não precisa | Sim | O mesmo botão |
| 15 | Religar aprendizado após reset (automático; a regra manda) | Não precisa | Sim | Não precisa |
| 16 | Anti-apagão liga/desliga (`kt/autocal/AntiStalloFlagWriter.kt:59`) | Na memória (`:199`) | Sim | Sim (`ui/components/advanced.js:421`) |
| 17 | 5 números do anti-apagão (`kt/autocal/AntiStalloParamsWriter.kt:119`) | Na memória (`:267`) | Sim | Sim (`advanced.js:818`) |
| 18 | Volta à gasolina (`kt/autocal/VoltaGasolinaWriter.kt:79`) | Na memória (`:167`) | Sim | Sim (`advanced.js:993`) |
| 19 | Preferências da central (`ui/core/autocal-preferencias.js:121`) | Valor anterior na tela | Sim (`:124`) | Sim (`:155`) |
| 20 | Faixas de giro do Mapa K (`ui/screens/map-rpm-bins.js:146`, 2 toques) | Na memória (`kt/autocal/KRpmBinsWriter.kt:218`) | Sim | **Não há botão** na tela |

Sem botão na tela (a ponte aceita): encerrar AutoCal/AutoMatch e a sonda de escrita (`AutoCalJavascriptBridge.kt:186,217`).

**O Desfazer das linhas 16-18 vive só na memória e na mesma conexão do cabo:** tirou o cabo ou fechou o app, some. A tela não avisa isso antes (não achei a frase).

**Linha 13 é conflito com a trava "O app nunca grava sozinho"** (`docs/REGRAS-DO-DONO.md:14`). Vem ligada em 1000 giros (`ui/core/autocal-preferencias.js:12`), pode ser desligada, e o código diz que foi pedida pelo dono (`ui/core/low-rpm-filter.js:4`). Apaga pontos aprendidos, não a calibração. Testes `filtro-rpm-baixo` (18) e `limpar-pontos` (16) passam. Só o dono resolve: ou a regra ganha esta exceção, ou o filtro passa a perguntar.

## O que NÃO verifiquei

- **ECE R110 texto completo:** unece.org respondeu 403 e EUR-Lex devolveu vazio. Não contornei.
- **Portarias 130 e 147/2022:** texto integral não lido (LegisWeb bloqueou). **ABNT:** paga, não acessada.
- **BRC, Zavoli, Lovato, OMVL:** não achei regra usável de passo ou pressão. Manual BRC de instalação não baixou.
- **Tamanho do passo de correção:** nenhuma fonte dá um máximo em %. Os ±15% (`kt/autocal/AutoMatchRefinedEngine.kt:52`) seguem sem fonte externa.
- **Anti-apagão 1400/1600/1800 giros:** nenhuma fonte de fabricante. Só vale o que está nos registros do carro (`docs/progbase/bins/limiares-em-movimento.md`): dizer "nos registros deste carro", nunca que evita apagão.
- **Dislexia (British Dyslexia Association):** página deu 404.
- Nada testado em central, aparelho Android ou carro.
