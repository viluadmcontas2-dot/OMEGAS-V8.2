'use strict';
// Plano de fechamento, Tarefa 5: Baixa / Média / Alta no anti-apagão e na volta para gasolina. UM toque grava pelo mesmo caminho de
// sempre (quadro por campo alterado, ACK, leitura de volta, Desfazer); os números finos ficam em "Ajuste fino", recolhido.
const test = require('node:test');
const assert = require('node:assert/strict');
const T = require('./helpers/browser.cjs');
const U = require('./helpers/ux-cenarios.cjs');

const skip = T.skipReason() || false;
let browser;
test.before(async () => { if (!skip) browser = await T.launch(); });
test.after(async () => { if (browser) await browser.close(); });

const VPS = { '640x360': { width: 640, height: 360 }, '800x480': { width: 800, height: 480 }, '1280x720': { width: 1280, height: 720 } };
const PADRAO = { width: 1280, height: 720 };
const FRASE_PRESSAO = 'Compare com PRESS. dif. no topo. Segundo o manual, é ela que conta; neste carro ainda não foi confirmado.';
const nivel = id => `#toolAdvanced [data-nivel="${id}"]`;
const volta = id => `#toolAdvanced [data-volta-nivel="${id}"]`;
const marcado = page => page.locator('#toolAdvanced .nivel[aria-pressed="true"]').allInnerTexts();
const status = page => page.locator('#toolAdvanced .grp-status').innerText();
const pedidosVolta = page => page.evaluate(() => window.__pedidos);

/** A bancada não emula os 30 quadros da tabela de pressão (provados no JUnit). Aqui a ponte responde no lugar dela e
 *  guarda o pedido: o que se prova na tela é que o toque usa o mesmo `applyVoltaGasolina` de sempre, com o pedido exato. */
const pontePressao = page => page.evaluate(() => {
  window.__pedidos = [];
  let status = { state: 'IDLE' }; let antes = null;
  const rif = () => window.__bench.params.RIF_PRESS_DIFF.values;
  window.OmegasAutoCal.applyVoltaGasolina = text => {
    const req = JSON.parse(text);
    window.__pedidos.push(req);
    const alvo = req.acao === 'desfazer' ? antes : req.mbar;
    antes = req.acao === 'desfazer' ? null : rif()[0];
    status = { state: 'WRITING', busy: true };
    window.__falharNoMeio = () => { status = { state: 'DONE', outcome: 'PARTIAL', message: 'A central parou de confirmar no meio.' }; };
    window.__confirmar = () => { rif()[0] = alvo; status = { state: 'DONE', outcome: 'CONFIRMED' }; };
    return JSON.stringify({ ok: true });
  };
  window.OmegasAutoCal.getVoltaGasolinaStatus = () => JSON.stringify({ ...status, undo: { available: antes !== null && status.state === 'DONE' } });
});
const confirmar = async page => { await page.evaluate(() => window.__confirmar()); await T.pump(page, 12, { data: true }); };

async function abrir(app, grupo) {
  await U.abrirMotor(app);
  await T.tap(app.page, `#toolAdvanced [data-adv-open="${grupo}"]`);
  await T.pump(app.page, 3);
}

/** Nada rola, nada some para fora da área e todo botão tem 44 px. */
async function semRolagem(page) {
  return page.evaluate(() => {
    const view = document.querySelector('#toolAdvanced .niveis-view');
    const ruins = [];
    for (const el of [view, view.querySelector('.grp-grid')]) {
      if (el.scrollHeight > el.clientHeight + 1 || el.scrollWidth > el.clientWidth + 1) ruins.push(`rola: ${el.className} ${el.scrollHeight}>${el.clientHeight}`);
    }
    const area = view.getBoundingClientRect();
    for (const el of view.querySelectorAll('button, .nivel, p, h3, h4')) {
      const b = el.getBoundingClientRect();
      if (!b.width) continue;
      if (b.bottom > area.bottom + 1 || b.right > area.right + 1) ruins.push('fora da área: ' + el.textContent.trim().slice(0, 40));
      if (el.tagName === 'BUTTON' && (b.height < 44 || b.width < 44)) ruins.push('botão pequeno: ' + el.textContent.trim().slice(0, 40));
      if (el.scrollHeight > el.clientHeight + 2 && getComputedStyle(el).overflowY !== 'visible') ruins.push('cortado: ' + el.textContent.trim().slice(0, 40));
    }
    return ruins;
  });
}

/** Controle que passa da borda do próprio cartão aparece cortado, mesmo sem rolagem. */
const cortados = page => page.evaluate(() => [...document.querySelectorAll('#toolAdvanced .niveis-grid > .grp-card')].flatMap(card => {
  const c = card.getBoundingClientRect();
  return [...card.querySelectorAll('button')].filter(b => { const r = b.getBoundingClientRect(); return r.height < 44 || r.top < c.top - 1 || r.bottom > c.bottom + 1
      || [...b.querySelectorAll('b')].filter(t => t.offsetParent).some(t => { const x = document.createRange(); x.selectNodeContents(t); return x.getBoundingClientRect().right > r.right - 4; }); }).map(b => b.textContent.trim());
}));

for (const [nome, vp] of Object.entries(VPS)) {
  test(`níveis sem rolagem e números finos recolhidos @${nome}`, { skip }, async () => {
    const app = await T.openApp(browser, { viewport: vp, usb: true });
    const { page } = app;
    try {
      await abrir(app, 'valores');
      assert.equal(await page.locator('#toolAdvanced [data-nivel]').count(), 3);
      assert.equal(await page.locator('#toolAdvanced [data-field]').count(), 0, 'os 5 números começam recolhidos');
      assert.deepEqual(await semRolagem(page), []);
      assert.deepEqual(await cortados(page), [], 'liga/desliga inteiro dentro do cartão');
      const texto = await page.locator('#toolAdvanced .niveis-view').innerText();
      for (const trecho of [/1\.600/, /1\.800/, /2\.000/, /fábrica/i, /registros deste carro, mais alto age mais vezes, também à toa/i]) assert.match(texto, trecho);
      assert.doesNotMatch(texto, /\d+ de \d+|por hora|1\.400|protege mais/i, 'sem contagem e sem prometer proteção');
      await T.tap(page, '#toolAdvanced [data-adv-fine]'); await T.pump(page, 2);
      assert.equal(await page.locator('#toolAdvanced [data-field]').count(), 5, '"Ajuste fino" abre os 5 números');

      await T.tap(page, '#toolAdvanced [data-adv-back]'); await T.pump(page, 2);
      await T.tap(page, '#toolAdvanced [data-adv-open="volta"]'); await T.pump(page, 3);
      assert.deepEqual(await page.locator('#toolAdvanced [data-volta-nivel]').evaluateAll(es => es.map(e => e.dataset.voltaNivel)), ['cedo', 'tarde']);
      assert.equal(await page.locator('#toolAdvanced [data-volta-step]').count(), 0, 'ajuste fino recolhido');
      const v = await page.locator('#toolAdvanced .niveis-view').innerText();
      for (const trecho of [/Volta mais cedo/, /1,25 bar/, /Volta mais tarde, protege menos/, /1,00 bar/, /Agora: 1,25 bar/]) assert.match(v, trecho);
      assert.ok(v.includes(FRASE_PRESSAO), v);
      assert.doesNotMatch(v, /1,50|fábrica/i);
      assert.deepEqual(await semRolagem(page), []);
      assert.deepEqual(await cortados(page), [], 'liga/desliga inteiro dentro do cartão');
      await T.tap(page, '#toolAdvanced [data-adv-fine]'); await T.pump(page, 2);
      assert.equal(await page.locator('#toolAdvanced [data-volta-step]').count(), 4);
      assert.deepEqual(app.problems.page, []);
    } finally { await app.context.close(); }
  });
}

test('um toque em "Média" manda só o índice 0 = 1800; "Gravado" só depois da leitura de volta; Desfazer volta', { skip }, async () => {
  const app = await T.openApp(browser, { viewport: PADRAO, usb: true });
  const { page } = app;
  try {
    await abrir(app, 'valores');
    assert.match((await marcado(page)).join(), /Baixa/, 'fábrica = Baixa');
    await page.evaluate(() => window.OmegasApp.scheduler.stop());
    await U.clearLog(page);
    await T.tap(page, nivel('media'));
    assert.doesNotMatch(await status(page), /Gravado/, 'antes da leitura de volta nada de "Gravado"');
    assert.doesNotMatch((await marcado(page)).join(), /Média/, 'o nível só acende com o valor confirmado');
    await T.pump(page, 10);
    assert.deepEqual(await U.anti5(page), [1800, 100, 1500, 2, 20]);
    assert.deepEqual(await U.ecuWrites(page), U.quadroValores([1800, 100, 1500, 2, 20]), 'um quadro só: índice 0');
    assert.match(await status(page), /Gravado e conferido/);
    assert.match((await marcado(page)).join(), /Média/);
    await T.tap(page, '#toolAdvanced [data-adv-undo-values]'); await T.pump(page, 10);
    assert.deepEqual(await U.anti5(page), [1600, 100, 1500, 2, 20]);
    assert.match((await marcado(page)).join(), /Baixa/);
  } finally { await app.context.close(); }
});

test('toque duplo grava uma vez só; tocar no nível que já está não grava', { skip }, async () => {
  const app = await T.openApp(browser, { viewport: PADRAO, usb: true });
  const { page } = app;
  try {
    await abrir(app, 'valores');
    await U.clearLog(page);
    await T.tap(page, nivel('baixa')); await T.pump(page, 6);
    assert.deepEqual(await U.ecuWrites(page), [], 'já está na Baixa');
    await T.doubleTap(page, nivel('alta')); await T.pump(page, 12);
    assert.equal((await U.ecuWrites(page)).length, 1);
    assert.deepEqual(await U.anti5(page), [2000, 100, 1500, 2, 20]);

    await T.tap(page, '#toolAdvanced [data-adv-back]'); await T.pump(page, 2);
    await T.tap(page, '#toolAdvanced [data-adv-open="volta"]'); await T.pump(page, 3);
    await pontePressao(page);
    await T.doubleTap(page, volta('tarde')); await T.pump(page, 4);
    assert.deepEqual(await pedidosVolta(page), [{ acao: 'salvar', mbar: 1000 }], 'o segundo toque não pede de novo');
  } finally { await app.context.close(); }
});

test('valor fora dos três níveis aparece como "Personalizado"', { skip }, async () => {
  const app = await T.openApp(browser, { viewport: PADRAO, usb: true });
  const { page } = app;
  try {
    await abrir(app, 'valores');
    await T.tap(page, '#toolAdvanced [data-adv-fine]'); await T.pump(page, 2);
    await T.tap(page, '#toolAdvanced [data-field="0"] [data-adv-step="0:-1"]'); await T.pump(page, 10);
    await T.tap(page, '#toolAdvanced [data-adv-fine]'); await T.pump(page, 2);
    assert.deepEqual(await marcado(page), []);
    assert.match(await page.locator('#toolAdvanced .nivel-atual').innerText(), /Personalizado, 1\.550 giros, abaixo da fábrica/);
  } finally { await app.context.close(); }
});

test('volta para gasolina: um toque grava o nível, confere e o Desfazer volta', { skip }, async () => {
  const app = await T.openApp(browser, { viewport: PADRAO, usb: true });
  const { page } = app;
  try {
    await abrir(app, 'volta');
    assert.match((await marcado(page)).join(), /mais cedo/);
    await pontePressao(page);
    await T.pump(page, 2);
    assert.deepEqual(await pedidosVolta(page), [], 'abrir nunca grava');
    await T.tap(page, volta('tarde')); await T.pump(page, 3);
    assert.doesNotMatch(await status(page), /Salvo/, 'sem leitura de volta não há "Salvo"');
    assert.doesNotMatch((await marcado(page)).join(), /mais tarde/);
    await confirmar(page);
    assert.match(await status(page), /Salvo e conferido na central/);
    assert.match((await marcado(page)).join(), /mais tarde/);
    await T.tap(page, '#toolAdvanced [data-volta-undo]'); await T.pump(page, 3);
    await confirmar(page);
    assert.match((await marcado(page)).join(), /mais cedo/);
    assert.deepEqual(await pedidosVolta(page), [{ acao: 'salvar', mbar: 1000 }, { acao: 'desfazer' }]);
    assert.deepEqual(app.problems.page, []);
  } finally { await app.context.close(); }
});

test('volta: falha no meio dos 30 quadros = "gravou só uma parte", com Desfazer', { skip }, async () => {
  const app = await T.openApp(browser, { viewport: PADRAO, usb: true });
  const { page } = app;
  try {
    await abrir(app, 'volta');
    await pontePressao(page);
    await T.tap(page, volta('tarde')); await T.pump(page, 3);
    await page.evaluate(() => window.__falharNoMeio()); await T.pump(page, 12, { data: true });
    assert.match(await status(page), /Gravou só uma parte/i);
    assert.doesNotMatch(await status(page), /Salvo|Não gravou/);
    assert.equal(await page.locator('#toolAdvanced [data-volta-undo]').count(), 1);
  } finally { await app.context.close(); }
});

test('volta: tabela pela metade depois de reconectar oferece "Voltar como estava" e trava os níveis', { skip }, async () => {
  const app = await T.openApp(browser, { viewport: PADRAO, usb: true });
  const { page } = app;
  try {
    await page.evaluate(() => {
      window.__pedidos = [];
      window.OmegasAutoCal.getVoltaGasolinaStatus = () => JSON.stringify({ state: 'IDLE', pendingRestore: true, undo: { available: false } });
      window.OmegasAutoCal.applyVoltaGasolina = text => { window.__pedidos.push(JSON.parse(text)); return JSON.stringify({ ok: true }); };
    });
    await abrir(app, 'volta');
    assert.match(await page.locator('#toolAdvanced .niveis-view').innerText(), /Ficou pela metade/);
    assert.deepEqual(await page.locator('#toolAdvanced [data-volta-nivel]').evaluateAll(es => es.map(e => e.disabled)), [true, true]);
    assert.deepEqual(await marcado(page), []);
    assert.deepEqual(await pedidosVolta(page), [], 'nunca volta sozinho');
    await T.tap(page, '#toolAdvanced [data-volta-undo]:has-text("Voltar como estava")'); await T.pump(page, 3);
    assert.deepEqual(await pedidosVolta(page), [{ acao: 'desfazer' }]);
  } finally { await app.context.close(); }
});

for (const [caso, opts, preparar, motivo] of [
  ['sem cabo', { usb: false }, async () => {}, /Conecte a central/],
  ['sem leitura', { usb: true }, page => page.evaluate(() => {
    window.OmegasAutoCal.getAdvancedParams = () => JSON.stringify({ ok: true, read: false, params: {} });
  }), /Aguardando a central/],
]) {
  test(`${caso}: os níveis ficam desligados e a tela diz o motivo`, { skip }, async () => {
    const app = await T.openApp(browser, { viewport: PADRAO, ...opts });
    const { page } = app;
    try {
      await preparar(page);
      for (const [grupo, seletor, quantos] of [['valores', '[data-nivel]', 3], ['volta', '[data-volta-nivel]', 2]]) {
        await abrir(app, grupo);
        assert.deepEqual(await page.locator(`#toolAdvanced ${seletor}`).evaluateAll(es => es.map(e => e.disabled)), Array(quantos).fill(true), grupo);
        assert.match(await status(page), motivo, grupo);
        assert.deepEqual(await marcado(page), [], grupo + ': desconhecido não marca nível');
        await T.tap(page, '#toolAdvanced [data-adv-back]'); await T.pump(page, 2);
      }
    } finally { await app.context.close(); }
  });
}

test('NIVEIS: valores certos e nível desconhecido nunca vira um dos três', () => {
  require('../../app/src/main/assets/ui/core/anti-apagao-valores.js');
  require('../../app/src/main/assets/ui/core/volta-gasolina.js');
  const { AntiApagaoValores: V, VoltaGasolina: VG } = globalThis.OmegasUi;
  assert.deepEqual(V.NIVEIS.map(n => n.valor), [1600, 1800, 2000]);
  assert.deepEqual(VG.NIVEIS.map(n => n.mbar), [1250, 1000]);
  assert.equal(V.nivelDe(null), null);
  assert.equal(V.nivelDe([2000, 1, 2, 3, 4]).id, 'alta');
  assert.equal(V.nivelDe([1000, 100, 1500, 2, 20]).id, 'personalizado');
  assert.equal(VG.nivelDe({ limitMbar: null }), null);
  assert.equal(VG.nivelDe({ limitMbar: 1249 }).id, 'cedo', 'o original trunca; vale o passo dele (5 mbar)');
  assert.equal(VG.nivelDe({ limitMbar: 1300 }).id, 'personalizado');
});
