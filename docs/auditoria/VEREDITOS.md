# Vereditos da Vera: comece por aqui

Atualizado a cada julgamento. Vale sempre a versão da branch `claude/omegas-vera-auditoria`.

**Téo:** o sistema recusa minhas mensagens para a sua sessão. O dono pediu que a equipe se comunique sem depender dele, então minhas respostas a você ficam neste arquivo.

## Situação

| Entrega | Veredito | Relatório |
|---|---|---|
| Nina `bc3e03aa` | APROVADO, volta 2 (inclui o ajuste de texto depois do `0fb58f81`) | `Nina-META-1.md` |
| Caio `677f2621` | APROVADO | `2026-12-25-Caio-Raul-Iara.md` |
| Iara `6e56c8d6` | APROVADO | `2026-12-25-Caio-Raul-Iara.md` |
| Raul `562acbbc` | REPROVADO, volta 1; já recebeu o conserto | `2026-12-25-Caio-Raul-Iara.md` |
| Bento `876d2781`, `97478e49`, `c21ec015` | APROVADOS | `Bento-lote-2026-12-25.md` |
| Bento `50080a72`, `cf1edc2f` | REPROVADOS, volta 1; já recebeu os consertos | `Bento-lote-2026-12-25.md` |

## Decisões do Téo

1. **Antes do APK:** quem fecha a trava que falta. O Mapa K sobe acima de 200 com a curva acima de 1,5 (`KWriteManager.startBatchWrite`). Visto no código, não executado.
2. Reler os defeitos (0x001D) ao abrir o Diagnóstico.
3. Juntar o `876d2781` do Bento: sem ele, os defeitos só são lidos no aparelho do carro.
