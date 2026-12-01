# Somente leitura (Ômegas 8.2)

A central MP48 e a ECU do carro não recebem gravação, reset nem atuação.

## O que o cabo recusa

`EcuSomenteLeitura` é consultado em `UsbSerialManager` antes de cada envio:

- SetNumber `0x12`–`0x15` (mapa, curva, K, anti-apagão, volta à gasolina)
- SetVector `0x31`–`0x37`
- ação `0x02` (reset e automatch)

A resposta é falha, com o texto "somente leitura: escrita na central bloqueada". Nenhum byte desses sai pela USB.

Os montadores de quadro (`writeKCell`, `kInsertionMode` e os escritores) continuam no código para os testes de formato contra uma central falsa. Eles não atravessam o cabo.

## OBD

- Mode 22 (UDS) é recusado.
- Mode 09 não é pedido (é onde estaria o VIN).
- As leituras de viagem são Mode 01.

## O que a tela pode mostrar e não grava

Sugestão de K por faixa de pressão, anti-apagão pela variação de rotação (bytes 30–31) e as contas da viagem. `podeGravar` fica falso.

## O que segue aberto

| Item | Motivo |
|---|---|
| Byte 12 | A tabela NTC e a conta 109 − cru andam juntas nos dados. Falta uma partida a frio para escolher. |
| Bit 0x01 do byte 11 | Aparece em corte com rotação baixa. O nome exato na central não fechou. |
| Calibração do GNV em m³ | Um abastecimento só. A faixa 0,023–0,033 m³ por unidade e a reserva com o byte ≥ 252 são indício. |
| Leitura 0x0164 | A central responde recusa (0xCA). A tela mostra —. |
