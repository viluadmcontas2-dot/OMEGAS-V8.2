# Ômegas 8.2 — trilha de auditoria semântica MP48 / OBD

## Escopo e referência

Auditoria de explicação e comprovação em modo **somente leitura**. A base de produto é o commit 86bc2570 em `cursor/fechar-82-leitura-responsivo-35d2`, derivado da canônica 108fc910. O laboratório remoto `lab/s20-obd-mp48-20261121` (97c7ad8d) é fonte de hipóteses e evidências, não base para merge. Há trabalho local de laboratório não publicado: conteúdo e alterações não fazem parte desta branch. Esta unidade não importa capturas, código executável, gravação, reset, automatch, alteração de orientação ou firmware.

**Vocabulário obrigatório:** `OBSERVADO` = quadro, registro ou comportamento real observado; `CORROBORADO` = comparação independente ou decodificação reproduzida; `DERIVADO` = cálculo testável que não é leitura direta; `INDÍCIO` = correlação ou interpretação ainda sem controle; `ABERTO` = falta prova suficiente. Medir a existência do byte não comprova sua unidade, origem física ou efeito.

| Item | O que o produto pode afirmar agora | O que fecha a lacuna |
|---|---|---|
| Rotação e MAP | A leitura de rotação e a pressão absoluta do coletor foram corroboradas por fonte OBD separada; as duas fontes não são idênticas nem intercambiáveis. | Repetição com alinhamento temporal, unidades normalizadas e relatório de erro por sessão. |
| Byte 12, temperatura | Não chamar de temperatura do motor. O que mede e a curva numérica são perguntas distintas; a conversão linear e a tabela ainda não foram discriminadas no produto. | Conferência do identificador no original e replay a partir de evidência independente com variação suficiente para separar as duas curvas. |
| Byte 16, temperatura do gás | O código usa a tabela NTC. Implementação de tabela não prova que a leitura já foi calibrada fisicamente; não recuperar a aproximação antiga como autoridade. | Checar rótulo e tabela no original; deixar escala marcada até a comparação independente. |
| Byte 11, bit baixo | O estado geral de combustível e o corte não autorizam batizar isoladamente o bit 0x01. | Rastrear exatamente o consumidor no ProgBase ou repetir em situações que separem as hipóteses. |
| Bytes 30–31 | Valor bruto assinado e apresentação no original são questões separadas da unidade por ciclo. Não confundir associação temporal com comprovação do efeito de alterar um ajuste. | Replay independente com cadência explícita, tolerância registrada e resultados separados de ajuste anti-apagão. |
| Espera do anti-apagão | A interface apresenta milissegundos. Sem prova independente na referência examinada, não declarar a conversão física ou o efeito do número como verificado. | Resolver contradição de documentos com referência do original ou ensaio controlado autorizado; se não houver prova, documentar como bruto. |
| Nível e consumo GNV | Entrada bruta e estimativa de volume não são sinônimos. Um abastecimento não vira curva calibrada. | Evidência repetida em condições distintas, comparação de erro e tratamento explícito de reserva e saturação. |
| Leitura 0x0164 | A recusa registrada se traduz em “—”, não em zero, parâmetro ausente em toda versão nem tentativa alternativa automática. | Documento do original que explique disponibilidade, perfil, firmware ou autenticação permitida, sem sondagem extra nesta unidade. |
| Descoberta de PIDs OBD | O suporte é anunciado pelo veículo, não pelo tamanho do catálogo. Um PID não anunciado permanece indisponível. | Teste de bitmaps por página, com caso negativo; nomear separadamente valores diretos e derivados. Mode 22 permanece fora do escopo. |

## Ordem de trabalho e aceitação

1. Cruzar fonte original, código carregado e evidência por campo, sem correção por palpite.
2. Executar replays e contratos de leitura na nuvem. Cada resultado separa a presença do dado, transformação, unidade e significado exibido.
3. Integrar um recorte de cada vez, com teste focal e revisão. Não importar todo o laboratório, dados brutos de viagem ou alterações de protocolo, calibração e orientação por conveniência.
4. Tratar CI da base em separado: não confundir teste focal verde com aprovação da branch inteira.
5. Qualquer validação no carro só com veículo parado e novo acordo. Não há autorização de escrita, publicação de vídeo/APK ou merge nesta unidade.

Referências versionadas: [contrato de somente leitura](../SOMENTE-LEITURA.md), [escopo OBD](../OBD.md), [checkpoint](../handoff/PENDENTE.md) e `lab/s20-dyno/evidence/2026-11-21-s20-dual-source-semantic-analysis.md` no laboratório remoto indicado acima.
