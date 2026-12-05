#!/bin/sh
set -eu
PLAN="$(dirname -- "$0")/../docs/lab/PLANO-ATUAL.md"
[ -f "$PLAN" ] || { echo 'FALHA PLANO-ATUAL.md ausente' >&2; exit 1; }
sed -n 's/^Tarefa atual: /Tarefa atual: /p; s/^Última decisão do dono: /Última decisão do dono: /p; s/^O que está rodando: /O que está rodando: /p; s/^O que está bloqueado: /O que está bloqueado: /p; s/^Próxima ação: /Próxima ação: /p' "$PLAN"
