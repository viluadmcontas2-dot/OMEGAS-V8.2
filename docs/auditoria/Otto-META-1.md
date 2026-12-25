# Otto-META-1 — textos do anti-apagão

Commit `2f035ec`. **Resultado: REPROVADO, volta 1.** A direção está certa: os campos 1 a 4 deixaram de prometer efeito.

## Testes que rodei

`anti-apagao*`, `copy-sem-ambiguidade`, `ferramentas*` e `volta-gasolina*`: 148 testes, 147 passam. Falha só `ferramentas-sem-rolagem` ("não rolam"), como declarado. Sem texto cortado em 1280×720, 800×480 e 640×360.
As expectativas trocadas são justas: seguem as unidades e a 6ª aba decididas no plano.

## Respostas

1. **"A cada 2 voltas" afirma demais? Sim.** Os dois documentos falam de coisas diferentes. `LEIA-ME.md:71` mediu a queda **ao vivo**. `COBERTURA.md:32` fala do **número gravado**, cuja escala é desconhecida. `anti-apagao-quadros-original.md` §4 diz que a central comparar os dois é INFERIDO.
2. **As dicas são seguras? Não** (achado 2).
3. **O leigo entende que é a mesma coisa? Não.** A tela mistura "rpm", "giros" e "rpm por 2 voltas".

## Achados

1. **BLOQUEIA —** `anti-apagao-valores.js:25` ainda diz "1.800 pegaria todos os 20 apagões; 1.600 pega 19". É falso: são 11 apagões e os dois veem 11 (fase 1, A2). Corrigir também o comentário das linhas 19–20.
2. **BLOQUEIA —** as dicas dos campos 1 a 4 mandam tocar em + ou − e, "se o carro piorar", Desfazer. Isso é testar uma proteção às cegas, e o Desfazer volta só um toque. Caso, no campo Rotação máxima: três toques em + levam 1.600 a 1.750; Desfazer volta a 1.700. Trocar por: "Efeito não confirmado no carro. Deixe no valor de fábrica. Para voltar tudo, toque em Restaurar fábrica."
3. **CORRIGIR —** "A central conta em giros, a cada 2 voltas do motor" vira "O programa original mostra este número em giros por ciclo do motor; a escala na central não foi confirmada", trocando "ciclo" pela forma aprovada pelo dono.
4. **CORRIGIR —** usar uma palavra só: "giros", também na leitura ao vivo (`advanced.js:805-810`).
5. **OPCIONAL —** "Folga para não ficar trocando" ainda sugere efeito no nome.
