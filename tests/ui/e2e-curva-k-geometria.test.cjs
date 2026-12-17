'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const T = require('./helpers/browser.cjs');

test('Curva K: área útil da curva e controles de toque no celular', {
  skip: T.skipReason() || false,
  timeout: 120000, // seis viewports completos em runner hospedado lento; as asserções de geometria/toque permanecem iguais
}, async () => {
  const browser = await T.launch();
  try {
    const cases = [
      { width: 360, height: 640, plotWidth: 276, plotHeight: 145 },
      { width: 360, height: 800, plotWidth: 276, plotHeight: 145 },
      { width: 390, height: 844, plotWidth: 306, plotHeight: 145 },
      { width: 800, height: 360, plotWidth: 250, plotHeight: 112 },
      { width: 431, height: 957, plotWidth: 335, plotHeight: 150, font: true },
      { width: 957, height: 431, plotWidth: 300, plotHeight: 112, font: true },
    ];
    for (const { width, height, plotWidth, plotHeight, font } of cases) {
      const app = await T.openApp(browser, { viewport: { width, height }, scale: 3, usb: true });
      try {
        const { page } = app;
        await page.evaluate(() => {
          window.__bench.seedCurve(Array.from({ length: 30 }, (_, i) => .7 + .6 * i / 29));
          window.__bench.ecu.clearLog();
        });
        if (font) await page.evaluate(() => { document.documentElement.style.fontSize = '110%'; });
        await T.route(app, 'map');\n        await T.route(app, 'curve');
        await T.pump(page, 12, { data: true });
        const plot = page.locator('#curveChart .curve-line.actual');
        await plot.waitFor({ state: 'attached' });
        const bounds = await plot.evaluate(path => {
          const { x, y, width, height } = path.getBBox();
          const ctm = path.getScreenCTM();
          const from = new DOMPoint(x, y).matrixTransform(ctm);
          const to = new DOMPoint(x + width, y + height).matrixTransform(ctm);
          const svg = path.ownerSVGElement.getBoundingClientRect();
          return {
            width: to.x - from.x, height: to.y - from.y,
            contained: from.x >= svg.left - 1 && to.x <= svg.right + 1
              && from.y >= svg.top - 1 && to.y <= svg.bottom + 1,
          };
        });
        const viewport = width + 'x' + height;
        assert.ok(bounds.contained, viewport + ': traçado precisa estar dentro do SVG visível');
        assert.ok(bounds.width >= plotWidth, viewport + ': largura plotada = ' + bounds.width.toFixed(1));
        assert.ok(bounds.height >= plotHeight, viewport + ': altura plotada = ' + bounds.height.toFixed(1));
        for (const target of ['#curvePointPicker', '[data-curve-nudge="0.01"]', '#curveReviewButton']) {
          const control = page.locator(target);
          await control.scrollIntoViewIfNeeded();
          assert.ok(await control.evaluate(el => {
            const r = el.getBoundingClientRect();
            const hit = document.elementFromPoint(r.x + r.width / 2, r.y + r.height / 2);
            return r.width >= 48 && r.height >= 48 && (el === hit || el.contains(hit));
          }), viewport + ': alvo de toque descoberto de 48×48 CSS px: ' + target);
        }
        if (height === 800 || width === 800) {
          // As áreas de toque dos pontos vizinhos se sobrepõem. Tocar no
          // centro visível não pode selecionar o ponto desenhado por cima.
          const node = page.locator('[data-curve-dot="10"]');
          await node.scrollIntoViewIfNeeded();
          const from = await node.evaluate(el => {
            const hit = new DOMPoint(el.cx.baseVal.value, el.cy.baseVal.value).matrixTransform(el.getScreenCTM());
            return { x: hit.x, y: hit.y, id: 1 };
          });
          const cdp = await app.context.newCDPSession(page);
          await cdp.send('Input.dispatchTouchEvent', { type: 'touchStart', touchPoints: [from] });
          await cdp.send('Input.dispatchTouchEvent', { type: 'touchMove', touchPoints: [{ ...from, y: from.y - 23 }] });
          await cdp.send('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] });
          assert.match(await page.locator('#curveActivePoint').innerText(), /^Ponto 11 ·/);
          assert.equal(await page.locator('#curveProposalList > div').count(), 1);
          assert.match(await page.locator('#curveReviewButton').innerText(), /Gravar 1 ponto na central/);
        }
        const frames = await T.frames(page);
        assert.deepEqual(T.writesOf(frames.log), []);
        assert.deepEqual(frames.acoes, []);
        assert.deepEqual(app.problems.page.concat(app.problems.console), []);
      } finally {
        await app.context.close();
      }
    }
  } finally {
    await browser.close();
  }
});
