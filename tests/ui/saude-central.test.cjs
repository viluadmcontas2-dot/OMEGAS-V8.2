'use strict';
// Saúde da central em português (Tarefa 4). Nomes por posição: docs/evidence/2026-12-25-registro-de-defeitos-da-central.md.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const UI = path.resolve(__dirname, '../../app/src/main/assets/ui');

function load(bridgeParams) {
  const window = {};
  if (bridgeParams) window.OmegasAutoCal = { getAdvancedParams: () => JSON.stringify({ ok: true, params: bridgeParams }) };
  const ctx = { window, console };
  for (const f of ['core/saude-central.js', 'components/painel-derivado.js']) {
    vm.runInNewContext(fs.readFileSync(path.join(UI, f), 'utf8'), ctx);
  }
  return window.OmegasUi;
}
const ok = values => ({ state: 'OK', values });
const resumo = p => JSON.parse(JSON.stringify(load().SaudeCentral.resumo(p)));
const stato = values => resumo({ STATO_DIAGNOSI: ok(values) });

test('sem defeito: diz quantos itens a central vigia', () => {
  const r = resumo({ STATO_DIAGNOSI: ok([0, 0, 0, 0, 0]), ABIL_DIAGNOSI: ok([49, 3, 160, 0, 0]) });
  assert.equal(r.estado, 'sem_defeito');
  assert.equal(r.titulo, 'Nenhum defeito guardado');
  assert.equal(r.texto, 'A central vigia 7 itens.');
  assert.equal(r.verificadas, 7);
  assert.deepEqual(r.defeitos, []);
});

test('sem ABIL_DIAGNOSI a frase dos itens vigiados some', () => {
  const r = stato([0, 0, 0, 0, 0]);
  assert.equal(r.texto, '');
  assert.equal(r.verificadas, null);
});

test('posição 4 = sensor de pressão do gás, com o que fazer', () => {
  const r = stato([16, 0, 0, 0, 0]);
  assert.equal(r.estado, 'com_defeito');
  assert.equal(r.titulo, '1 defeito guardado');
  assert.deepEqual(r.defeitos, [{ posicao: 4, nome: 'Sensor de pressão do gás', oQueFazer: 'Confira o conector e o fio do sensor de pressão do gás.' }]);
});

test('posição sem nome nunca ganha nome inventado', () => {
  const r = stato([0, 0, 2, 0, 0]);
  assert.equal(r.defeitos[0].posicao, 17);
  assert.equal(r.defeitos[0].nome, 'Defeito nº 17, sem nome conhecido');
});

test('vários defeitos: título no plural', () => {
  const r = stato([1, 0, 0, 0, 1]);
  assert.equal(r.titulo, '2 defeitos guardados');
  assert.deepEqual(r.defeitos.map(d => d.posicao), [0, 32]);
});

test('posição 7 só é "temperatura da água" com FLAG_CONF3 lido e bit 0x0080 desligado', () => {
  const nome = conf => resumo({ STATO_DIAGNOSI: ok([128, 0, 0, 0, 0]), ...(conf ? { FLAG_CONF3: conf } : {}) }).defeitos[0].nome;
  assert.equal(nome(ok([32, 0])), 'Sensor de temperatura da água');
  for (const conf of [null, ok([128 + 32, 0]), { state: 'NAK', values: [32, 0] }, ok([])]) assert.equal(nome(conf), 'Defeito nº 7, sem nome conhecido');
});

test('leitura recusada, faltando ou torta = desconhecido e "—"', () => {
  const casos = [undefined, {}, { STATO_DIAGNOSI: { state: 'NAK', values: null } },
    { STATO_DIAGNOSI: { state: 'NAK', values: [0, 0, 0, 0, 0] } }, { STATO_DIAGNOSI: ok([0, 0, 0, 0]) },
    { STATO_DIAGNOSI: ok([0, 0, 0, 0, 256]) }, { STATO_DIAGNOSI: ok([0, 0, 0, 0, '0']) }, { STATO_DIAGNOSI: ok(null) }];
  for (const p of casos) {
    const r = resumo(p);
    assert.equal(r.estado, 'desconhecido', JSON.stringify(p));
    assert.equal(r.titulo, '—');
    assert.deepEqual(r.defeitos, []);
  }
});

test('uso do gás: proporção, nunca horas; soma zero ou sem leitura = null', () => {
  const uso = (g, b) => resumo({ TEMPO_GAS: ok([g]), TEMPO_BENZINA: ok([b]) }).usoGasPct;
  assert.equal(uso(3031, 548), 85);
  assert.equal(uso(0, 0), null);
  assert.equal(resumo({ TEMPO_GAS: ok([10]) }).usoGasPct, null);
  assert.equal(resumo({ TEMPO_GAS: ok([10]), TEMPO_BENZINA: { state: 'NAK', values: null } }).usoGasPct, null);
});

test('o resumo só devolve o que a tela usa', () => {
  assert.deepEqual(Object.keys(resumo({ SERIAL_NUMBER: ok([65, 66]) })).sort(), ['defeitos', 'estado', 'texto', 'titulo', 'usoGasPct', 'verificadas']);
});

test('"contas da viagem": certeza em palavras, sem código nem "ciclo"', () => {
  const itens = [
    { rotulo: 'Retomada', valor: '40', unidade: 'rpm/ciclo', status: 'MEDIDO', detalhe: 'Última retomada.' },
    { rotulo: 'Temperatura do gás', valor: '31', unidade: '°C', status: 'INDICIO', detalhe: 'Tabela da central. O cru menos 20 não é usado.' },
    { rotulo: 'Torque', valor: null, unidade: 'Nm', status: 'ABERTO' },
    { rotulo: 'Leitura 0x0164', valor: null, unidade: '', status: 'ABERTO', detalhe: 'A central recusa esta leitura.' },
  ];
  for (const live of [null, { painel: { itens } }]) {
    const texto = load().PainelDerivado.html(live, {}).replace(/<[^>]*>/g, ' ');
    assert.doesNotMatch(texto, /INDÍCIO|INDICIO|ABERTO|MEDIDO|0x[0-9A-F]|ciclo|\bcru\b/);
  }
  const html = load().PainelDerivado.html({ painel: { itens } }, {});
  assert.deepEqual([...html.matchAll(/class="derivado-status">([^<]*)</g)].map(m => m[1]), ['comprovado', 'estimativa', 'ainda não sei']);
  assert.match(html, /giros/);
});

test('"Tudo que a central informa": recolhida, com valor real ou "—", sem a lista de nomes sem valor', () => {
  const ui = load();
  const html = ui.PainelDerivado.html(null, { STATO_DIAGNOSI: ok([0, 0, 0, 0, 0]), RIF_GIRI: { state: 'NAK', values: null } });
  assert.match(html, /<details class="derivado-nomes"[^>]*>\s*<summary>Tudo que a central informa<\/summary>/);
  assert.doesNotMatch(html, /<details[^>]* open/);
  assert.match(html, /<b>STATO_DIAGNOSI<\/b> <span>0, 0, 0, 0, 0<\/span>/);
  assert.match(html, /<b>RIF_GIRI<\/b> <span>—<\/span>/);
  assert.doesNotMatch(html, /Catálogo de leituras|ainda não nomeava/);
});

test('sem os parâmetros no argumento, lê o que a ponte já tem', () => {
  const html = load({ TIPO_LAMBDA: ok([2]) }).PainelDerivado.html(null);
  assert.match(html, /<b>TIPO_LAMBDA<\/b> <span>2<\/span>/);
});

test('texto hostil é escapado', () => {
  const evil = '<img src=x onerror=alert(1)>';
  const html = load().PainelDerivado.html(null, { [evil]: ok([evil]) });
  assert.doesNotMatch(html, /<img/);
  assert.match(html, /&lt;img/);
});

test('o catálogo duplicado saiu e o módulo novo é carregado antes da tela', () => {
  assert.equal(fs.existsSync(path.join(UI, 'core/catalogo-leitura.js')), false);
  const index = fs.readFileSync(path.join(UI, 'index.html'), 'utf8');
  assert.doesNotMatch(index, /catalogo-leitura/);
  assert.ok(index.indexOf('core/saude-central.js') > 0 && index.indexOf('core/saude-central.js') < index.indexOf('screens/diagnostico.js'));
});
