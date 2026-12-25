'use strict';
const assert = require('node:assert/strict');
const test = require('node:test');
const path = require('node:path');
const T = require(path.join(process.env.OMEGAS_UI_TEST_ROOT || path.resolve(__dirname, '../..'), 'tests/ui/helpers/browser.cjs'));
const variants = [
  ['S20, área útil em paisagem', 874, 407],
  ['celular estreito em paisagem', 640, 360],
  ['celular em retrato', 406, 870],
  ['central Full HD', 1920, 1080],
];
const reason = T.skipReason();

for (const [name, width, height] of variants) {
  test(name + ': cinco ajustes sem sobreposição e acessíveis com toque', { skip: reason || false }, async () => {
    const browser = await T.launch();
    try {
      const app = await T.openApp(browser, { viewport: { width, height }, usb: true });
      try {
        const page = app.page;
        await T.route(app, 'tools');
        await T.tap(page, '[data-adv-open="valores"]');
        if (await page.locator('#toolAdvanced [data-adv-fine]').count()) { await T.tap(page, '#toolAdvanced [data-adv-fine]'); await T.pump(page, 2); }   // os números finos ficam em "Ajuste fino"
        const state = await page.evaluate(() => {
          const grid = document.querySelector('#toolAdvanced .values-view .grp-grid');
          const footer = grid.nextElementSibling;
          const box = e => e.getBoundingClientRect();
          const intersects = (a, b) =>
            Math.min(a.right, b.right) - Math.max(a.left, b.left) > 1 &&
            Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top) > 1;
          const cards = [...grid.children];
          const fields = cards.filter(c => c.matches('.vv-card[data-field]'));
          const overlaps = cards.flatMap((a, i) => cards.slice(i + 1).filter(b =>
            intersects(box(a), box(b))).map(b => [a.dataset.item, b.dataset.item]));
          const fullSteps = fields.filter(card => {
            const step = card.querySelector('.num-stepper');
            if (!step) return false;
            const c = box(card), g = box(grid), s = box(step);
            if (s.left < c.left - 1 || s.right > c.right + 1 ||
                s.top < c.top - 1 || s.bottom > c.bottom + 1) return false;
            grid.scrollTop += s.top - g.top - Math.max(0, (g.height - s.height) / 2);
            const visible = box(step);
            return visible.top >= g.top - 1 && visible.bottom <= g.bottom + 1 &&
              visible.left >= g.left - 1 && visible.right <= g.right + 1;
          }).length;
          return { fields: fields.map(c => Number(c.dataset.field)), overlaps, fullSteps,
            footerFits: !!footer && box(grid).bottom <= box(footer).top + 1 &&
              box(footer).bottom <= innerHeight + 1 };
        });
        assert.deepEqual(state.fields, [0, 1, 2, 3, 4]);
        assert.deepEqual(state.overlaps, [], 'cartões não podem ocupar a mesma área');
        assert.equal(state.fullSteps, 5, 'todos os controles inteiros, após rolar se preciso');
        assert.ok(state.footerFits, 'rodapé separado da lista e dentro da tela');
        assert.deepEqual(app.problems.page, []);
      } finally { await app.context.close(); }
    } finally { await browser.close(); }
  });
}
