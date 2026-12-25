# Pesquisa no GitHub (Davi) — 25/12/2026

Base lida: `2b9ff56`. **Tudo sobre o OMEGAS aqui veio de ler o código.** Nada foi rodado em aparelho nem visto no carro. Nenhum código de terceiro foi copiado.

Caminhos curtos: `…/` = `app/src/main/java/com/omegas/prohub/`.

## Resposta curta

| # | Recomendação | Veredito |
|---|---|---|
| 1 | Curva K falhou no meio: reler a central e dizer o que entrou | **ADOTAR** |
| 2 | Anotar em arquivo **antes** de gravar; ao reconectar, avisar | **ADOTAR** |
| 3 | Teste que derruba o cabo no meio do lote (Curva K e Mapa K) | **ADOTAR** |
| 4 | Mover arquivos: conferir o conteúdo, não só o tamanho; decidir o teste vermelho | **ADOTAR** |
| 5 | USB: reabrir a porta muda mais de uma vez e ignorar o erro da porta velha | **ADOTAR** |
| 6 | Primeiro uso: ensinar "usar sempre este app" no aviso do USB | **ADOTAR** |
| 7 | Testes: o formato das respostas do Kotlin vira arquivo que o teste JS lê | **ADAPTAR** |
| 8 | Defeitos: um bloco fixo por defeito, sem inventar causa nem gravidade | **ADAPTAR** |
| 9 | Atualizar a biblioteca USB 3.8.1 → 3.12.0 | **IGNORAR** |
| 10 | Trocar a leitura com prazo e a ponte JS por outra | **IGNORAR** |

---

## 1. Curva K pela metade sem aviso — ADOTAR (risco de gravação)

**Problema.** `…/calibration/KFactorManager.kt:416-459` grava ponto a ponto. Se um ponto falha, o `catch` (`:557-576`) **não relê** a central. O ponto cujo ACK se perdeu não entra no histórico (`:432-458`), mesmo que a central o tenha gravado. A tela mostra o erro e apaga os dados (`app/src/main/assets/ui/screens/curve.js:513-524`). Não há ponto de restauração, porque ele só nasce em lote confirmado (`onConfirmedBatch`, `:551`).

**O que já fazemos melhor em outro lugar.** O anti-apagão relê depois de qualquer falha e diz `PARTIAL` com Desfazer (`…/autocal/AntiStalloParamsCore.kt:117-149`). O Mapa K também relê as linhas (`…/calibration/KWriteManager.kt:576-594`).

**Fora.** rusEFI separa "gravou" de "não sei se gravou" (`UnconfirmedSaveException`) e compara o CRC do que foi salvo: [TrackedSaveClient.java#L150-L178](https://github.com/rusefi/rusefi/blob/46a5738f37271f663797af431a3f327c8fa9ec49/java_console/io/src/main/java/com/rusefi/binaryprotocol/TrackedSaveClient.java#L150-L178) (versão de 25/12/2026; GPLv3 com termos extras).

**Fazer.** No `catch`, ler `KFactorProtocol.readFactors()` e publicar os 30 valores reais, com "gravado só em parte: N de M". Se a releitura falhar: "não sei como ficou".
**Custo.** Pequeno (uma leitura, um estado, um texto).
**Teste.** `FakeKEcuScheduler.forced[...]` recusa o 2º ponto → o estado traz os valores lidos e nunca diz "Gravado".

## 2. Anotar antes de gravar — ADOTAR

**Problema.** Antes do primeiro byte, nada da Curva K vai para o disco. O histórico só é escrito depois (`KFactorManager.kt:523,560`). Se a multimídia desliga no meio (ignição; o próprio `…/util/AtomicJsonFile.kt` cita isso), o app não lembra que havia um lote aberto. O Desfazer do anti-apagão e das faixas de rotação fica só na memória e some quando o cabo cai (`AntiStalloParamsWriter.kt:41-55`, `KRpmBinsWriter.kt` igual). O Mapa K só anota a trava do modo de inserção (`KWriteManager.kt:729-740`).

**Fora.** No rusEFI, o pedido aberto foi: depois de reconectar, o console relia a central em silêncio e o usuário perdia mudanças sem aviso ([issue #10283](https://github.com/rusefi/rusefi/issues/10283), fechada em 19/12/2026). O rusEFI guarda a imagem carregada separada do que foi escrito ([BinaryProtocol.java#L752-L756](https://github.com/rusefi/rusefi/blob/46a5738f37271f663797af431a3f327c8fa9ec49/java_console/io/src/main/java/com/rusefi/binaryprotocol/BinaryProtocol.java#L752-L756)).

**Fazer.** Com o `AtomicJsonFile` que já existe: salvar `{antes, alvo}` antes de gravar; apagar quando a releitura confirmar. Se sobrar na próxima conexão: reler e dizer "A última gravação não terminou", com botão para voltar ao "antes". **Nunca regravar sozinho.**
**Custo.** Médio.
**Teste.** Criar o gerenciador, interromper no 2º ponto, criar outro gerenciador na mesma pasta → aviso presente, zero quadros de escrita enviados.

## 3. Testar o cabo caindo — ADOTAR

**Problema.** `app/src/test/java/com/omegas/prohub/calibration/FakeKEcuScheduler.kt` já sabe forçar resposta ruim, mas o único teste que cria o `KFactorManager` é o de "ocupado" (`KFactorManagerBusyTest.kt`). O item 1 passa despercebido por isso.

**Fora.** O Speeduino testa CRC ruim e prazo estourado, e nos dois a comunicação volta: [test_serial_receive.cpp#L106-L130](https://github.com/noisymime/speeduino/blob/2a68898e75a794c89c415993d6157d4635667638/test/test_comms/test_serial_receive.cpp#L106-L130) (GPLv2). **Só o de CRC ruim** confere que nada foi escrito ([#L113](https://github.com/noisymime/speeduino/blob/2a68898e75a794c89c415993d6157d4635667638/test/test_comms/test_serial_receive.cpp#L113)). Ele devolve códigos diferentes para CRC (`0x82`) e prazo (`0x80`). Existe um código de "ocupado" ([comms.cpp#L62](https://github.com/noisymime/speeduino/blob/2a68898e75a794c89c415993d6157d4635667638/speeduino/comms.cpp#L62)), mas não achei onde seja enviado.

**Fazer.** Casos: sem ACK no ponto 2; ACK perdido mas valor gravado; releitura falha; sessão USB muda no meio.
**Custo.** Pequeno.
**Teste.** É o próprio item.

## 4. Mover arquivos sem perda — ADOTAR

**Por que o teste falha hoje (linha 95).** `…/diagnostics/PrivateSessionArchive.kt:86` só move `.zip`; o teste espera mover também `MANUAL-1.json`, então recebe 1 em vez de 2. A falha aparece no CI do commit lido (`PrivateSessionArchiveTest.kt:95`). O filtro entrou em `ca81f70` para preservar pastas de diagnóstico, sem atualizar o teste. O mesmo filtro está em `DocumentsSessionMirror.kt:160`.

**Consequência.** Cópias antigas `MANUAL-*.json` ficam na pasta pública `Download/Omegas`. Hoje as novas já são salvas em pasta privada (`DocumentsSessionMirror.kt:86-97`).

**Fazer.**
1. Mover `.zip` **e** `MANUAL-*.json`; continuar pulando as pastas de diagnóstico. (Se o dono quiser manter as cópias públicas, então o teste é que muda. É decisão dele.)
2. `:68` aceita "já importado" só porque o **tamanho** bate, e a origem é apagada (`:92`). Comparar o conteúdo (SHA-256).
3. `:117-120`: se a troca de nome falha, `copyTo` sobrescreve sem garantia. Usar `Files.move(..., ATOMIC_MOVE)` (API 26 = nosso mínimo; [documentação](https://developer.android.com/reference/java/nio/file/Files#move(java.nio.file.Path,%20java.nio.file.Path,%20java.nio.file.CopyOption...))) e, se falhar, **não** apagar a origem.
4. Depois de trocar o nome, sincronizar a **pasta** antes de apagar a origem. O `fsync` do arquivo não garante o nome na pasta ([man fsync](https://man7.org/linux/man-pages/man2/fsync.2.html)); no Android há `android.system.Os.fsync` ([documentação](https://developer.android.com/reference/android/system/Os)).

**Custo.** Pequeno.
**Teste.** Destino com mesmo tamanho e conteúdo diferente → a origem continua existindo.

## 5. USB: reconexão automática — ADOTAR

### 5a. Porta aberta e muda: o app só tenta reabrir uma vez

**O que já existe (bom).** Com 5 falhas de handshake, o app reabre a porta (`…/ecu/NativeRuntimeManager.kt:459-462` → `…/service/TelemetryForegroundService.kt:991-1011`). Não reabre durante gravação.
**Falha.** É **uma vez só**, até chegar um quadro válido (`…Service.kt:1003`, `:1513`). Se essa tentativa não resolver, nada mais reabre: o núcleo para com 40 falhas (`…/ecu/ResponseDrivenEcuEngine.kt:638-641`) e os reinícios usam a mesma porta.
**Quem faz.** XCSoar reabre USB calado, repetindo: [Config.cpp#L90-L94](https://github.com/XCSoar/XCSoar/blob/1a8c7dde66fb198fbe8dd044deefd10e8eac5067/src/Device/Config.cpp#L90-L94) e [Descriptor.cpp#L642-L660](https://github.com/XCSoar/XCSoar/blob/1a8c7dde66fb198fbe8dd044deefd10e8eac5067/src/Device/Descriptor.cpp#L642-L660) ([PR #3440](https://github.com/XCSoar/XCSoar/pull/3440), de 22/11/2026). Licença GPL-2.0-ou-posterior: copiar **só a ideia**.
**Fazer.** Até 3 reaberturas, em 5, 10 e 20 falhas. Por **contagem**, não relógio (mesmo estilo de `EngineRestartBudget`, `…/service/ServiceEventPolicy.kt:47`). Quadro válido devolve o saldo.
**Teste.** 5 falhas → reabre; 6 a 9 → não; 10 → reabre; 40 → no máximo 3; gravação ocupada → nenhuma.
**Não verificado.** Que uma segunda reabertura resolva no carro.

### 5b. Erro atrasado da porta velha (inferido, não reproduzido)

**Problema.** Na versão 3.8.1, a leitura chama `onRunError` mesmo quando fomos nós que fechamos a porta ([SerialInputOutputManager.java#L187-L222](https://github.com/mik3y/usb-serial-for-android/blob/v3.8.1/usbSerialForAndroid/src/main/java/com/hoho/android/usbserial/util/SerialInputOutputManager.java#L187-L222), MIT). Nosso `onRunError` (`…/usb/UsbSerialManager.kt:482-485`) não sabe de qual porta veio. Ao reabrir com a porta aberta (mudar ajuste da serial, `:314-317`), o erro da porta velha pode chegar depois e derrubar a **nova** (`:487-498`).
Nas issues, o mantenedor pergunta exatamente isso: o leitor antigo terminou antes de criar o novo? ([#396](https://github.com/mik3y/usb-serial-for-android/issues/396)).

**Fazer.** Um ouvinte por porta; ignorar se não for o leitor atual.
**Relação com o PR #213.** Ele trata cabo recolocado e permissão, não este caso. Atenção: a base já tem uma vigilância (`UsbSerialManager.kt:137-169`) e o #213 reescreve o mesmo trecho; vai haver conflito. `UsbSerialManager` está fora do alcance das tarefas atuais: decidir dentro do #213.
**Custo.** Pequeno.
**Teste.** Política pura: erro de um leitor que não é o atual → nenhuma ação.

### 5c. O resto da reconexão: o que copiar e o que não

| Caso | Projeto aberto | Nós | Fazer |
|---|---|---|---|
| Cabo recolocado | XCSoar pede permissão no aviso de "conectado" ([UsbSerialHelper.java#L278-L285](https://github.com/XCSoar/XCSoar/blob/1a8c7dde66fb198fbe8dd044deefd10e8eac5067/android/src/UsbSerialHelper.java#L278-L285)) | Já fazemos (`UsbSerialManager.kt:113-121`, `:224-243`) | Só o PR #213 |
| Android não avisa | [QGroundControl](https://github.com/mavlink/qgroundcontrol/blob/master/android/src/org/mavlink/qgroundcontrol/serial/QGCUsbSerialAndroidHost.java) usa os avisos do Android (vi só parte; licença não conferida). SimpleUsbTerminal não religa sozinho | Temos vigia de 2 s (`:143-169`); o contador de 5 falhas zera em `:205` | O PR #213 já resolve |
| Espera entre tentativas | XCSoar: 30 s | 3 s, uma vez (`:581-587`) | Nada: a vigia cobre |
| Cai no meio da escrita | SimpleUsbTerminal (MIT) **reenvia o resto** ([TerminalFragment.java](https://github.com/kai-morich/SimpleUsbTerminal/blob/master/app/src/main/java/de/kai_morich/simple_usb_terminal/TerminalFragment.java), `sendAgain`) | A transação falha e não reenvia (`UsbSerialManager.kt`, `protocolTransaction`) | **Nunca copiar.** Na central: reler, não reenviar |
| Biblioteca | [#232](https://github.com/mik3y/usb-serial-for-android/issues/232): travas com CP2102 após várias aberturas, em versão antiga (2020) | 3.8.1 | Limitar o número de reaberturas (5a) |

## 6. "Usar sempre este app" no aviso do USB — ADOTAR

**Problema.** O manifesto já declara o filtro do cabo (`app/src/main/AndroidManifest.xml:55-60`), mas a tela não ensina o leigo a marcar a caixa; sem ela, o Android pergunta de novo.
**Fora.** [FAQ da biblioteca](https://github.com/mik3y/usb-serial-for-android/wiki/FAQ) (editada em 06/10/2026): com a caixa marcada, a permissão continua depois de recolocar o cabo e de reiniciar. Ressalva da própria FAQ: se o cabo fica ligado durante o reinício, nem todo aparelho mantém.
**Fazer.** No cartão "Conecte o cabo da central" (Tarefa 7), um passo: "Quando o Android perguntar, marque a opção de usar sempre e toque em OK."
**Custo.** Uma frase.
**Teste.** `primeiro-uso.test.cjs` procura a frase. O texto exato da caixa varia por aparelho: não verificado.

## 7. O que os nossos testes não pegam — ADAPTAR

**Problema.** Os testes de tela usam uma central e uma ponte **escritas em JS** (`tests/ui/helpers/ecu-bench.js`, `tools/ci/_ponte_falsa.cjs`), que imitam o Kotlin à mão (ex.: `ecu-bench.js:317`, "Igual ao AntiStalloParamsWriter"). Se o Kotlin mudar um campo ou um estado, o teste JS continua verde. Medi os **nomes**: nenhum método falso é inexistente no Kotlin. O **formato das respostas** não é comparado.

**Fazer (barato).** Um teste Kotlin grava em `tests/fixtures/` o JSON real de cada gravador (confirmado, parcial, releitura falhou); o teste JS alimenta a tela com esses arquivos.
**Fazer depois (caro).** Um teste no emulador com o WebView de verdade, no CI, via [dispositivos gerenciados do Gradle](https://developer.android.com/studio/test/gradle-managed-devices). Só ele pega: diferença do WebView, chamada em outra thread e tipo de retorno da [ponte](https://developer.android.com/develop/ui/views/layout/webapps/native-api-access-jsbridge). Robolectric não precisa de aparelho, mas [a página dele](https://robolectric.org/) não promete rodar JavaScript.
**Exemplo de projeto aberto.** rusEFI testa o protocolo contra uma conexão falsa e inclui "cabo cai na hora de conectar": [BinaryProtocolLifecycleDefectTest.java#L22](https://github.com/rusefi/rusefi/blob/46a5738f37271f663797af431a3f327c8fa9ec49/java_console/io/src/test/java/com/rusefi/binaryprotocol/BinaryProtocolLifecycleDefectTest.java#L22).
**Custo.** Barato: médio. Emulador: alto.
**Teste.** Renomear um campo no Kotlin → o teste JS fica vermelho.

## 8. Explicar defeito a um leigo — ADAPTAR

**Nosso.** Nomes por posição e limites bem marcados em `docs/evidence/2026-12-25-registro-de-defeitos-da-central.md`. A tela ainda não mostra (Tarefa 4).

**Fora.**
- [OBDex](https://github.com/foerbsnavi/OBDex) (dados CC0, código MIT, segundo a página; arquivos de licença não abertos): cada código tem título, descrição, peças afetadas, causas com probabilidade e dificuldade do conserto. Só inglês e alemão. **Sem campo de gravidade.** São códigos OBD-II, não as posições da nossa central: **não usar os dados**.
- [python-OBD](https://github.com/brendan-w/python-OBD/blob/master/obd/codes.py) (GPLv2): só o nome técnico curto. Pior que o nosso plano.

**Fazer.** Aproveitar só o formato, em 3 linhas fixas: **O que é** (nome) · **O que olhar** (conector e fio da peça) · **De onde vem** ("nome tirado do programa original; nunca visto ligado neste carro"). Nada de causa, probabilidade ou "pode rodar" sem prova.
**Custo.** Pequeno, dentro da Tarefa 4.
**Teste.** Bit sem nome → "Defeito nº N, sem nome conhecido"; nenhuma linha afirma causa.

## 9. Atualizar a biblioteca USB — IGNORAR

Usamos 3.8.1 (`app/build.gradle.kts:147`). As [versões 3.9.0 a 3.12.0](https://github.com/mik3y/usb-serial-for-android/releases) não citam correção para o CP210x, o chip do nosso cabo. A 3.9.0 muda como o leitor é iniciado (`UsbSerialManager.kt:265,558` teriam de mudar). Sem ganho provado, há só risco. O item 5 resolve sem atualizar.

## 10. O que já está bom — IGNORAR mudança

- **Leitura parcial:** `UsbSerialManager.kt:412-428` junta até completar, com prazo, e confere eco e checksum. O leitor de fundo usa prazo infinito (padrão da biblioteca), que é o que a FAQ prefere.
- **Desfazer e conferência:** token da conferência, sessão USB, releitura antes e depois (`KRpmBinsWriter.kt:110-187`, `AntiStalloParamsCore.kt:106-160`). Melhor que o "gravou, respondeu OK" do [Speeduino](https://github.com/noisymime/speeduino/blob/2a68898e75a794c89c415993d6157d4635667638/speeduino/comms.cpp#L625-L645), onde a conferência por [CRC da página](https://github.com/noisymime/speeduino/blob/2a68898e75a794c89c415993d6157d4635667638/speeduino/comms.cpp#L559-L567) fica a cargo do programa do computador.
- **Ponte JS:** o Android recomenda `addWebMessageListener`, mas nossa página é local e sem rede. Trocar 132 métodos não compensa agora.

---

## Pergunta extra: "não sei o que ficou gravado" (reforça os itens 1 e 2)

**Sim, há projetos abertos que tratam isso.** O padrão comum: **parar de gravar, reler, mostrar, deixar a pessoa decidir.** Nenhum regrava sozinho nos trechos lidos.

| Projeto | O que faz | Como avisa (texto real) |
|---|---|---|
| rusEFI, modo de suporte remoto (GPLv3 com termos extras) | Resultado duvidoso **congela** novas gravações até a revisão ([OwnerMutationGate.java#L129-L140](https://github.com/rusefi/rusefi/blob/46a5738f37271f663797af431a3f327c8fa9ec49/java_console/io/src/main/java/com/rusefi/io/OwnerMutationGate.java#L129-L140)) | "Review the ECU tune before editing. The last remote change couldn’t be confirmed." ([LocalSupportPairingDialog.java#L529](https://github.com/rusefi/rusefi/blob/46a5738f37271f663797af431a3f327c8fa9ec49/java_console/ui/src/main/java/com/rusefi/ui/console/LocalSupportPairingDialog.java#L529)) |
| rusEFI, ao reconectar ([PR #10862](https://github.com/rusefi/rusefi/pull/10862), 19/12/2026) | Relê a central, compara com o que a pessoa tinha editado; só envia o que ela marcar | "Unchecked settings keep their ECU values. Burn separately to save changes after power off." ([TuneReviewDialog.java#L260-L261](https://github.com/rusefi/rusefi/blob/46a5738f37271f663797af431a3f327c8fa9ec49/java_console/ui/src/main/java/com/rusefi/ui/widgets/tune/TuneReviewDialog.java#L260-L261)) |
| flashrom, grava BIOS (GPL-2.0-ou-posterior) | Falhou: **relê** e separa três casos: nada mudou / algo mudou / nem consigo ler ([flashrom.c#L2296-L2314](https://github.com/flashrom/flashrom/blob/a0e66b8843ffd13ef61d26b9e7d406459cb1a906/flashrom.c#L2296-L2314)) | "Your flash chip is in an unknown state." e, no chip da própria placa, "DO NOT REBOOT OR POWEROFF!" ([flashrom.c#L1710-L1720](https://github.com/flashrom/flashrom/blob/a0e66b8843ffd13ef61d26b9e7d406459cb1a906/flashrom.c#L1710-L1720)) |

**O que já temos.** Depois de falha, a Curva K exige reler antes de gravar de novo (`…/calibration/KFactorManager.kt:564-565`, `:391-396`) e o Mapa K trava se não confirma a saída do modo de inserção (`KWriteManager.kt:84-85`). **O que falta:** avisar a pessoa e lembrar depois que o app fecha.

**Copiar os três casos do flashrom, em português (ADOTAR, dentro do item 1):**
1. Nada mudou → "A gravação falhou. A central continua como antes."
2. Mudou em parte → "Gravei só uma parte: N de M. Veja o que ficou na central."
3. Não consegui reler → "Não sei como ficou na central. Reconecte o cabo para eu conferir."

Na reconexão (item 2): conferir sozinho (só leitura), mostrar antes / queria / está agora, e um botão para voltar. Gravar, só com toque.

Não verificado: o fwupd não mostrou, nos arquivos que abri, o que faz nesse caso; fica fora.

---

## Onde está a resposta de cada pergunta

1. Gravação segura: itens 1, 2, 3, 10.
2. USB: itens 5, 6, 9, 10.
3. Defeitos para leigo: item 8.
4. Testes: itens 3 e 7.
5. Arquivos: item 4.

## O que **não** consegui verificar

- **AndrOBD:** o acesso para ler o código foi negado nesta sessão. Não contornei. Não abri nada dele.
- **TunerStudio:** é fechado; não verifiquei como ele faz ponto de restauração. Não uso como prova.
- **Issues do Speeduino:** a busca foi recusada (sem permissão para o repositório).
- Itens 1, 2 e 5: **não reproduzidos**. Não compilei nem rodei testes Kotlin nesta sessão; a falha da linha 95 vem do registro do CI.
- Se a central MP48 tem CRC ou checksum de tabela: não sei. Nenhuma recomendação depende disso.
- Licenças do OBDex: lidas só na página do projeto.
- Reconexão: a biblioteca 3.8.1 roda a leitura num executor de **uma** linha. Se o leitor velho não sair ao fechar a porta, o novo nunca começa. Não testei se isso acontece.
