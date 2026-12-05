# Ômegas: fluxo de integração e evidência de leitura

## Uma branch de integração, não uma nova versão no carro

- `OMEGASCANONICO` é referência. Compare o HEAD remoto antes de integrar ou promover.
- `cursor/fechar-82-leitura-responsivo-35d2` é a base de produto desta rodada. Sua diferença para a canônica inclui código nativo e não é só visual.
- `doni/integracao-omegas-20261202` reúne UI responsiva, auditoria somente de leitura e remoção de três cópias de imagem idênticas. Os logs originais e as branches de origem permanecem intactos.
- Promover só com diff revisado, grafo em dia e CI do mesmo commit. Antes de promover a base nativa, comparar explicitamente os bloqueios de gravação, reset e atuação. Não pressupor que um teste em Chromium seja prova de Android físico.
- Não apagar branches com PR ativa ou evidência exclusiva. Uma branch com ponta idêntica a uma cópia em `arquivo/` só vira candidata se nenhuma PR, referência ou histórico de trabalho depender do nome.

## Trilhas e limites

| Trilha | Entrada | Saída e trava |
|---|---|---|
| Evidência do veículo | Capturas já gravadas e fixtures sintéticas | Classificar leitura direta, valor derivado, resposta bruta e ausência. Não enviar comandos ao carro. |
| Reversa do Programa Windows | Cópia identificada de ProgBase, manual, formas e decompilação | Mapear comportamento do host e separar o que depende de firmware. |
| UI | Navegador, dados simulados e dimensões do dispositivo | Teste de geometria e navegação; checagem no telefone em sessão separada, sem central real. |
| Integração | Branch isolada, mudanças comprovadas, CI | Atualizar registro e só então decidir promoção. Não instalar no aparelho operacional como parte da CI. |

Para retomar: confirme o modelo e o identificador do dispositivo, não o nome improvisado no conector. Prefira a sessão autorizada existente; não ative rede de depuração, pareamento ou outra configuração em segundo plano sem identificar a máquina e a sessão. A conexão deve ser recuperável, não presumida permanente.

## Anti-apagão: cinco campos e limites da prova

A existência de cinco controles no ProgBase é confirmada; a posição no vetor, o rótulo, a unidade física e o efeito não são a mesma prova. A interface deve preservar os cinco campos sem sobreposição, sem transformar hipóteses em instruções de ajuste.

O arquivo verificado de ProgBase tem SHA-256 `8a2d297c8c21ff3b4f7a47f7fe64593b0fec9014dd938bd91022dc0c68ac36f4`. Em 18 entradas numéricas emuladas das rotinas originais de leitura e conversão, empates foram arredondados para longe de zero (por exemplo, 0,5 → 1 e −0,5 → −1). É prova da conversão numérica nessa versão do programa, não do parser textual, idioma, limites do formulário nem efeito no carro. A rotina do indicador de variação lê uma palavra com sinal; isso não prova qual janela temporal o firmware usa.

Outros exames: [matriz de evidências MP48/OBD](auditoria-semantica-s20-2026-12-02.md) e [contrato de somente leitura](../SOMENTE-LEITURA.md).

## Checkpoint de cada rodada

Registrar: HEAD de origem e destino; arquivos alterados; teste que falhava antes; teste que passou depois; lacunas ainda abertas; possibilidade de voltar à versão anterior sem tocar no carro. Guardar dados brutos e capturas pessoais fora de branches públicas.

## Contratos para o próximo recorte OBD

- Página de suporte anunciada, resposta de um sensor e quantidade de sensores decodificados são coisas distintas. Não somar bitmaps ao total de sensores.
- O rótulo `monitorStatus` da leitura 0101 atualmente descreve uma resposta de quatro bytes usando só o primeiro. É necessário decidir a representação sem perder B–D nem apagar o bruto. Teste mínimo: dois payloads com mesmo A e B–D diferentes, mais resposta truncada; nunca mapear isso para “sem falhas”.
- PID com resposta bruta válida não é sinônimo de PID decodificado. Não inventar nome ou unidade para 0193 até haver definição e verificação compatíveis.
