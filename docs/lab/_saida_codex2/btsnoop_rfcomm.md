# Decodificar Bluetooth do ELM327

O leitor funciona offline com Python 3.8 ou superior. A saída mostra o texto enviado pelo aparelho (TX), as respostas recebidas (RX), a hora UTC do primeiro e último pacote de cada trecho, a contagem e o período médio de cada comando. A amostra dos testes demonstra somente o formato do arquivo.

```sh
cd docs/lab/_saida_codex2
python3 -B btsnoop_rfcomm.py btsnoop_hci.log
python3 -B btsnoop_rfcomm.py --json btsnoop_hci.log
python3 -B test_btsnoop_rfcomm.py -v
python3 -B test_btsnoop_rfcomm.py --gerar | python3 -B btsnoop_rfcomm.py -
```

A negociação L2CAP do RFCOMM identifica os dois CIDs da sessão. Com outros aparelhos Bluetooth na mesma captura, use o identificador HCI (`--handle`) e o canal RFCOMM (`--dlci`) da conexão com o ELM327. Confira esses valores no Wireshark, na conexão Bluetooth do adaptador e nos pacotes RFCOMM correspondentes. Se a captura começar depois da abertura do canal, informe os dois CIDs já confirmados, nesta ordem. Os números abaixo são do exemplo sintético.

```sh
python3 -B btsnoop_rfcomm.py --handle 0x42 --dlci 6 --cids 0x43 0x61 btsnoop_hci.log
```

O leitor termina TX em retorno de carro (`\r`) e RX no prompt `>`, preservando as quebras internas da resposta. Na contagem, `01 0c` e `010C` valem como o mesmo comando. Um retorno de carro vazio repete o último comando conhecido do ELM327. O período médio usa o intervalo entre os primeiros pacotes de envios consecutivos do mesmo comando, no mesmo fluxo. A saída mostra `—` (`null` em JSON) quando falta um par válido. Trechos cortados são marcados como parciais e ficam fora da contagem. Após uma perda em um fluxo, a leitura volta na próxima fronteira de texto.

## Obter o log do Android sem root

Use uma conexão ADB já autorizada e um aparelho que já tenha gravado o log Bluetooth completo. Se o registro completo ainda não estava ativo, o bugreport pode trazer somente eventos filtrados. A disponibilidade varia por aparelho e versão. [Documentação Bluetooth do Android](https://source.android.com/docs/core/connect/bluetooth/verifying_debugging?hl=pt-br)

1. Na pasta do laboratório, rode `adb shell bugreportz -p` e espere a linha `OK:<caminho_do_zip>`. Se a versão do utilitário recusar `-p`, use `adb shell bugreportz`. Copie o arquivo com `adb pull "<caminho_do_zip>" bugreport-bluetooth.zip`, usando o caminho exibido após `OK:`. [Protocolo bugreportz](https://android.googlesource.com/platform/frameworks/native/+/android16-release/cmds/bugreportz/)
2. Liste as entradas com `unzip -Z1 bugreport-bluetooth.zip | rg -i 'btsnoop|btsnooz'`. O caminho típico é **`FS/data/misc/bluetooth/logs/btsnoop_hci.log`**. Pode haver também uma entrada de rotação `btsnoop_hci.log.last`. Use o nome exato listado e analise cada arquivo separadamente. [Inclusão dos logs no Android](https://android.googlesource.com/platform/frameworks/native/+/refs/heads/android16-qpr2-release/cmds/dumpstate/dumpstate.cpp) · [Estrutura do ZIP](https://android.googlesource.com/platform/frameworks/native/+/dd5384d875/cmds/dumpstate/bugreport-format.md)
3. Leia direto do ZIP, mantendo o arquivo original intacto.

   ```sh
   unzip -p bugreport-bluetooth.zip 'FS/data/misc/bluetooth/logs/btsnoop_hci.log' |
     python3 -B btsnoop_rfcomm.py -
   ```

4. Se o arquivo estiver ausente, o Android oferece `btsnooz.py` para recuperar o trecho embutido no relatório de texto. Leia `main-entry.txt` com `unzip -p bugreport-bluetooth.zip main-entry.txt`, extraia a entrada de texto indicada e use `python3 -B btsnooz.py relatorio.txt > btsnooz.log`. A recuperação pode conter só eventos ou pacotes com dados cortados. [Extrator oficial do Android](https://android.googlesource.com/platform/packages/modules/Bluetooth/+/refs/heads/main/system/tools/scripts/btsnooz.py)

## Cobertura

Btsnoop v1 H4/H1, HCI ACL, L2CAP básico e quadros de dados RFCOMM UIH. A saída é a conversa observada, com eco do adaptador se ele estiver presente. BLE/GATT, L2CAP avançado e associação automática de cada resposta ao seu pedido ficam fora da cobertura. O roteiro usa apenas um registro já existente, sem tocar na tela ou em controles. O teste usa consultas OBD do modo 01. [Formato btsnoop](https://raw.githubusercontent.com/wireshark/wireshark/master/wiretap/btsnoop.c) · [RFCOMM 1.2](https://www.bluetooth.com/specifications/specs/rfcomm-1-2/)
