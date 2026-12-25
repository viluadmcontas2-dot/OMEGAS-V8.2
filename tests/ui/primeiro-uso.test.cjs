'use strict';
// Primeiro uso, cabo solto e telas apertadas (plano 2026-12-25, Tarefa 7), por toque no Chromium. Sem Chromium PULA.
const test = require('node:test');
const assert = require('node:assert/strict');
const T = require('./helpers/browser.cjs');

const skip = T.skipReason() || false;
let browser;
test.before(async () => { if (!skip) browser = await T.launch(); });
test.after(async () => { if (browser) await browser.close(); });

const VPS = { '640x360': { width: 640, height: 360 }, '800x480': { width: 800, height: 480 }, '1280x720': { width: 1280, height: 720 } };
const writes = async page => T.writesOf((await T.frames(page)).log);

for (const [nome, vp] of Object.entries(VPS)) {
  test(`sem cabo: um cartão só em Refino, Mapa K e Curva K, que some sozinho @${nome}`, { skip }, async () => {
    const app = await T.openApp(browser, { viewport: vp });
    const { page } = app;
    const card = page.locator('#noCableCard');
    try {
      for (const rota of ['refino', 'map', 'curve']) {
        await T.route(app, rota);
        assert.equal(await card.isVisible(), true, rota);
        assert.match(await card.innerText(), /Conecte o cabo da central/);
        const box = await card.boundingBox();
        assert.ok(box.x + box.width <= vp.width + 1 && box.y + box.height <= vp.height + 1, rota + ': cartão inteiro na tela');
        // nada dos vazios antigos aparece junto: o cartão cobre o corpo inteiro da aba
        const coberto = await page.evaluate(() => {
          document.getElementById('alertToast').classList.remove('show'); // aviso passageiro fica por cima de tudo
          const s = document.querySelector('.screen-host').getBoundingClientRect();
          const c = document.getElementById('noCableCard');
          return [[0.1, 0.1], [0.5, 0.5], [0.9, 0.9]].every(([x, y]) => c.contains(document.elementFromPoint(s.x + s.width * x, s.y + s.height * y)));
        });
        assert.equal(coberto, true, rota + ': cartão cobre a aba');
      }
      for (const rota of ['autocal', 'tools']) { await T.route(app, rota); assert.equal(await card.isVisible(), false, rota); }
      await T.route(app, 'map');
      await T.plugAndDeliver(app);
      assert.equal(await card.isVisible(), false, 'cabo ligado: some sozinho');
      await page.evaluate(() => window.__bench.unplugUsb()); await T.pump(page, 8);
      assert.equal(await card.isVisible(), true, 'cabo solto: volta');
      assert.deepEqual(await writes(page), []);
      assert.deepEqual(app.problems.page, []);
    } finally { await app.context.close(); }
  });

  test(`Mapa K: rótulos e números inteiros, sem transbordo @${nome}`, { skip }, async () => {
    const app = await T.openApp(browser, { viewport: vp, usb: true });
    const { page } = app;
    try {
      await T.route(app, 'map'); await T.pump(page, 12, { data: true });
      const problemas = await page.evaluate(() => {
        const out = [];
        const itens = [...document.querySelectorAll('#mapGrid .map-axis-header b, #mapGrid .map-k-cell b')];
        if (itens.length !== 12 + 12 + 144) out.push('grade incompleta: ' + itens.length);
        const dentro = (a, b) => a.left >= b.left - 1 && a.right <= b.right + 1 && a.top >= b.top - 1 && a.bottom <= b.bottom + 1;
        const tela = { left: 0, top: 0, right: innerWidth, bottom: innerHeight };
        const rail = document.querySelector('.side-rail').getBoundingClientRect();
        const vistos = new Set();
        for (const b of itens) {
          const r = b.getBoundingClientRect();
          const p = b.parentElement.getBoundingClientRect();
          if (!dentro(r, p) || !dentro(r, tela) || r.bottom > rail.top + 1) vistos.add(b.textContent);
        }
        if (vistos.size) out.push('cortados: ' + [...vistos].slice(0, 8).join(' | '));
        const canto = document.querySelector('#mapGrid .map-axis-corner b');
        if (canto.scrollWidth > canto.parentElement.clientWidth) out.push('canto da tabela cortado');
        const caixa = document.getElementById('mapGrid').getBoundingClientRect();
        const ultima = itens.at(-1).parentElement.getBoundingClientRect();
        if (ultima.bottom < caixa.bottom - 30) out.push('grade não usa a altura: sobra ' + Math.round(caixa.bottom - ultima.bottom) + ' px');
        for (const s of ['#mapGrid', '.map-screen', '.map-surface']) {
          const e = document.querySelector(s);
          if (e.scrollWidth > e.clientWidth + 1) out.push('transborda na horizontal: ' + s);
        }
        if (document.documentElement.scrollWidth > innerWidth + 1) out.push('documento transborda');
        return out;
      });
      assert.deepEqual(problemas, []);
    } finally { await app.context.close(); }
  });

  test(`Mapa K: atalhos de gás usam o rascunho e não gravam @${nome}`, { skip }, async () => {
    const app = await T.openApp(browser, { viewport: vp, usb: true });
    const { page } = app;
    const atalho = v => `[data-map-shortcut="${v}"]`;
    const resumo = () => page.locator('#mapShortcutSummary').innerText();
    const celula = () => page.locator('.map-k-cell[data-row="0"][data-column="0"] b').innerText();
    try {
      await T.route(app, 'map'); await T.pump(page, 12, { data: true });
      await page.evaluate(() => window.__bench.ecu.clearLog());
      assert.equal(await page.locator(atalho('4')).isDisabled(), true, 'sem seleção não faz nada');
      assert.match(await resumo(), /Toque nas células/);
      await T.tap(page, '[data-select-row="0"]'); await T.pump(page, 2);
      for (const v of ['-2', '-4', '-6', '2', '4', '6']) {
        const box = await page.locator(atalho(v)).boundingBox();
        assert.ok(box.height >= 44 && box.width >= 44, `alvo do atalho ${v}: ${box.width}x${box.height}`);
      }
      await T.tap(page, atalho('4')); await T.pump(page, 2);
      assert.equal(await celula(), '173'); // 166 + 4%
      assert.match(await resumo(), /Antes → depois: 166 → 173/);
      await T.tap(page, atalho('4')); await T.pump(page, 2);
      assert.equal(await celula(), '173', 'toque repetido não acumula');
      await T.tap(page, atalho('-6')); await T.pump(page, 2);
      assert.match(await resumo(), /166 → 156/);
      assert.match(await page.locator('#mapReviewButton').innerText(), /Gravar 12 alterações/);
      assert.deepEqual(await writes(page), [], 'atalho nunca grava');
      const gravar = await page.locator('#mapReviewButton').boundingBox();
      const rail = await page.locator('.side-rail').boundingBox();
      assert.ok(gravar.height >= 44 && gravar.y + gravar.height <= rail.y + 1, 'Gravar visível sem rolar');
      // o ajuste fino continua alcançável
      if (await page.locator('#mapFineToggle').isVisible()) { await T.tap(page, '#mapFineToggle'); await T.pump(page, 1); }
      assert.equal(await page.locator('[data-map-nudge="1"]').isVisible(), true);
      await T.shot(page, `primeiro-uso-atalhos-${nome}`);
      await T.tap(page, '#mapReviewButton'); await T.pump(page, 12);
      assert.ok((await writes(page)).length > 0, 'só o botão Gravar grava');
      assert.deepEqual(app.problems.page, []);
    } finally { await app.context.close(); }
  });
}

test('limite do planejador: célula no teto diz que nada muda e não libera Gravar', { skip }, async () => {
  const app = await T.openApp(browser, { viewport: VPS['1280x720'], usb: true });
  const { page } = app;
  try {
    await T.route(app, 'map'); await T.pump(page, 12, { data: true });
    await page.evaluate(() => {
      const s = window.OmegasApp.screens.map;
      s.editor.rows[0] = s.editor.rows[0].map(() => 255);
    });
    await T.tap(page, '[data-select-row="0"]'); await T.pump(page, 2);
    await T.tap(page, '[data-map-shortcut="6"]'); await T.pump(page, 2);
    assert.match(await page.locator('#mapShortcutSummary').innerText(), /limite/);
    assert.equal(await page.locator('#mapReviewButton').isDisabled(), true);
  } finally { await app.context.close(); }
});

test('limite e recusa do planejador aparecem ao lado dos atalhos', { skip }, async () => {
  const app = await T.openApp(browser, { viewport: VPS['800x480'], usb: true });
  const { page } = app;
  const resumo = () => page.locator('#mapShortcutSummary').innerText();
  try {
    await T.route(app, 'map'); await T.pump(page, 12, { data: true });
    await T.tap(page, '[data-select-row="0"]'); await T.pump(page, 2);
    await page.evaluate(() => {
      const real = window.OmegasV7.previewMapAdjustment.bind(window.OmegasNative);
      window.OmegasV7.previewMapAdjustment = (...args) => JSON.stringify({ ...JSON.parse(real(...args)), limitedCount: 3 });
    });
    await T.tap(page, '[data-map-shortcut="6"]'); await T.pump(page, 2);
    assert.match(await resumo(), /3 células cortadas no limite/);
    await page.evaluate(() => { window.OmegasV7.previewMapAdjustment = () => JSON.stringify({ ok: false, error: 'A célula em 95 não aceita esse ajuste.' }); });
    await T.tap(page, '[data-map-shortcut="-2"]'); await T.pump(page, 2);
    assert.match(await resumo(), /A célula em 95 não aceita esse ajuste\./);
    assert.equal(await page.locator('#mapReviewButton').isDisabled(), true, 'recusado: nada para gravar');
    assert.equal(await page.locator('.map-k-cell[data-row="0"][data-column="0"] b').innerText(), '166');
    assert.deepEqual(await writes(page), []);
  } finally { await app.context.close(); }
});

for (const [nome, vp] of Object.entries(VPS)) {
  test(`avisos de primeiro uso: motor quente, oficina e "usar sempre" @${nome}`, { skip }, async () => {
    const app = await T.openApp(browser, { viewport: vp });
    const { page } = app;
    try {
      await T.route(app, 'map');
      const cartao = await page.locator('#noCableCard').innerText();
      assert.match(cartao, /marque a opção de usar sempre e toque em OK/);
      assert.match(cartao, /Instalação e inspeção do GNV: oficina registrada no Inmetro\./);
      const fim = await page.locator('#noCableCard > :last-child').boundingBox();
      const rail = await page.locator('.side-rail').boundingBox();
      assert.ok(fim.y + fim.height <= rail.y + 1, 'cartão inteiro, sem rolar');
      await T.plugAndDeliver(app);
      for (const rota of ['autocal', 'refino', 'map']) {
        await T.route(app, rota); await T.pump(page, 8, { data: true });
        const aviso = page.locator('.screen.active .warm-note, .screen.active #mapShortcutSummary').filter({ hasText: 'Regule com o motor já quente.' }).first();
        assert.equal(await aviso.isVisible(), true, rota);
        const b = await aviso.boundingBox();
        assert.ok(b.x >= -1 && b.x + b.width <= vp.width + 1 && b.y + b.height <= rail.y + 1, `${rota}: aviso inteiro ${JSON.stringify(b)}`);
        assert.ok(await aviso.evaluate(e => e.scrollWidth <= e.clientWidth + 1 && parseFloat(getComputedStyle(e).fontSize) >= 12), rota + ': 12 px, sem corte');
      }
    } finally { await app.context.close(); }
  });
}

test('estado do cabo em palavras: solto, permissão, central muda e "Voltou."', { skip }, async () => {
  const app = await T.openApp(browser, { viewport: VPS['800x480'] });
  const { page } = app;
  const faixa = page.locator('#linkBanner');
  const texto = async () => (await faixa.isVisible()) ? faixa.innerText() : '';
  try {
    await T.route(app, 'autocal');
    assert.equal(await texto(), 'Cabo solto. Recoloque o cabo: volto sozinho.');
    await page.evaluate(() => {
      const real = window.OmegasNative.getStatus;
      window.__extra = { usbPermissionPending: true };
      window.OmegasNative.getStatus = () => JSON.stringify({ ...JSON.parse(real()), ...window.__extra });
    });
    await T.pump(page, 25);
    assert.equal(await texto(), 'Toque em permitir o cabo (marque usar sempre).');
    await page.evaluate(() => { window.__extra = {}; window.__bench.plugUsb(); }); await T.pump(page, 25);
    assert.equal(await texto(), 'Cabo ligado. A central não responde: ligue a chave.');
    assert.notEqual(await page.locator('#globalEcu').textContent(), 'Central conectada');
    await T.plugAndDeliver(app); await T.pump(page, 25, { data: true });
    assert.equal(await texto(), 'Voltou.');
    assert.equal(await page.locator('#globalEcu').textContent(), 'Central conectada');
    await page.locator('#linkBanner').evaluate(e => e.click());
    assert.equal(await faixa.isVisible(), false, 'um toque guarda o "Voltou."');
    // no primeiro uso o cartão do cabo já diz o que fazer: a faixa não repete por cima dele
    await page.evaluate(() => window.__bench.unplugUsb()); await T.route(app, 'map'); await T.pump(page, 25);
    assert.equal(await page.locator('#noCableCard').isVisible(), true);
    assert.equal(await faixa.isVisible(), false);
  } finally { await app.context.close(); }
});

test('exportar sessão: "Salvo" só quando a ponte confirma', { skip }, async () => {
  const app = await T.openApp(browser, { viewport: VPS['800x480'], usb: true });
  const { page } = app;
  const status = page.locator('#sessExportStatus');
  const ponte = detail => page.evaluate(d => window.dispatchEvent(new CustomEvent('omegas-export', { detail: d })), detail);
  try {
    await page.evaluate(() => {
      window.OmegasNative.listRecordedSessions = () => JSON.stringify([{ id: 'session_2026-12-25_10-00-00', durationMs: 60000, bytes: 2048 }]);
      window.OmegasApp.router.navigate('sessions');
    }); await T.pump(page, 4);
    assert.equal(await status.innerText(), '');
    await T.tap(page, '[data-export-session]'); await T.pump(page, 2);
    assert.equal(await status.innerText(), '', 'o toque sozinho não diz que salvou');
    await ponte({ ok: true, name: 'OMEGAS_Sessao_2026.zip' });
    assert.equal(await status.innerText(), 'Salvo: OMEGAS_Sessao_2026.zip');
    await T.tap(page, '[data-export-summary]'); await T.pump(page, 2);
    assert.equal(await status.innerText(), '', 'novo pedido apaga o aviso antigo');
    await ponte({ ok: true, name: '' });
    assert.equal(await status.innerText(), 'Arquivo salvo');
    await ponte({ ok: true, name: '<b>x</b>.zip' });
    assert.equal(await status.innerText(), 'Salvo: <b>x</b>.zip');
    assert.equal(await status.locator('b').count(), 0);
    await ponte({ ok: false, error: '<img src=x onerror=1>' });
    assert.equal(await status.innerText(), 'Não foi salvo: <img src=x onerror=1>');
    assert.equal(await status.locator('img').count(), 0);
    await ponte({});
    assert.equal(await status.innerText(), 'Não foi salvo');
  } finally { await app.context.close(); }
});
