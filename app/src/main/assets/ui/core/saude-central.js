(function (root) {
  'use strict';
  const ns = root.OmegasUi = root.OmegasUi || {};
  const TRACO = '—';

  // Posição = byte × 8 + bit de STATO_DIAGNOSI. Fonte: docs/evidence/2026-12-25-registro-de-defeitos-da-central.md.
  // [nome, peça com conector ("do/da …") ou null quando é uma condição, não uma peça]. Posição fora da tabela não ganha nome.
  const DEFEITOS = {
    0: ['Injetores de gás', 'dos injetores de gás'],
    1: ['Ligação dos injetores de gasolina', 'dos injetores de gasolina'],
    2: ['Válvula do cilindro de gás', 'da válvula do cilindro de gás'],
    3: ['Válvula do redutor', 'da válvula do redutor'],
    4: ['Sensor de pressão do gás', 'do sensor de pressão do gás'],
    5: ['Sensor de pressão do ar do motor', 'do sensor de pressão do ar do motor'],
    6: ['Sensor de temperatura do gás', 'do sensor de temperatura do gás'],
    7: ['Sensor de temperatura da água', 'do sensor de temperatura da água'],
    8: ['Botão de troca gás e gasolina', 'do botão de troca gás e gasolina'],
    9: ['Marcador de pressão do cilindro', 'do marcador de pressão do cilindro'],
    11: ['Gás frio demais', null],
    13: ['Pressão do gás alta demais', null],
    16: ['Água do motor quente demais', null],
    20: ['Isolamento da baixa pressão', null],
    21: ['Isolamento da alta pressão', null],
    22: ['Pressão baixa', null],
    23: ['Pressão alta demais', null],
    24: ['Leitura estranha da alta pressão', null],
    32: ['Código de falha do motor do carro', null],
  };

  function inteiros(param, quantos) {
    const v = param && param.state === 'OK' && Array.isArray(param.values) ? param.values : null;
    if (!v || (quantos && v.length !== quantos)) return null;
    return v.every(n => Number.isInteger(n) && n >= 0) ? v : null;
  }
  const bytes = (param, quantos) => {
    const v = inteiros(param, quantos);
    return v && v.every(n => n <= 255) ? v : null;
  };
  const bitsLigados = v => v.flatMap((byte, i) => [0, 1, 2, 3, 4, 5, 6, 7].filter(bit => byte & (1 << bit)).map(bit => i * 8 + bit));

  function defeito(posicao, aguaConfirmada) {
    // Sem FLAG_CONF3 com o bit 0x0080 desligado, a posição 7 pode ser outra peça (fluido do protetor de válvulas).
    const conhecido = posicao === 7 && !aguaConfirmada ? null : DEFEITOS[posicao];
    const [nome, peca] = conhecido || [`Defeito nº ${posicao}, sem nome conhecido`, null];
    const oQueFazer = peca ? `Confira o conector e o fio ${peca}.`
      : conhecido ? 'Se continuar, leve o carro a um instalador de GNV.'
        : 'Anote o número e leve o carro a um instalador de GNV.';
    return { posicao, nome, oQueFazer };
  }

  function usoGas(params) {
    const gas = inteiros(params.TEMPO_GAS, 1);
    const gasolina = inteiros(params.TEMPO_BENZINA, 1);
    const soma = gas && gasolina ? gas[0] + gasolina[0] : 0;
    return soma > 0 ? Math.round((100 * gas[0]) / soma) : null;
  }

  function numeroSerie(params) {
    const v = bytes(params.SERIAL_NUMBER);
    const texto = v ? v.filter(n => n >= 32 && n <= 126).map(n => String.fromCharCode(n)).join('').trim() : '';
    return texto || null;
  }

  function resumo(params) {
    const p = params || {};
    const stato = bytes(p.STATO_DIAGNOSI, 5);
    const abil = bytes(p.ABIL_DIAGNOSI, 5);
    const verificadas = abil ? bitsLigados(abil).length : null;
    const base = { verificadas, usoGasPct: usoGas(p), serie: numeroSerie(p) };
    if (!stato) return { estado: 'desconhecido', titulo: TRACO, texto: 'A central ainda não informou os defeitos.', defeitos: [], ...base };
    const conf3 = inteiros(p.FLAG_CONF3);
    const aguaConfirmada = !!conf3?.length && !(conf3[0] & 0x0080);
    const defeitos = bitsLigados(stato).map(posicao => defeito(posicao, aguaConfirmada));
    if (!defeitos.length) {
      const texto = verificadas === null ? '' : `A central vigia ${verificadas} ${verificadas === 1 ? 'item' : 'itens'}.`;
      return { estado: 'sem_defeito', titulo: 'Nenhum defeito guardado', texto, defeitos, ...base };
    }
    const titulo = defeitos.length === 1 ? '1 defeito guardado' : `${defeitos.length} defeitos guardados`;
    return { estado: 'com_defeito', titulo, texto: defeitos.map(d => d.nome).join(' · '), defeitos, ...base };
  }

  ns.SaudeCentral = { resumo };
})(typeof window !== 'undefined' ? window : globalThis);
