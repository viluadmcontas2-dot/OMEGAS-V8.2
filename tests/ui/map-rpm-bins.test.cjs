'use strict';
// Faixas de giro do Mapa K (screens/map-rpm-bins.js), por toque no Chromium, com a ponte simulada. Sem Chromium PULA.
const test = require('node:test');
const assert = require('node:assert/strict');
const T = require('./helpers/browser.cjs');

const skip = T.skipReason() || false;
let browser;
test.before(async () => { if (!skip) browser = await T.launch(); });
test.after(async () => { if (browser) await browser.close(); });

const ATUAL = [850, 1350, 1850, 2500, 3000, 3500, 4000, 4500, 5000, 5500, 6000, 6500];

/** Ponte das faixas simulada: mesmos nomes e estados do Kotlin; `window.__bins.status` é o que a central "responde". */
async function abrir(vp = { width: 800, height: 480 }, source = 'CENTRAL') {
  const app = await T.openApp(browser, { viewport: vp, usb: true });
  const { page } = app;
  await T.plugAndDeliver(app);
  await page.evaluate(([atual, src]) => {
    const b = window.__bins = { prepares: [], confirms: 0, cancels: 0, reads: 0, status: { state: 'IDLE', rpmBins: atual, rpmBinsSource: src } };
    Object.assign(window.OmegasAutoCal, {
      getKRpmBinsStatus: () => JSON.stringify(b.status),
      readKRpmBins: () => { b.reads++; return '{"ok":true}'; },
      prepareKRpmBins: json => {
        const ch = JSON.parse(json); b.prepares.push(ch);
        const before = b.status.rpmBins.slice(), after = before.map((v, i) => (ch[i] !== undefined ? ch[i] : v));
        b.status = { ...b.status, state: 'READY', token: 't' + b.prepares.length, before, after, changed: Object.keys(ch).map(Number) };
        return '{"ok":true}';
      },
      confirmKRpmBins: () => { b.confirms++; b.status = { ...b.status, state: 'WRITING' }; return '{"ok":true}'; },
      cancelKRpmBins: () => { b.cancels++; b.status = { state: 'IDLE', rpmBins: b.status.rpmBins, rpmBinsSource: b.status.rpmBinsSource }; return '{"ok":true}'; },
    });
  }, [ATUAL, source]);
  await T.route(app, 'map');
  await T.tap(page, '#mapRpmBinsButton');
  await T.pump(page, 8, { data: true });
  return app;
}
const bins = page => page.evaluate(() => window.__bins);
const msg = page => page.locator('#rpmBinsMsg').innerText();
const click = async (app, sel) => { await app.page.locator(sel).evaluate(e => e.click()); await T.pump(app.page, 3); };
const valores = page => page.locator('#rpmBinsGrid .rpm-bin b').allInnerTexts().then(l => l.map(s => Number(s.replace(/\./g, ''))));
/** Mexe a coluna 2 (+50), confere e grava: deixa a gravação "em andamento". */
async function gravando(app) {
  await click(app, '#rpmBinsCard [data-col="1"][data-dir="up"]');
  await click(app, '#rpmBinsCheck');
  await click(app, '#rpmBinsWrite');
}
async function termina(app, outcome, readback, message) {
  await app.page.evaluate(([o, r, m]) => { const b = window.__bins; b.status = { state: 'DONE', outcome: o, readback: r, message: m, rpmBins: r || b.status.rpmBins, rpmBinsSource: 'CENTRAL' }; }, [outcome, readback, message]);
  await T.pump(app.page, 10, { data: true });
}
const NOVO = ATUAL.map((v, i) => (i === 1 ? v + 50 : v));

test('abrir e ler não grava nada', { skip }, async () => {
  const app = await abrir();
  try {
    const b = await bins(app.page);
    assert.ok(b.reads >= 1);
    assert.equal(b.prepares.length + b.confirms, 0);
    assert.deepEqual(await valores(app.page), ATUAL);
  } finally { await app.context.close(); }
});

test('antes → depois, toque duplo grava uma vez só, "Gravado" com leitura igual e Desfazer volta', { skip }, async () => {
  const app = await abrir();
  const { page } = app;
  try {
    await click(app, '#rpmBinsCard [data-col="1"][data-dir="up"]');
    await click(app, '#rpmBinsCheck');
    assert.match(await msg(page), /1\.350 → 1\.400/);
    await page.locator('#rpmBinsWrite').evaluate(e => { e.click(); e.click(); });
    await T.pump(page, 3);
    assert.equal((await bins(page)).confirms, 1);
    assert.doesNotMatch(await msg(page), /Gravado/);
    for (const sel of ['#rpmBinsCancel', '#rpmBinsFactory', '#rpmBinsPreset208', '#rpmBinsCheck', '[data-col="3"][data-dir="up"]', '[data-col="3"][data-dir="down"]']) {
      assert.equal(await page.locator('#rpmBinsCard ' + sel).isDisabled(), true, 'travado durante a gravação: ' + sel);
    }
    await termina(app, 'CONFIRMED', NOVO);
    assert.match(await msg(page), /^Gravado/);
    const desfazer = page.locator('#rpmBinsUndo');
    assert.equal(await desfazer.isVisible(), true);
    await click(app, '#rpmBinsUndo');
    const b = await bins(page);
    assert.deepEqual(b.prepares.at(-1), { 1: 1350 }, 'prepara a volta às faixas de antes');
    assert.equal(b.confirms, 1, 'desfazer não grava sem o toque em Gravar');
  } finally { await app.context.close(); }
});

test('leitura diferente, recusa ou falha: aviso claro e nunca "Gravado"', { skip }, async () => {
  const casos = [
    ['READBACK_DIVERGED', ATUAL, 'A central não ficou como o pedido.'],
    ['PARTIAL', ATUAL, 'Gravou só uma parte. Toque em Desfazer.'],
    ['ERROR', undefined, 'A central recusou.'],
    ['CONFIRMED', ATUAL, undefined], // diz confirmado, mas a leitura não é a pedida
  ];
  for (const [outcome, readback, message] of casos) {
    const app = await abrir();
    try {
      await gravando(app);
      await termina(app, outcome, readback, message);
      const texto = await msg(app.page);
      assert.doesNotMatch(texto, /Gravado|Pronto/, outcome);
      assert.ok(texto.length > 10, outcome + ': tem aviso');
      assert.equal(await app.page.locator('#rpmBinsMsg').getAttribute('data-level'), 'error', outcome);
      if (outcome === 'PARTIAL') assert.equal(await app.page.locator('#rpmBinsUndo').isVisible(), true, 'o botão que o texto cita existe');
    } finally { await app.context.close(); }
  }
});

test('cabo solto no meio da gravação: aviso, sem "Gravado", sem faixas velhas como "lidas da central"', { skip }, async () => {
  const app = await abrir();
  const { page } = app;
  try {
    await gravando(app);
    await page.evaluate(() => window.__bench.unplugUsb());
    await T.pump(page, 12);
    assert.match(await msg(page), /cabo/i);
    assert.doesNotMatch(await msg(page), /Gravado/);
    assert.doesNotMatch(await page.locator('#rpmBinsSource').innerText(), /lidas da central/);
    assert.equal(await page.locator('#rpmBinsCheck').isDisabled(), true);
  } finally { await app.context.close(); }
});

test('cancelar antes de gravar não grava', { skip }, async () => {
  const app = await abrir();
  try {
    await click(app, '#rpmBinsCard [data-col="1"][data-dir="up"]');
    await click(app, '#rpmBinsCheck');
    await click(app, '#rpmBinsCancel');
    const b = await bins(app.page);
    assert.equal(b.confirms, 0);
    assert.equal(b.cancels, 1);
    assert.deepEqual(await valores(app.page), ATUAL);
    assert.equal(await app.page.locator('#rpmBinsWrite').isVisible(), false);
  } finally { await app.context.close(); }
});

test('sem leitura da central: Conferir travado e o motivo na tela', { skip }, async () => {
  const app = await abrir(undefined, 'PADRAO');
  try {
    await click(app, '#rpmBinsFactory');
    assert.equal(await app.page.locator('#rpmBinsCheck').isDisabled(), true);
    assert.match(await msg(app.page), /Ainda não li as faixas da central/);
  } finally { await app.context.close(); }
});

test('coluna 1 não anda, sugestão começa em 500 e os textos são para leigo', { skip }, async () => {
  const app = await abrir();
  const { page } = app;
  try {
    for (const dir of ['up', 'down']) assert.equal(await page.locator(`#rpmBinsCard [data-col="0"][data-dir="${dir}"]`).isDisabled(), true);
    await click(app, '#rpmBinsPreset208');
    assert.equal((await valores(page))[0], 500);
    const texto = await page.locator('#rpmBinsCard').innerText();
    assert.doesNotMatch(texto, /preset|\bbins?\b|GIRI|ciclo/i);
    assert.match(texto, /Mudar as faixas muda o gás em cada giro\. O Mapa K continua com os mesmos números\./);
  } finally { await app.context.close(); }
});

test('cabe em 640×360: nada vaza de lado e os botões de ação têm 44 px', { skip }, async () => {
  const app = await abrir({ width: 640, height: 360 });
  const { page } = app;
  try {
    await gravando(app);
    await termina(app, 'CONFIRMED', NOVO);
    const card = page.locator('#rpmBinsCard');
    assert.ok(await card.evaluate(e => e.scrollWidth <= e.clientWidth + 1), 'sem rolagem lateral');
    for (const id of ['#rpmBinsUndo', '#rpmBinsCheck', '#rpmBinsCancel']) { // sem rolar: sempre à vista
      const el = page.locator(id);
      const b = await el.boundingBox(), rail = await page.locator('.side-nav').boundingBox();
      assert.ok(b.height >= 44 && b.x >= 0 && b.x + b.width <= 641 && b.y + b.height <= rail.y + 1, `${id} ${JSON.stringify(b)}`);
    }
  } finally { await app.context.close(); }
});
