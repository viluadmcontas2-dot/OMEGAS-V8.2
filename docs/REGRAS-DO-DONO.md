# Regras permanentes do dono (OMEGAS) — fonte canônica

Vale em toda sessão neste repositório. O gancho `.claude/hooks/regras-do-dono.txt` só aponta para cá; o contrato curto está em `AGENTS.md`.
Branch canônica: `OMEGASCANONICO` (padrão do GitHub). Estado vivo: `docs/handoff/PENDENTE.md`.

## 1. Mandato do dono (2026-12-05) — vence qualquer documento antigo

- **Missão:** fechar o OMEGAS 8.2 como o app de regulagem e performance de GNV mais eficiente, autônomo e inteligente que existe, e o mais fácil de usar para um leigo. Escopo de features fechado: consolidar, auditar, corrigir, refinar com evidência, adaptar a todas as telas e provar.
- **Preferências antigas de UI e de processo estão REVOGADAS.** Telas existentes (AutoCal, Refino, Ajuste local, Ajuste global, Ferramentas) podem ser refeitas, a navegação reorganizada, os botões reposicionados. Testes focados podem rodar localmente; a CI remota no SHA continua sendo a prova final.
- Onde qualquer arquivo do repositório (incluindo `docs/handoff/CONTEXTO-DO-DONO.md`, `docs/produto/lacunas-por-tela.md`, `docs/handoff/PENDENTE.md` e testes antigos) disser o contrário, este mandato vence. Esses arquivos são CONTEXTO e EVIDÊNCIA, não restrição de UI.

## 2. Travas que NÃO caem (segurança do motor e verdade do dado)

1. O app nunca grava sozinho. Escrita = toque do usuário + ACK da central + leitura de volta.
2. Curva K entre 0,8 e 1,8. Mapa K acima de 200 ⇒ K ≤ 1,5.
3. Reset nunca pausa o aprendizado (`reset-nunca-pausa-aprendizado`). Reset completo (`RESET_ALL`) não é exposto.
4. Desconhecido = "—", nunca 0. "Gravado" só com leitura de volta igual.
5. Erro de transporte ≠ erro da central. Decisão por evidência, nunca por relógio.
6. **Comprovar, não esconder (dono, 2026-12-05).** Nenhuma hipótese é apresentada como fato. Todo número ou efeito que aparece na tela é comprovado (medido no fio, lido do código original, ou calculado de dado medido) ou tem a fonte e o grau de certeza escritos em linguagem simples. O objetivo é comprovar o que falta, não apagar: o app e o código se autoexplicam, com texto objetivo, didático e claro para leigo.

Cada trava tem teste (a 6 vale por revisão de texto). Mudar trava só com ordem escrita do dono.

## 3. Como trabalhar

- **Critério de decisão:** menos toques > menos ida-e-volta > mais clareza para o leigo > estética. Na dúvida entre bonito e rápido, escolha rápido.
- **Autoexplicação:** cada função do app explica o que faz e o efeito de aumentar/diminuir, em linguagem leiga ("central", "giros do motor", sem sigla solta), para alguém que não sabe nada de GNV usar sem ajuda.
- **Lógica:** evidência → RED → correção mínima → GREEN → revisão do diff → CI remota no SHA, com EV-id em `docs/progbase/evidencias/INDEX.json`. Marcas OBS-FIO, OBS-COD, DERIVADO, INFERIDO, DESCONHECIDO. Hipótese nunca aparece na tela, nem rotulada (trava 6).
- **Tela:** toda mudança leva PNG antes/depois no PR. Multiresolução só paisagem: 640/740/780/915×360–412, 800×480, 1024×600, 1280×720 e ultrawide (1920×720, 1920×1080, 2560×1080). Sem corte, sem rolagem horizontal, safe-area respeitada, PNG por rota × viewport em `docs/fechamento/resolucoes/`.
- **Graphify:** `graphify query "<termo>"` antes de varrer código quando disponível; achado novo vira nó com EV-id.
- **Paralelo:** agentes só com arquivos disjuntos, um PR por lote, com SHA, motivo, teste e pendência no corpo.
- **Cota acabando:** atualizar `docs/handoff/PENDENTE.md` com o próximo passo exato antes de parar.
- **APK:** zero APK durante a missão. No fim: prévias PNG + `docs/fechamento/RELATORIO-FINAL.md` com prova item a item; o dono aprova e só então roda `.github/workflows/apk.yml`.
