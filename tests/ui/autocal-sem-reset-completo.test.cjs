'use strict';
// Trava (AGENTS.md): RESET_ALL não é exposto. O menu "Ações avançadas" saiu inteiro; a Curva K em 1,0 fica só no Ajuste global,
// que guarda cópia antes. Sem Chromium PULA.
const test = require('node:test');
const assert = require('node:assert/strict');
const T = require('./helpers/browser.cjs');

const skip = T.skipReason() || false;

test('nenhuma tela renderizada oferece o reset completo; reaprender por combustível continua', { skip }, async () => {
  const browser = await T.launch();
  const app = await T.openApp(browser, { viewport: { width: 1280, height: 720 }, usb: true });
  const { page } = app;
  try {
    for (const rota of ['autocal', 'refino', 'map', 'curve', 'diagnostico', 'tools']) {
      await T.route(app, rota); await T.pump(page, 6, { data: true });
      assert.equal(await page.locator('[data-autocal-action="RESET_ALL"], [data-autocal-action="RESET_K_FACTOR"]').count(), 0, rota);
      assert.doesNotMatch(await page.evaluate(() => document.body.textContent), /Recomeçar tudo|Ações avançadas/, rota);
    }
    await T.route(app, 'autocal'); await T.pump(page, 6, { data: true });
    for (const acao of ['RESET_GAS', 'RESET_PETROL']) assert.equal(await page.locator(`[data-autocal-action="${acao}"]`).isVisible(), true, acao);
    await T.route(app, 'curve');
    assert.equal(await page.locator('#curveResetButton').isVisible(), true, 'o caminho da Curva K em 1,0 continua');
  } finally { await app.context.close(); await browser.close(); }
});
