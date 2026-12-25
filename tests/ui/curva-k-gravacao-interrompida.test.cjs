// Gravação da Curva K interrompida: a tela diz o que ficou gravado, oferece Desfazer por toque (nunca sozinha)
// e, sem releitura, não mostra valor antigo como atual. E o aviso de "toda em 1,0" quando a curva está longe de 1,0.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const ui = path.resolve(__dirname, '../../app/src/main/assets/ui');
const source = fs.readFileSync(path.join(ui, 'screens/curve.js'), 'utf8');

function harness() {
  const nodes = new Map();
  const node = id => {
    const listeners = {};
    const children = new Map();
    return {
      id, textContent: '', innerHTML: '', value: '', disabled: false, hidden: false, dataset: {}, style: {}, className: '',
      classList: { add() {}, remove() {}, toggle() {}, contains: () => false },
      addEventListener(type, fn) { listeners[type] = fn; },
      click() { listeners.click?.(); },
      querySelector(sel) { if (!children.has(sel)) children.set(sel, node(sel)); return children.get(sel); },
      querySelectorAll: () => [],
    };
  };
  const document = {
    getElementById(id) { if (!nodes.has(id)) nodes.set(id, node(id)); return nodes.get(id); },
    querySelector: () => node('root'),
    querySelectorAll: () => [],
  };
  const context = { document, console };
  context.globalThis = context;
  context.window = context;
  vm.runInNewContext(source, context);
  const writes = [];
  const reads = [];
  let operation = { busy: false, state: 'IDLE', ok: true };
  let readOk = true;
  const api = {
    curveBackups: () => [],
    startCurveRead: () => { reads.push(1); return readOk ? { ok: true, started: true } : { ok: false, error: 'USB desconectado' }; },
    curveOperation: () => operation,
    writeCurve: (points, reason) => { writes.push({ points: JSON.parse(JSON.stringify(points)), reason }); return { ok: true, started: true }; },
  };
  const store = { state: { curve: {} }, get() { return this.state; }, patch(p) { Object.assign(this.state, p); } };
  const screen = new context.OmegasUi.CurveScreen(store, api);
  const notice = () => document.getElementById('curveSuggestionFocus');
  const shown = () => (notice().hidden ? '' : notice().innerHTML);
  return {
    screen, writes, reads, notice, shown,
    undo: () => notice().querySelector('[data-curve-undo]'),
    reset: () => document.getElementById('curveResetButton'),
    setReadOk(v) { readOk = v; },
    finish(next) { operation = next; screen.poll(); },
  };
}

const curve = raws => ({
  busy: false, ok: true, state: 'COMPLETED',
  points: Array.from({ length: 30 }, (_, i) => ({ index: i, petrolMs: i + 1, factorRaw: raws[i] ?? 16384, factor: (raws[i] ?? 16384) / 16384 })),
});
const attempted = [3, 5, 7].map(index => ({ index, currentRaw: 16384, targetRaw: 18000 }));
const failed = details => ({ busy: false, ok: false, state: 'CURVE_WRITE_FAILED', message: 'x', details: { points: attempted, ...details } });

function interrupted(h, details) {
  h.screen.writing = true;
  h.finish(failed(details));
}

test('gravou só uma parte: diz em palavras simples e Desfazer volta pelo mesmo caminho, só no toque', () => {
  const h = harness();
  interrupted(h, { readbackKnown: true, partial: true, written: [3, 5], pending: [7] });
  h.finish(curve({ 3: 18000, 5: 18000 }));
  assert.match(h.shown(), /Gravei só uma parte: 2 de 3\. Veja o que ficou na central\./);
  assert.equal(h.writes.length, 0, 'o app nunca desfaz sozinho');
  h.undo().click();
  assert.deepEqual(h.writes[0].points, [3, 5].map(index => ({ index, currentRaw: 18000, targetRaw: 16384 })));
  h.undo().click();
  assert.equal(h.writes.length, 1, 'toque duplo não grava duas vezes');
  h.finish({ busy: false, ok: true, state: 'BATCH_CONFIRMED', readbackValid: true });
  h.finish(curve({}));
  assert.equal(h.shown(), '', 'desfeito e conferido: o aviso some');
});

test('cabo solto: não sei o que ficou gravado, sem curva antiga na tela; ao reconectar, lê e então oferece Desfazer', () => {
  const h = harness();
  h.screen.data = curve({});
  h.setReadOk(false);
  interrupted(h, { readbackKnown: false, partial: true });
  assert.match(h.shown(), /Não sei como ficou na central\. Reconecte o cabo para eu conferir\./);
  assert.doesNotMatch(h.shown(), /data-curve-undo/);
  assert.equal(h.screen.data, null, 'valor antigo não fica como atual');
  assert.equal(h.reset().disabled, true);
  h.setReadOk(true);
  h.screen.autoSync(true);
  h.finish(curve({ 3: 18000 }));
  assert.match(h.shown(), /Gravei só uma parte: 1 de 3\./);
  assert.equal(h.writes.length, 0);
});

test('Desfazer que também falha continua apontando para o valor de antes da primeira gravação', () => {
  const h = harness();
  interrupted(h, { readbackKnown: true, partial: true });
  h.finish(curve({ 3: 18000, 5: 18000 }));
  h.undo().click();
  h.finish({ busy: false, ok: false, state: 'CURVE_WRITE_FAILED', details: { readbackKnown: true, points: [{ index: 3, currentRaw: 18000, targetRaw: 16384 }] } });
  h.finish(curve({ 5: 18000 }));
  h.undo().click();
  assert.deepEqual(h.writes[1].points, [{ index: 5, currentRaw: 18000, targetRaw: 16384 }]);
});

test('releitura igual ao antes: "continua como antes", sem Desfazer', () => {
  const h = harness();
  interrupted(h, { readbackKnown: false });
  h.finish(curve({}));
  assert.match(h.shown(), /A gravação falhou\. A central continua como antes\./);
  assert.doesNotMatch(h.shown(), /data-curve-undo/);
});

test('releitura igual ao alvo depois de ficar sem resposta: "Gravado"', () => {
  const h = harness();
  interrupted(h, { readbackKnown: false });
  h.finish(curve({ 3: 18000, 5: 18000, 7: 18000 }));
  assert.match(h.shown(), /Gravado/);
  assert.doesNotMatch(h.shown(), /data-curve-undo/);
});

test('valor que não é nem o antes nem o novo conta como mistura e aparece na tela', () => {
  const h = harness();
  interrupted(h, { readbackKnown: true });
  h.finish(curve({ 5: 24576 }));
  assert.match(h.shown(), /Gravei só uma parte: 0 de 3\./);
  assert.match(h.shown(), /Ponto 6: 1,500/);
});

test('app fechado e reaberto: a leitura traz o que ficou pendente e a tela avisa, sem gravar', () => {
  const h = harness();
  h.screen.startRead();
  h.finish({ ...curve({ 3: 18000 }), interrupted: { points: attempted } });
  assert.match(h.shown(), /Gravei só uma parte: 1 de 3\./);
  assert.equal(h.writes.length, 0);
});

test('"toda em 1,0": desligado sem curva lida; aviso só com a curva longe de 1,0', () => {
  const h = harness();
  assert.equal(h.reset().disabled, true);
  assert.match(h.reset().innerHTML, /curva não lida/);
  h.screen.startRead();
  h.finish(curve({ 3: 18000 }));
  assert.equal(h.reset().disabled, false);
  assert.equal(h.reset().innerHTML, 'Curva K toda em 1,0');
  h.screen.startRead();
  h.finish(curve({ 3: 24576 }));
  assert.match(h.reset().innerHTML, /pode desligar o gás/);
});

test('Desfazer recusado pela trava: o motivo aparece no aviso e o pedido não se perde', () => {
  const h = harness();
  interrupted(h, { readbackKnown: true });
  h.finish(curve({ 3: 18000 }));
  h.undo().click();
  h.finish({ busy: false, ok: false, state: 'CURVE_WRITE_FAILED', message: 'Não desfiz: o Mapa K tem valor acima de 200. Baixe o mapa primeiro.', details: {} });
  h.finish(curve({ 3: 18000 }));
  assert.match(h.shown(), /Não desfiz: o Mapa K tem valor acima de 200/);
  h.undo().click();
  assert.equal(h.writes.length, 2);
});

test('curva que mudou fora do lote (outra central): sem Desfazer e sem "gravei só uma parte"', () => {
  const h = harness();
  h.screen.startRead();
  h.finish({ ...curve({ 3: 18000, 10: 18000 }), interrupted: { points: attempted, curveChanged: true } });
  assert.match(h.shown(), /A curva mudou desde a gravação que parou\. Confira antes de mexer\./);
  assert.doesNotMatch(h.shown(), /data-curve-undo|Gravei só uma parte/);
  assert.equal(h.writes.length, 0);
});

test('app aberto, cabo trocado para outra central: a releitura tira o Desfazer que estava na memória', () => {
  const h = harness();
  interrupted(h, { readbackKnown: false, partial: true });
  h.finish({ ...curve({ 10: 18000 }), interrupted: { points: attempted, curveChanged: true } });
  assert.match(h.shown(), /A curva mudou desde a gravação que parou/);
  assert.doesNotMatch(h.shown(), /data-curve-undo/);
});
