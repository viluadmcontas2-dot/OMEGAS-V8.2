# Bento META 2 — permissões, contratos e migração de sessões

Commits `28ef3663` e `83ed72e8`. **Resultado: permissões e contratos APROVADOS. Migração REPROVADA, volta 1.**

## O que rodei

- Suíte Python inteira, antes (`876d2781`) e depois (`83ed72e8`): de 9 problemas para 6. Nenhum novo.
- Teste Kotlin da migração: **não rodou aqui** (o repositório Maven respondeu 429). A regra do filtro foi lida e simulada à parte.

Ainda falham: `test_ux_didactic_expansion_contract`, `test_clean_ui_contract` (destinos), 2 de `test_grafo_producao` (um cita `confirmKRpmBins` sem teste) e 2 de `test_sem_tempo_como_gatilho` (14 constantes fora do inventário; `setInterval` em `map-rpm-bins.js`).

## Aprovado

- **Bluetooth:** o app só usa aparelhos já pareados e a conexão. Não há busca nem `cancelDiscovery`. `BLUETOOTH` e `BLUETOOTH_CONNECT` bastam.
- **Testes de contrato:** não foram afrouxados. Seguem proibindo as duas permissões sem uso e conferem o eixo real de giros e o ritmo da tela.

## Achados

1. **BLOQUEIA — a migração leva arquivos que não são do app.** `DocumentsSessionMirror.kt:138-168`. Ela copia para a pasta privada e **apaga o original** de `Download/Omegas`, toda vez que o serviço abre.
   - Caso: a pessoa autoriza "todos os arquivos" e guarda ali `nota-da-oficina.pdf`, ou exporta um ZIP para essa pasta. Na abertura seguinte o arquivo some de Downloads.
   - O comentário "só enxerga os arquivos que o próprio OMEGAS criou" deixou de valer em `ca81f709`, que pediu acesso a todos os arquivos. O filtro `.zip` já tinha o problema para ZIPs; tirar o filtro ampliou para qualquer arquivo.
   - Mudar: lista do que levar, não do que deixar. Só nomes que o app antigo criava: `MANUAL-*.json`, `events_*.jsonl`, `<sessão>/<sessão>_parte_NNNN.zip` e os demais que o histórico provar. Teste: `nota.pdf` e um ZIP com outro nome ficam onde estão.
2. **CORRIGIR (já existia) — a promessa da tela é o contrário do que acontece.** `MainActivity.kt:327` diz que as sessões "nunca se percam mesmo se o aplicativo for desinstalado". As cópias migradas vão para a pasta privada, que o Android apaga na desinstalação.
3. **OPCIONAL —** `README_SESSOES (1).md`, nome que o Android pode dar a uma cópia repetida, seria levado.
