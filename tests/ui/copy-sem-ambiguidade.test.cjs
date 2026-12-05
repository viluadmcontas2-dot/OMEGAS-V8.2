'use strict';
// Regra do dono (2026-10-19): TODO texto precisa ser entendido por um usuário extremamente leigo. Aqui o que dá para provar por máquina:
// nunca "Rotação máxima" solta (sempre "Rotação máxima para agir"), nunca número sem dizer de quê, nenhuma sigla técnica na tela de valores.
const test = require('node:test');
const assert = require('node:assert/strict');
const T = require('./helpers/browser.cjs');
const U = require('./helpers/ux-cenarios.cjs');
const skip = T.skipReason() || false;
let browser;
test.before(async () => { if (!skip) browser = await T.launch(); });
test.after(async () => { if (browser) await browser.close(); });
const SIGLAS = /\b(ECU|ANTI_STALLO|FLAG|CONF3|SetVector|u16|ACK|NAK|hex|0x[0-9A-F]+|serial|readback|backpressure)\b/i;

test('textos da tela de valores: sem ambiguidade e sem sigla (em todas as abas da explicação)', { skip }, async () => {
  const app = await T.openApp(browser, { viewport: { width: 1280, height: 720 }, usb: true });
  const { page } = app;
  try {
    await U.abrirValores(app);
    const coletar = () => page.evaluate(() => [...document.querySelectorAll('.values-view p, .values-view li, .values-view button, .values-view label, .values-view caption')].map(e => e.innerText.trim()).filter(Boolean));
    const blocos = [];
    blocos.push(...await coletar());
    const textos = [await U.text(page, '.values-view')];
    await T.tap(page, '[data-adv-open-view="info"]'); await T.pump(page, 2);
    const abas = await page.locator('[data-adv-info-tab]').count();
    for (let i = 0; i < abas; i++) { await page.locator('[data-adv-info-tab]').nth(i).click(); await T.pump(page, 1); textos.push(await U.text(page, '.vv-info-full')); blocos.push(...await coletar()); }
    const tudo = textos.join('\n');
    for (const m of tudo.matchAll(/Rotação máxima(?! para agir)/g)) assert.fail('"Rotação máxima" solta (rotação de quê?): …' + tudo.slice(Math.max(0, m.index - 30), m.index + 60));
    assert.doesNotMatch(tudo, SIGLAS, 'sigla técnica na tela');
    for (const frase of blocos.join('\n').split(/(?<=[.!?])\s+/)) assert.ok(frase.length < 260, 'frase longa demais para leigo: ' + frase.slice(0, 80));
    assert.doesNotMatch(tudo, /valores ideais|já são os recomendados|baixar não economiza|a cada duas voltas|Atua \(vezes por hora\)/i);
    assert.match(tudo, /sem dados|não há dados|não permitem/i);
  } finally { await app.context.close(); }
});


test('nenhuma aba principal mostra siglas sem explicar ao motorista', { skip }, async () => {
  const app = await T.openApp(browser, { viewport: {width:1280, height:720}, usb:true });
  try {
    for (const route of ['autocal','refino','map','curve','tools']) {
      await T.route(app, route); await T.pump(app.page, 3);
      // Barra do topo (dono, 2026-12-05): rótulos curtos MAP/RPM/T.inj/PRESS. são permitidos, desde que cada célula explique no toque (title).
      const sem = await app.page.evaluate(() => [...document.querySelectorAll('#liveBar .live-cell small')].filter(s => !(s.closest('.live-cell').title || '').trim()).map(s => s.innerText));
      assert.deepEqual(sem, [], 'célula da barra sem explicação: ' + route);
      const text = await app.page.evaluate(() => { const rot = [...document.querySelectorAll('#liveBar .live-cell small')]; rot.forEach(n => { n.style.display = 'none'; }); const t = document.body.innerText; rot.forEach(n => { n.style.display = ''; }); return t; });
      assert.doesNotMatch(text, /\b(ECU|MAP|ACK|NAK|readback|runtime|snapshot)\b/, route);
    }
    await T.route(app, 'tools'); await T.tap(app.page, '#toolsPageNext'); await T.pump(app.page, 2);
    await T.tap(app.page, '[data-tool-open-sessions]'); await T.pump(app.page, 3, { data: true });
    const sessionText = await app.page.evaluate(() => { const rot = [...document.querySelectorAll('#liveBar .live-cell small')]; rot.forEach(n => { n.style.display = 'none'; }); const t = document.body.innerText; rot.forEach(n => { n.style.display = ''; }); return t; });
    assert.doesNotMatch(sessionText, /\b(ECU|MAP|ACK|NAK|readback|runtime|snapshot)\b/, 'sessions');
  } finally { await app.context.close(); }
});
