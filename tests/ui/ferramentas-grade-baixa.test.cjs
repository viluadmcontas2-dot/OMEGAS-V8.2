'use strict';
// Ferramentas em tela BAIXA (dono, 2026-12-25): 7 cartões + "Mais ferramentas" = grade 4x2 de cartões iguais, inteiros, sem rolar.
// O critério é a ALTURA: 802x360 ficava fora da regra de 800 px de largura.
const test = require('node:test');
const assert = require('node:assert/strict');
const T = require('./helpers/browser.cjs');

const skip = T.skipReason() || false;
let browser;
test.before(async () => { if (!skip) browser = await T.launch(); });
test.after(async () => { if (browser) await browser.close(); });

const medir = page => page.evaluate(() => {
  const grid = document.getElementById('toolAdvanced');
  const g = grid.getBoundingClientRect();
  const vis = e => !!e && e.getClientRects().length > 0 && getComputedStyle(e).visibility !== 'hidden';
  const textRect = e => { const r = document.createRange(); r.selectNodeContents(e); return r.getBoundingClientRect(); };
  const cards = [...grid.querySelectorAll(':scope > .tool-tile')].filter(vis).map(card => {
    const c = card.getBoundingClientRect();
    const h3 = card.querySelector('h3');
    const control = card.querySelector('.tool-switch') || card.querySelector('.tile-state');
    const k = control.getBoundingClientRect();
    const cortados = [...card.querySelectorAll('h3, .tile-line, .tile-state, .sw-caption b, button')].filter(vis).filter(e => e.textContent.trim()).filter(e => {
      const r = e.tagName === 'BUTTON' ? e.getBoundingClientRect() : textRect(e);
      const clip = e.scrollWidth > e.clientWidth + 1 || e.scrollHeight > e.clientHeight + 2;
      return r.top < c.top - 1 || r.bottom > c.bottom + 1 || r.left < c.left - 1 || r.right > c.right + 1 || (e.matches('h3, .tile-line, .tile-state') && clip);
    }).map(e => e.className || e.tagName);
    return {
      id: card.dataset.card, w: Math.round(c.width), h: Math.round(c.height), x: Math.round(c.left), y: Math.round(c.top),
      dentro: c.top >= g.top - 1 && c.bottom <= g.bottom + 1 && c.bottom <= innerHeight && c.right <= innerWidth + 1,
      tituloLinhas: Math.round(h3.getBoundingClientRect().height / parseFloat(getComputedStyle(h3).lineHeight)),
      toque: Math.round(card.tagName === 'BUTTON' ? c.height : k.height), base: Math.round(k.bottom - c.top), cortados,
    };
  });
  return { rola: grid.scrollHeight > grid.clientHeight + 1, cards, rodape: vis(document.getElementById('toolsPageNext')) };
});

for (const [w, h] of [[640, 360], [780, 360], [802, 360]]) {
  for (const [usb, lenta] of [[true, false], [false, false], [true, true]]) {
    test(`Ferramentas ${w}x${h} ${usb ? 'com' : 'sem'} cabo${lenta ? ' e Marcha lenta' : ''}: grade inteira, sem rolar`, { skip }, async () => {
      const app = await T.openApp(browser, { viewport: { width: w, height: h }, usb });
      const { page } = app;
      try {
        await page.evaluate(comLenta => {
          const o = window.OmegasUi.IdleMode.view;
          window.OmegasUi.IdleMode.view = p => ({ ...o(p), suggestionText: comLenta ? 'Sugestão' : '' });
        }, lenta);
        await T.route(app, 'tools'); await T.pump(page, 6, { data: true });
        const m = await medir(page);
        const resumo = JSON.stringify(m.cards);
        assert.equal(m.rola, false, resumo);
        const total = lenta ? 9 : 8;
        assert.equal(m.cards.length, total, resumo);
        assert.equal(m.cards[total - 1].id, 'mais', 'o último cartão é "Mais ferramentas"');
        assert.equal(m.rodape, false, 'sem botão solto embaixo ou em cima');
        // Com "Marcha lenta" são 8 funções: "Mais" vira uma coluna estreita ao lado, da altura das duas linhas.
        const funcoes = m.cards.filter(c => !(lenta && c.id === 'mais'));
        assert.equal(new Set(funcoes.map(c => c.x)).size, 4, resumo);
        assert.equal(new Set(funcoes.map(c => c.y)).size, 2, resumo);
        for (const c of funcoes) {
          assert.ok(c.dentro, `${c.id} inteiro na tela ${resumo}`);
          assert.ok(Math.abs(c.w - m.cards[0].w) <= 1 && Math.abs(c.h - m.cards[0].h) <= 1, `${c.id} do mesmo tamanho ${resumo}`);
          assert.equal(c.tituloLinhas, 1, `${c.id}: título em uma linha`);
          assert.deepEqual(c.cortados, [], `${c.id}: nada cortado`);
          assert.ok(c.toque >= 44, `${c.id}: toque ${c.toque}`);
          assert.ok(Math.abs(c.base - m.cards[0].base) <= 1, `${c.id}: chave e setas na mesma linha de base ${resumo}`);
        }
        await T.tap(page, '#toolAdvanced [data-card="mais"]'); await T.pump(page, 3);
        assert.equal(await page.locator('#toolsDrawer').getAttribute('data-page'), '2');
        assert.deepEqual(app.problems.page, []);
      } finally { await app.context.close(); }
    });
  }
}

test('Ferramentas 1280x720: continua com o botão "Mais ferramentas" e sem o 8º cartão extra', { skip }, async () => {
  const app = await T.openApp(browser, { viewport: { width: 1280, height: 720 }, usb: true });
  const { page } = app;
  try {
    await T.route(app, 'tools'); await T.pump(page, 6, { data: true });
    assert.equal(await page.locator('#toolsPageNext').isVisible(), true);
    assert.equal(await page.locator('#toolAdvanced [data-card="mais"]').count(), 0);
  } finally { await app.context.close(); }
});

test('Ferramentas 640x360: depois de ligar o anti-apagão, "Desfazer" e a chave cabem no cartão', { skip }, async () => {
  const app = await T.openApp(browser, { viewport: { width: 640, height: 360 }, usb: true });
  const { page } = app;
  try {
    await T.route(app, 'tools'); await T.pump(page, 6, { data: true });
    await T.tap(page, '#toolAdvanced [data-adv-switch] .sw-track'); await T.pump(page, 12, { data: true });
    assert.equal(await page.locator('#toolAdvanced [data-adv-undo-flag]').count(), 1, 'a ligação foi confirmada e há Desfazer');
    const m = await medir(page);
    const anti = m.cards.find(c => c.id === 'anti');
    assert.deepEqual(anti.cortados, [], JSON.stringify(anti));
    assert.equal(m.rola, false);
    const alturas = await page.locator('#toolAdvanced [data-card="anti"] button').evaluateAll(bs => bs.map(b => b.getBoundingClientRect().height));
    for (const h of alturas) assert.ok(h >= 44, 'toque ' + alturas);
  } finally { await app.context.close(); }
});
