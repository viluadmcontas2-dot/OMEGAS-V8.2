'use strict';
// Contrato da ação PRINCIPAL em WebView real: toque humano, ECU emulada e bytes no fio.
// O interruptor visível responde ao toque. O título e a descrição são informativos.
const test = require('node:test');
const assert = require('node:assert/strict');
const T = require('./helpers/browser.cjs');
require('../../app/src/main/assets/ui/components/advanced.js');
const { AdvancedPanel } = globalThis.OmegasUi;
const skip = T.skipReason() || false;
let browser;
test.before(async () => { if (!skip) browser = await T.launch(); });
test.after(async () => { if (browser) await browser.close(); });

test('somente o toque no interruptor do anti-apagão chama a ação', () => {
  let calls = 0;
  const button = { matches: selector => selector === '[data-adv-switch]' };
  const panel = {
    render() {},
    param: () => null,
    reason: () => '',
    usb: () => true,
    vals: { view: () => ({ phase: 'idle' }), cancel() {} },
    flag: { tapSwitch() { calls += 1; } },
    host: { querySelector: () => button },
  };
  const card = {};
  const tap = (targetButton, onTrack = false) => AdvancedPanel.prototype.onClick.call(panel, {
    detail: 1,
    target: {
      closest(selector) {
        if (selector === 'button') return targetButton;
        if (selector === '.sw-track') return onTrack ? {} : null;
        return selector === '#toolAdvanced [data-card="anti"]' ? card : null;
      },
    },
  });
  tap(null);
  assert.equal(calls, 0);
  tap(button, false);   // toque no cartão/texto/pílula fora da trilha: nada
  assert.equal(calls, 0);
  tap(button, true);    // toque na trilha do interruptor: age
  assert.equal(calls, 1);
});

test('SEM ATRITO (regra do dono): UM toque liga e UM toque desliga; nenhuma janela de pergunta; só o bit 0x20 muda', { skip }, async () => {
  const app = await T.openApp(browser, { viewport: { width: 1280, height: 720 }, usb: true });
  const { page } = app;
  try {
    await page.evaluate(() => {
      window.__bench.seed('29 FA 00 23', [0x10, 0, 0x34, 0x12]);
      window.__bench.readAdvanced();
      window.__bench.ecu.clearLog();
      // Vigia: a janela de confirmação NUNCA pode aparecer durante ligar/desligar.
      window.__janelaVista = false;
      const layer = document.getElementById('toolsLayer');
      new MutationObserver(() => { if (!layer.hidden && layer.querySelector('[data-adv-confirm],[data-adv-cancel]')) window.__janelaVista = true; })
        .observe(layer, { attributes: true, childList: true, subtree: true });
    });
    await T.route(app, 'tools');
    const card = page.locator('[data-card="anti"]');
    assert.match(await card.innerText(), /Ligar anti-apagão/, 'a tela mostra a AÇÃO');

    for (const selector of ['h3', '.tile-line']) {
      await T.tap(page, '[data-card="anti"] ' + selector);
      await T.pump(page, 10);
      const bytes = await page.evaluate(() => window.__bench.ecu.get('29 FA 00 23'));
      assert.deepEqual(bytes, [0x10, 0, 0x34, 0x12]);
    }
    await T.tap(page, '[data-card="anti"] [data-adv-switch] .sw-track');
    await T.pump(page, 10);
    let bytes = await page.evaluate(() => window.__bench.ecu.get('29 FA 00 23'));
    assert.deepEqual(bytes, [0x30, 0, 0x34, 0x12], 'um toque grava; apenas o bit 0x20 muda');
    assert.match(await card.innerText(), /Desligar anti-apagão/);
    assert.equal(await page.evaluate(() => window.__janelaVista), false, 'nenhuma janela de pergunta ao ligar');

    await T.tap(page, '[data-card="anti"] [data-adv-switch] .sw-track');
    await T.pump(page, 10);
    bytes = await page.evaluate(() => window.__bench.ecu.get('29 FA 00 23'));
    assert.deepEqual(bytes, [0x10, 0, 0x34, 0x12], 'desligar só apaga 0x20');
    assert.equal(await page.evaluate(() => window.__janelaVista), false, 'nenhuma janela de pergunta ao desligar');
    const writes = T.writesOf((await T.frames(page)).log);
    assert.equal(writes.length, 2, 'uma escrita por toque, nenhuma extra');
    assert.ok(writes.every(w => w.hex.startsWith('35 FA 00 ')), 'somente FLAG_CONF3 é escrito');
    assert.deepEqual(app.problems.page, [], 'JavaScript no navegador não pode lançar');
  } finally { await app.context.close(); }
});

test('o anti-apagão mostra os cinco campos como controles numéricos, sem confundir unidade com efeito comprovado', { skip }, async () => {
  const app = await T.openApp(browser, { viewport: { width: 1280, height: 720 }, usb: true });
  const { page } = app;
  try {
    await T.route(app, 'tools');
    await T.tap(page, '[data-adv-open="valores"]');
    await T.pump(page, 3);
    await T.tap(page, '#toolAdvanced [data-adv-fine]'); await T.pump(page, 2);   // os números finos ficam em "Ajuste fino"
    const inputs = page.locator('#toolAdvanced input[data-adv-field]');
    assert.deepEqual(await inputs.evaluateAll(nodes => nodes.map(input => input.dataset.advField)), ['0', '1', '2', '3', '4']);
    for (let i = 0; i < 5; i++) {
      assert.equal(await inputs.nth(i).getAttribute('inputmode'), 'none', 'campo numérico mantém o teclado explícito');
      assert.ok(await page.locator('[data-field="'+i+'"] .num-unit').textContent(), 'unidade exibida não é prova de efeito físico');
    }
    assert.equal(await page.locator('.values-view .vv-card .tool-switch').count(), 0,
      'números não podem virar opções binárias');
  } finally { await app.context.close(); }
});
