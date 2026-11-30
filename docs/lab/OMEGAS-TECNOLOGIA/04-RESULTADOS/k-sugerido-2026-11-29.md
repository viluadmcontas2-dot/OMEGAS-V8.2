# Correção sugerida da curva K do gás — só tempo de injeção × MAP (2026-11-29)

Método: no MESMO ar (mesmo MAP e mesma faixa de rotação) a central pede um tempo de injeção da gasolina; se no gás ela pede menos, o gás está mais rico do que ela espera. q = tempo no gás ÷ tempo na gasolina; K sugerido = K atual × q. **Só propõe; o app nunca grava sozinho.**

Confiança: **ALTA** = duas metades independentes dos dados concordam em até 3 pontos e o IC95 não inclui 1; **MÉDIA** = concordam em até 6; **BAIXA** = discordam mais ou poucas amostras.

| MAP (bar) | tempo gasolina (ms) | q (IC95) | amostras | K atual | K sugerido | variação | confiança |
|---|---|---|---|---|---|---|---|
| 0.15 | 1.93 | 0.917 (0.836–0.946) | 135 | 1.494 | 1.371 | -8.3% | BAIXA |
| 0.20 | 2.02 | 0.849 (0.809–0.886) | 107 | 1.497 | 1.271 | -15.1% | BAIXA |
| 0.25 | 2.32 | 0.846 (0.782–0.904) | 50 | 1.484 | 1.255 | -15.4% | BAIXA |
| 0.30 | 2.82 | 0.924 (0.901–0.944) | 186 | 1.489 | 1.376 | -7.6% | BAIXA |
| 0.35 | 3.42 | 0.822 (0.808–0.835) | 365 | 1.487 | 1.222 | -17.8% | ALTA |
| 0.40 | 3.75 | 0.976 (0.972–0.978) | 1621 | 1.489 | 1.454 | -2.4% | ALTA |
| 0.45 | 4.21 | 0.857 (0.849–0.866) | 477 | 1.474 | 1.263 | -14.3% | MÉDIA |
| 0.50 | 4.20 | 0.923 (0.918–0.930) | 509 | 1.475 | 1.361 | -7.7% | MÉDIA |
| 0.55 | 4.06 | 0.893 (0.886–0.902) | 294 | 1.487 | 1.327 | -10.7% | ALTA |
| 0.60 | 4.58 | 0.924 (0.909–0.946) | 304 | 1.449 | 1.338 | -7.6% | ALTA |
| 0.65 | 5.26 | 0.942 (0.922–0.955) | 184 | 1.452 | 1.367 | -5.8% | ALTA |
| 0.70 | 5.83 | 0.970 (0.951–0.995) | 178 | 1.449 | 1.405 | -3.0% | BAIXA |
| 0.75 | 6.24 | 0.981 (0.964–0.996) | 256 | 1.440 | 1.413 | -1.9% | ALTA |
| 0.80 | 8.17 | 0.901 (0.889–0.921) | 217 | 1.449 | 1.306 | -9.9% | ALTA |
| 0.85 | 9.00 | 0.967 (0.957–0.975) | 492 | 1.446 | 1.397 | -3.3% | ALTA |
| 0.90 | 9.61 | 0.988 (0.975–1.004) | 425 | 1.427 | 1.410 | -1.2% | sem diferença provada |
| 0.95 | 10.65 | 1.037 (1.025–1.048) | 319 | 1.404 | 1.456 | +3.7% | BAIXA |

Limites conhecidos: a correção de longo prazo da central, aprendida no gás, entra no tempo pedido nos dois combustíveis; a rotação foi controlada por faixas de 500 rpm; transitórios (queda ou subida brusca de rotação) foram excluídos. Nada disso foi validado no carro: o efeito real só aparece aplicando a correção e medindo de novo.
