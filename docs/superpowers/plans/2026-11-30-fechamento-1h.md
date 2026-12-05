# Fechamento em 1h — Implementation Plan
> For agentic workers: use superpowers:executing-plans. Linha de chegada: 22:05 (relogio do S20). Spec: docs/lab/ESCOPO-DO-DONO-2026-11-30.md

**Goal:** sessoes reproduziveis + todas as contas do Car Scanner no codigo + torque/potencia gas x gasolina + artefato final (Documents do S20 e GitHub).
**Architecture:** Oppo grava MP48+OBD no mesmo arquivo (mesmo relogio). S20 coleta, empacota em bundle com manifesto e reproduz offline. Calculos em Kotlin puro (sem Android) com testes JUnit; KB em JSON.
**Tech Stack:** Python stdlib, Kotlin, adb, agent-delegate.

## Global Constraints
- ECU somente leitura. Nunca escrever na central. Sem Mode 22. Sem tocar controles do app. Sem VIN em nada copiado.
- Numero com n, intervalo e prova (MEDIDO/INDICIO/ABERTO). Sem suposicao no artefato.
- Todas as contas do Car Scanner ficam no codigo, usadas ou nao.
## Review Focus
1. Sessao sem hora real/relogio quebrado -> replay deve avisar, nao inventar.
2. Entrada nula/rpm 0/velocidade 0 -> sem divisao por zero (l/100km = "—").
3. Linha truncada no log -> descartada e contada.

### Task 1: Gravador reproduzivel e coleta automatica
Files: tools/lab/sessao_bundle.py, tools/lab/replay.py, tools/lab/test_sessao_bundle.py
Produces: `sessao_bundle.py <pasta_coleta> <saida>` -> pasta com raw/, meta.json (aparelho, versao do app, frames n, lacunas, relogio), MANIFESTO.sha256; `replay.py <bundle>` recalcula resumo (rpm, MAP, gas/pedido, n, intervalo) e imprime OK/FALHA igual ao original.
- [ ] teste: bundle de um .ndjson sintetico com linha truncada -> descartada e contada em meta.json; replay reproduz mesmos totais
- [ ] implementar; rodar nos dados reais de ~/omegas-lab/cross/vivo

### Task 2: Catalogo de todas as contas do Car Scanner
Files: app/src/main/java/com/omegas/prohub/calc/CarScannerCalcs.kt, docs/lab/CALCULOS-CAR-SCANNER.json, app/src/test/java/com/omegas/prohub/calc/CarScannerCalcsTest.kt, tools/lab/ajuste_car_scanner.py
Produces: funcoes puras para cada sensor derivado (ids 229,230,231,232,233,234,235,236,237,238,240,630-634,804,900,913-920): consumo l/h, l/100km, combustivel usado, preco, boost, torque, potencia, aceleracao, medias, distancias; JSON com formula, entradas, coeficientes ajustados, R2, n e nivel de prova.
- [ ] teste: casos sinteticos conhecidos + zero/velocidade 0
- [ ] ajustar formulas contra carscanner/live/ultima_sessao.brc (parse_cs.py) e registrar R2

### Task 3: Torque/potencia gas x gasolina
Files: tools/lab/torque_gas_gasolina.py, docs/lab/TORQUE-GAS-GASOLINA.md
- [ ] usar sessoes com ambos os combustiveis; sem dados de um combustivel -> tabela marca "sem dados"

### Task 4: Artefato final
Files: ~/Documents/OMEGAS-TECNOLOGIA/ (S20 /sdcard/Documents) e branch lab/obd-crossref no GitHub
- [ ] indice, dossie, bundles, catalogo, scripts, manifesto; sem VIN

### Task 5: Vigia
- [ ] a cada 6 min: status dos jobs, coletor vivo, escopo respeitado
