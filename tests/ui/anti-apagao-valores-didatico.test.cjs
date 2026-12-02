'use strict';
// Regras do dono (2026-10-19): quem nunca mexeu entende, sabe para que lado mexer e CADA TOQUE em − / + grava na hora (sem botão Gravar,
// sem janela de pergunta, sem rolagem). Telas: principal (cinco campos e "como funciona") e explicação completa (um assunto por aba).
// Rótulos e unidades são o contrato da interface, não confirmação do efeito dos ajustes no firmware.
const test = require('node:test');
const assert = require('node:assert/strict');
const T = require('./helpers/browser.cjs');
const U = require('./helpers/ux-cenarios.cjs');
const skip = T.skipReason() || false;
const VPS = { '1280x720': { width: 1280, height: 720 }, '1024x600': { width: 1024, height: 600 }, '800x480': { width: 800, height: 480 } };
const CAMPOS = [['Rotação máxima para agir', 'rpm', '6.000'], ['Queda de rotação para agir', 'rpm/ciclo', '1.000'],
  ['Espera para sair do gás', 'ms', '10.000'], ['Folga para não ficar trocando', 'rpm/ciclo', '1.000'], ['Queda para parar de agir', 'rpm/ciclo', '1.000']];
const ABAS = ['como', 'f0', 'f1', 'f2', 'f3', 'f4', 'carro', 'nao'];
let browser;
test.before(async () => { if (!skip) browser = await T.launch(); });
test.after(async () => { if (browser) await browser.close(); });

for (const [nome, vp] of Object.entries(VPS)) {
  test(`os cinco ajustes ficam expostos em cards, com − / +, e a tela NÃO rola @${nome}`, { skip }, async () => {
    const app = await T.openApp(browser, { viewport: vp, usb: true });
    const { page } = app;
    try {
      await U.abrirValores(app);
      const cards = page.locator('.values-view [data-field]');
      assert.deepEqual(await cards.evaluateAll(es => es.map(e => Number(e.dataset.field))), [0, 1, 2, 3, 4], 'cinco cards distintos, na ordem da interface');
      assert.equal(await page.locator('[data-adv-open-view="extras"]').count(), 0, 'sem botão de "ajustes extras"');
      for (const [i, [rotulo, unidade, exemploLargo]] of CAMPOS.entries()) {
        const box = cards.nth(i);
        assert.ok(await box.isVisible(), `card ${i} visível`);
        const input = box.getByLabel(rotulo, { exact: true });
        assert.equal(await input.count(), 1, `campo ${i}: um controle numérico rotulado`);
        assert.match((await input.inputValue()).trim(), /^\d+(?:\.\d{3})*$/, `campo ${i}: o número aparece`);
        assert.equal((await box.locator('.num-unit').innerText()).trim(), unidade, `campo ${i}: unidade exibida`);
        assert.deepEqual(await box.locator('[data-adv-step]').evaluateAll(es => es.map(e => e.dataset.advStep)), [`${i}:-1`, `${i}:1`]);
        for (const botao of await box.locator('[data-adv-step]').all()) {
          const bs = await botao.boundingBox();
          assert.ok(bs && bs.height >= 50 && bs.width >= 44, `campo ${i}: botão −/+ grande o bastante: ${JSON.stringify(bs)}`);
        }
        const bi = await input.boundingBox();
        assert.ok(bi && (i !== 0 || bi.width >= 60), `campo ${i}: largura do controle ${bi?.width}px`);
        const larguras = await input.evaluate((el, exemplo) => {
          const css = getComputedStyle(el);
          const ctx = document.createElement('canvas').getContext('2d');
          ctx.font = `${css.fontWeight} ${css.fontSize} ${css.fontFamily}`;
          const spacing = Number.parseFloat(css.letterSpacing) || 0;
          const medir = v => ctx.measureText(v).width + v.length * spacing;
          return { disponivel: el.clientWidth - Number.parseFloat(css.paddingLeft) - Number.parseFloat(css.paddingRight),
            necessario: Math.ceil(Math.max(medir(el.value), medir(exemplo))) };
        }, exemploLargo);
        assert.ok(larguras.disponivel >= larguras.necessario,
          `campo ${i}: número deve caber no controle (${JSON.stringify(larguras)})`);
      }
      const rola = await page.evaluate(() => { const v = document.querySelector('.values-view'); return v.scrollHeight > v.clientHeight + 1 || v.scrollWidth > v.clientWidth + 1; });
      assert.equal(rola, false, 'a tela não pode rolar (nem para baixo nem para o lado)');
      const cortado = await page.evaluate(() => [...document.querySelectorAll('.vv-card, .vv-info')].filter(e => e.scrollHeight > e.clientHeight + 2).map(e => e.className + ' ' + e.textContent.slice(0, 30)));
      assert.deepEqual(cortado, [], 'nenhum card com texto cortado');
      await U.foto(page, `valores-${nome}`);
      assert.deepEqual(app.problems.page, []);
    } finally { await app.context.close(); }
  });

  test(`a explicação completa cabe sem cortar em nenhuma aba @${nome}`, { skip }, async () => {
    const app = await T.openApp(browser, { viewport: vp, usb: true });
    const { page } = app;
    try {
      await U.abrirValores(app);
      await T.tap(page, '[data-adv-open-view="info"]'); await T.pump(page, 2);
      const abas = page.locator('[data-adv-info-tab]');
      assert.deepEqual(await abas.evaluateAll(es => es.map(e => e.dataset.advInfoTab)), ABAS, 'Como funciona + cinco ajustes + Seu carro + NÃO é');
      for (const aba of ABAS) {
        await page.locator(`[data-adv-info-tab="${aba}"]`).click(); await T.pump(page, 1);
        assert.deepEqual(await page.locator('[data-adv-info-tab][aria-pressed="true"]').evaluateAll(es => es.map(e => e.dataset.advInfoTab)), [aba]);
        const conteudo = page.locator('.vv-info-full');
        assert.ok(await conteudo.isVisible(), `aba ${aba}: explicação visível`);
        if (/^f[0-4]$/.test(aba)) {
          assert.equal((await conteudo.locator('h4').innerText()).trim(), CAMPOS[Number(aba[1])][0]);
        }
        const cortado = await page.evaluate(() => { const e = document.querySelector('.vv-info-full'); const v = document.querySelector('.values-view'); return [e.scrollHeight > e.clientHeight + 2, v.scrollHeight > v.clientHeight + 2]; });
        assert.deepEqual(cortado, [false, false], `aba ${aba}: texto cortado`);
      }
      assert.deepEqual(app.problems.page, []);
    } finally { await app.context.close(); }
  });
}

test('o texto da interface explica quando age e distingue corte de injeção, citando números do log', { skip }, async () => {
  const app = await T.openApp(browser, { viewport: VPS['1280x720'], usb: true });
  const { page } = app;
  try {
    await U.abrirValores(app);
    await T.tap(page, '[data-adv-open-view="info"]'); await T.pump(page, 2);
    const quando = await page.locator('.vv-how').innerText();
    assert.match(quando, /cai de repente/); assert.match(quando, /abaixo de 1\.600 rpm/); assert.match(quando, /embreagem/);
    assert.match(await page.locator('.vv-info-full').innerText(), /Rotação máxima para agir/);
    await page.locator('[data-adv-info-tab="nao"]').click(); await T.pump(page, 1);
    const tudo = await page.locator('.vv-info-full').innerText();
    assert.match(tudo, /Não é o corte de injeção/);
    assert.match(tudo, /Saída do corte/, 'aponta para o cartão do corte');
    assert.match(tudo, /447 rpm/); assert.match(tudo, /680 rpm/);
    await page.locator('[data-adv-info-tab="f0"]').click(); await T.pump(page, 1);
    assert.match(await page.locator('.vv-info-full').innerText(), /Se precisar de mais/);
  } finally { await app.context.close(); }
});

test('SEM ATRITO: um toque em + grava na hora (sem botão Gravar, sem janela) e avisa "Gravado e conferido"', { skip }, async () => {
  const app = await T.openApp(browser, { viewport: VPS['1280x720'], usb: true });
  const { page } = app;
  try {
    await U.abrirValores(app);
    assert.equal(await page.locator('[data-adv-save]').count(), 0, 'não existe botão Gravar: o toque já é a ordem');
    await page.evaluate(() => {
      window.__janelaVista = false;
      const layer = document.getElementById('toolsLayer');
      new MutationObserver(() => { if (!layer.hidden && layer.querySelector('[data-adv-confirm],[data-adv-cancel]')) window.__janelaVista = true; })
        .observe(layer, { attributes: true, childList: true, subtree: true });
    });
    await U.clearLog(page);
    await T.tap(page, '[data-field="0"] [data-adv-step="0:1"]');
    await T.pump(page, 10);
    assert.deepEqual(await U.anti5(page), [1650, 100, 1500, 2, 20], 'a central tem o novo valor depois de UM toque');
    assert.deepEqual(await U.ecuWrites(page), U.quadroValores([1650, 100, 1500, 2, 20]), 'um quadro, exato');
    assert.equal(await page.evaluate(() => window.__janelaVista), false, 'nenhuma janela de pergunta');
    assert.match(await U.text(page, '.vv-status'), /Gravado e conferido/, 'o aviso está na própria tela');
    assert.deepEqual(app.problems.page, []);
  } finally { await app.context.close(); }
});

test('toques rápidos em + não se perdem: o último valor chega à central (grava em seguida, sem relógio)', { skip }, async () => {
  const app = await T.openApp(browser, { viewport: VPS['1280x720'], usb: true });
  const { page } = app;
  try {
    await U.abrirValores(app);
    await page.evaluate(() => window.OmegasApp.scheduler.stop()); // determinístico: só o teste gira os ciclos
    const mais = '[data-field="0"] [data-adv-step="0:1"]:not([disabled])';
    for (let k = 0; k < 3; k++) { await page.waitForSelector(mais, { state: 'visible' }); await T.tap(page, mais); }   // sem pausa de relógio entre os toques
    await T.pump(page, 40);
    assert.deepEqual(await U.anti5(page), [1750, 100, 1500, 2, 20], 'três toques de +50 = 1750 na central');
    assert.equal(await page.locator('#advField0').inputValue(), '1.750');
  } finally { await app.context.close(); }
});

test('o botão − e o limite: nunca passa da faixa do original e grava para baixo também', { skip }, async () => {
  const app = await T.openApp(browser, { viewport: VPS['1280x720'], usb: true });
  const { page } = app;
  try {
    await U.abrirValores(app);
    await T.tap(page, '[data-field="0"] [data-adv-step="0:-1"]'); await T.pump(page, 10);
    assert.deepEqual(await U.anti5(page), [1550, 100, 1500, 2, 20]);
    await T.tap(page, '[data-adv-undo-values]'); await T.pump(page, 10);
    assert.deepEqual(await U.anti5(page), [1600, 100, 1500, 2, 20], 'Desfazer volta ao anterior, também em um toque');
  } finally { await app.context.close(); }
});
