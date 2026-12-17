'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const T = require('./helpers/browser.cjs');

test('Curva K em retrato: selecionar, preparar e limpar sem gravar', {
  skip: T.skipReason() || false,
  timeout: 30000,
}, async () => {
  const browser = await T.launch();
  try {
    const app = await T.openApp(browser, { viewport: { width: 360, height: 800 }, scale: 3, usb: true });
    const { page } = app;
    await page.evaluate(() => {
      window.__bench.seedCurve(Array(30).fill(1));
      window.__bench.ecu.clearLog();
    });
    await T.route(app, 'map');
    await T.route(app, 'curve');
    await T.pump(page, 12, { data: true });
    assert.deepEqual(await page.evaluate(() => [innerWidth, innerHeight, devicePixelRatio]), [360, 800, 3]);

    const picker = page.locator('#curvePointPicker');
    await picker.locator('option[value="4"]').waitFor({ state: 'attached' });
    await picker.scrollIntoViewIfNeeded();
    assert.equal(await picker.evaluate(el => {
      const { x, y, width, height } = el.getBoundingClientRect();
      return height >= 48 && document.elementFromPoint(x + width / 2, y + height / 2) === el;
    }), true, 'seletor grande o bastante e sem sobreposição');

    const target = page.locator('#curveTargetFactor');
    const preview = page.locator('#curveTargetNormalized');
    const proposals = page.locator('#curveProposalList > div');
    const writeButton = page.locator('#curveReviewButton');
    const active = page.locator('#curveActivePoint');
    await picker.selectOption('4');
    assert.match(await active.innerText(), /^Ponto 5 · .+ ms$/);
    const axis = (await active.innerText()).split(' · ')[1];
    await T.tap(page, '[data-curve-nudge="0.01"]');
    assert.equal(await proposals.count(), 1);
    const pointLabel = proposals.locator('.curve-proposal-point');
    assert.match(await pointLabel.innerText(), /^Ponto 5\s+/);
    const visibleAxis = pointLabel.locator('small');
    assert.equal(await visibleAxis.isVisible(), true);
    assert.equal(await visibleAxis.innerText(), axis);
    assert.equal(await visibleAxis.evaluate(el => el.scrollWidth <= el.clientWidth), true);
    assert.match(await proposals.locator('.curve-proposal-sr').innerText(), /^Antes: 1,0000; depois: 1,0/);
    assert.match(await preview.innerText(), /1,0000 → 1,0/);
    assert.equal(await writeButton.isEnabled(), true);

    await picker.selectOption('5');
    assert.match(await active.innerText(), /^Ponto 6 ·/);
    assert.equal(await target.inputValue(), '1');
    assert.doesNotMatch(await preview.innerText(), /→/);
    await picker.selectOption('4');
    assert.match(await preview.innerText(), /→/);
    await T.tap(page, '#curveClearProposals');
    assert.equal(await target.inputValue(), '1');
    assert.doesNotMatch(await preview.innerText(), /→/);
    assert.equal(await proposals.count(), 0);
    assert.equal(await writeButton.isDisabled(), true);
    await T.tap(page, '#curvePreparePoint');
    assert.equal(await proposals.count(), 0, 'preparar de novo não ressuscita o rascunho');
    assert.equal(await writeButton.isDisabled(), true);

    const frames = await T.frames(page);
    assert.deepEqual(T.writesOf(frames.log), [], 'nenhuma escrita enviada');
    assert.deepEqual(frames.acoes, [], 'nenhuma ação enviada');
    assert.deepEqual(app.problems.page.concat(app.problems.console), []);
  } finally {
    await browser.close();
  }
});
