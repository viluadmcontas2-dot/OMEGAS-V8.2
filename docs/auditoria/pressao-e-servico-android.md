# Duas dúvidas: qual pressão decide a volta e serviço no Android 14+

## 1. Qual pressão faz voltar à gasolina?

**A Sofia está certa sobre o manual. Falta prova neste carro. Eu corrijo o que disse:** há fonte, não é só suposição do app.

- Manual 2.16.4C, seção do sensor MAP (`manual-2.16.4C.txt:1078-1082`): depois de aprender o MAP, a volta usa "the low pressure differential value", o campo C da tela F4. É o campo do 1,25 bar.
- O mesmo trecho (`:1048-1054`): **sem** sensor MAP configurado, a volta usa outra tabela, por tempo de injeção. Então depende da configuração.
- O manual é de 2012 e cobre outras versões. Não achei no repositório a configuração do MAP desta central.
- A definição de "Pressure" que a Sofia cita (`:2097`) é de outra tela. A prova melhor é a de cima.

**Frase honesta:** "Compare com PRESS. dif. no topo. Segundo o manual, é ela que conta; neste carro ainda não foi confirmado."

**CORRIGIR:** `ui/index.html:64` já afirma como fato: "É a leitura que decide a volta à gasolina."

## 2. O serviço falha no Android 14+?

**Sim, a falha é real. Gravidade: CORRIGIR.** Li o código do Android 14 (`ForegroundServiceTypePolicy`, `ActiveServices`) e o do app. Não rodei em aparelho.

Quando acontece: Android 14+, sem Bluetooth autorizado e sem central plugada **e** autorizada na hora de abrir. Abrir o app com o cabo solto já basta.

O que acontece:
1. `startForeground` como `connectedDevice` é recusado.
2. O plano B (`TelemetryForegroundService.kt:1642`, tipo 0) também é recusado, porque o app mira o Android 15.
3. As duas recusas são capturadas, então o app **não deve fechar**. Fica sem o aviso fixo e sem a proteção: o Android pode encerrar o serviço em segundo plano.
4. **Não se corrige depois.** Ligar a central não tenta de novo; só o GPS chama `startForegroundCompat()` outra vez (`:456`, `:461`, `:953`).
5. Com GPS ligado e sem USB nem Bluetooth, o pedido junta os dois tipos e cai inteiro.

O que pedir ao Caio:
- tentar de novo quando a central conectar e quando o Bluetooth for autorizado, com o app na tela;
- usar só `location` se só o GPS estiver autorizado;
- tirar o plano B de tipo 0 no Android 14+;
- teste: abrir sem cabo, ligar e autorizar a central, e o aviso fixo aparece.
