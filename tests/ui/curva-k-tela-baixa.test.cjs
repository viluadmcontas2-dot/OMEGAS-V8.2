'use strict';
/* Curva K em tela baixa (deitado, 360 de altura): sem rolar, gráfico inteiro, passos e Gravar à vista. */
const test = require('node:test');
const assert = require('node:assert/strict');
const T = require('./helpers/browser.cjs');

async function withCurve(width, height, run, factors = Array.from({ length: 30 }, (_, i) => .7 + .6 * i / 29)) {
  const browser = await T.launch();
  try {
    const app = await T.openApp(browser, { viewport: { width, height }, scale: 1, usb: true });
    await app.page.evaluate(list => window.__bench.seedCurve(list), factors);
    await T.route(app, 'curve');
    await T.pump(app.page, 12, { data: true });
    await run(app);
  } finally { await browser.close(); }
}

for (const width of [640, 780, 802]) {
  test(`Curva K ${width}x360: gráfico, passos e Gravar inteiros sem rolar`, { skip: T.skipReason() || false, timeout: 45000 }, async () => {
    await withCurve(width, 360, async ({ page }) => {
      // Inteiro = o que está no centro e nos cantos é o próprio elemento (nada corta nem cobre).
      const report = await page.evaluate(() => {
        const whole = el => {
          const r = el.getBoundingClientRect();
          return r.width > 0 && [[.5, .5], [.15, .15], [.85, .15], [.15, .85], [.85, .85]].every(([fx, fy]) => {
            const hit = document.elementFromPoint(r.x + r.width * fx, r.y + r.height * fy);
            return !!hit && (el === hit || el.contains(hit));
          });
        };
        const steps = [...document.querySelectorAll('[data-curve-nudge]')];
        const boxes = steps.map(el => el.getBoundingClientRect());
        const review = document.getElementById('curveReviewButton');
        const svg = document.querySelector('#curveChart svg');
        const prepare = document.getElementById('curvePreparePoint');
        return {
          chart: whole(document.getElementById('curveChart')),
          chartHeight: svg.getBoundingClientRect().height,
          stepsWhole: steps.every(whole),
          tops: new Set(boxes.map(b => Math.round(b.top))).size,
          heights: new Set(boxes.map(b => Math.round(b.height))).size,
          smallest: Math.min(...boxes.map(b => Math.min(b.width, b.height))),
          review: whole(review),
          reviewSize: Math.min(review.getBoundingClientRect().height, review.getBoundingClientRect().width),
          prepareShown: !!prepare && prepare.getBoundingClientRect().height > 0,
          title: document.querySelector('.curve-screen .page-intro').getBoundingClientRect().height,
        };
      });
      assert.equal(report.chart, true, 'gráfico inteiro');
      assert.ok(report.chartHeight >= 112, 'gráfico legível: ' + report.chartHeight);
      assert.equal(report.stepsWhole, true, 'quatro botões de passo à vista');
      assert.equal(report.tops, 1, 'passos na mesma linha');
      assert.equal(report.heights, 1, 'passos com a mesma altura');
      assert.ok(report.smallest >= 44, 'alvo dos passos: ' + report.smallest);
      assert.equal(report.review, true, 'Gravar 100% visível');
      assert.ok(report.reviewSize >= 44, 'alvo do Gravar');
      assert.equal(report.prepareShown, false, '"Preparar este ponto" sai: escolher e digitar já bastam');
      assert.ok(report.title <= 34, 'título numa linha baixa: ' + report.title);
    });
  });
}

test('Curva K 640x360: digitar o fator e confirmar já prepara o ponto, sem gravar', { skip: T.skipReason() || false, timeout: 45000 }, async () => {
  await withCurve(640, 360, async ({ page }) => {
    await page.evaluate(() => window.__bench.ecu.clearLog());
    await page.locator('#curveTargetFactor').fill('0,85');
    await page.locator('#curveTargetFactor').press('Enter');
    assert.equal(await page.locator('#curveReviewButton').innerText(), 'Gravar 1 ponto na central');
    assert.deepEqual(T.writesOf((await T.frames(page)).log), [], 'preparar não grava');
  });
});

test('Curva K 640x360: tocar perto de uma bolinha escolhe a mais próxima do dedo', { skip: T.skipReason() || false, timeout: 45000 }, async () => {
  await withCurve(640, 360, async ({ page }) => {
    // 19 px acima da última bolinha: fora do desenho dela, dentro do alvo de 44 px, sem outra mais perto.
    const spot = await page.locator('[data-curve-dot="29"]').evaluate(el => {
      const r = el.getBoundingClientRect();
      return { x: r.x + r.width / 2, y: r.y + r.height / 2 - 19 };
    });
    await page.touchscreen.tap(spot.x, spot.y);
    await T.pump(page, 2);
    assert.equal(await page.locator('#curvePointPicker').inputValue(), '29', 'escolheu a bolinha mais próxima');
  });
});

test('Curva K 640x360: o campo do fator mostra o valor inteiro (1,0200), sem corte', { skip: T.skipReason() || false, timeout: 45000 }, async () => {
  await withCurve(640, 360, async ({ page }) => {
    const field = await page.locator('#curveTargetFactor').evaluate(el => ({ value: el.value, fits: el.scrollWidth <= el.clientWidth }));
    assert.deepEqual(field, { value: '1,0200', fits: true });
  }, Array.from({ length: 30 }, () => 16712 / 16384));
});

// Teclado do Android fechado pelo "voltar": sem Enter. O que vale é o primeiro toque fora do campo.
for (const [nome, alvo] of [['em outro lugar da tela', '#curveTitle'], ['no Gravar ainda apagado', '#curveReviewButton']]) {
  test(`Curva K 640x360: digitar e tocar ${nome} vira prévia, sem gravar`, { skip: T.skipReason() || false, timeout: 45000 }, async () => {
    await withCurve(640, 360, async ({ page }) => {
      await page.evaluate(() => window.__bench.ecu.clearLog());
      await page.locator('#curveTargetFactor').fill('0,85');
      await T.tap(page, alvo, { allowDisabled: true });
      await T.pump(page, 2);
      assert.equal(await page.locator('#curveReviewButton').innerText(), 'Gravar 1 ponto na central');
      await T.pump(page, 12, { data: true });
      assert.deepEqual(T.writesOf((await T.frames(page)).log), [], 'preparar não grava');
    });
  });
}

test('Curva K 640x360: depois de preparar pelo Gravar apagado, o segundo toque grava', { skip: T.skipReason() || false, timeout: 45000 }, async () => {
  await withCurve(640, 360, async ({ page }) => {
    await page.evaluate(() => window.__bench.ecu.clearLog());
    await page.locator('#curveTargetFactor').fill('0,85');
    await T.tap(page, '#curveReviewButton', { allowDisabled: true });
    await T.pump(page, 2);
    await T.tap(page, '#curveReviewButton');
    await T.pump(page, 12, { data: true });
    assert.equal(T.writesOf((await T.frames(page)).log).length, 1);
  });
});
