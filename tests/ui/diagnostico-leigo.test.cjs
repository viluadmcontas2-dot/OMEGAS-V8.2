'use strict';
// Diagnóstico que responde "está tudo bem?" (Tarefa 6). Chromium com a bancada; as leituras da central vêm no formato
// getAdvancedParams().params[NOME] = {state, values}. Sem Chromium PULA.
const test = require('node:test');
const assert = require('node:assert/strict');
const T = require('./helpers/browser.cjs');

const skip = T.skipReason() || false;
let browser;
test.before(async () => { if (!skip) browser = await T.launch(); });
test.after(async () => { if (browser) await browser.close(); });

const VIEWPORTS = [[640, 360], [800, 480], [1280, 720]];
const ok = values => ({ state: 'OK', values });
const BOM = { STATO_DIAGNOSI: ok([0, 0, 0, 0, 0]), ABIL_DIAGNOSI: ok([49, 3, 160, 0, 0]), TEMPO_GAS: ok([3031]), TEMPO_BENZINA: ok([548]) };
const SNAP = { ok: true, live: { hasMp48: true }, obd: { connected: false }, realtimeIntelligence: { physicalAlerts: { activeAlerts: [] } } };

async function abrir(viewport, { usb = true, params = BOM, snap = SNAP } = {}) {
  const app = await T.openApp(browser, { viewport: { width: viewport[0], height: viewport[1] }, usb });
  await dar(app, { params, snap });
  await T.route(app, 'diagnostico');
  await T.pump(app.page, 3, { data: usb });
  return app;
}
async function dar(app, { params, snap }) {
  await app.page.evaluate(({ params, snap }) => {
    window.OmegasAutoCal.getAdvancedParams = () => JSON.stringify({ ok: true, params });
    window.OmegasNative.getDiagnosticoSnapshot = () => JSON.stringify(snap);
  }, { params, snap });
}
const resposta = app => app.page.locator('.diag-answer').innerText();
const cartoes = app => app.page.locator('.diag-summary .diag-sum-card');

test('tudo certo só com cabo, leitura atual, sem defeito e sem alerta', { skip }, async () => {
  const app = await abrir([1280, 720]);
  try {
    assert.match(await resposta(app), /^Tudo certo\n+Nada a fazer agora\.$/);
    assert.equal(await cartoes(app).count(), 4);
    const texto = await app.page.locator('.diag-summary').innerText();
    assert.match(texto, /Nenhum defeito guardado\s+A central vigia 7 itens\./);
    assert.match(texto, /85% do tempo de motor no gás/);
    assert.deepEqual(app.problems.page, []);
    assert.deepEqual(app.problems.console, []);
  } finally { await app.context.close(); }
});

test('sem cabo pede o cabo, mesmo com leitura antiga boa', { skip }, async () => {
  const app = await abrir([800, 480], { usb: false });
  try {
    assert.match(await resposta(app), /^Conecte o cabo da central\n+[^\n]+\.$/);
    assert.doesNotMatch(await app.page.locator('[data-screen="diagnostico"]').innerText(), /Tudo certo|85%|Nenhum defeito/);
  } finally { await app.context.close(); }
});

test('falta de leitura nunca vira "Tudo certo"', { skip }, async () => {
  const casos = {
    'central recusou os defeitos': { params: { STATO_DIAGNOSI: { state: 'NAK', values: null } } },
    'nada lido ainda': { params: {} },
    'sem quadro da central': { snap: { ...SNAP, live: { hasMp48: false } } },
    'alertas não informados': { snap: { ok: true, live: { hasMp48: true } } },
    'central não vigia nada': { params: { ...BOM, ABIL_DIAGNOSI: ok([0, 0, 0, 0, 0]) } },
  };
  for (const [nome, caso] of Object.entries(casos)) {
    const app = await abrir([800, 480], caso);
    try {
      assert.match(await resposta(app), /^Ainda não sei\n/, nome);
    } finally { await app.context.close(); }
  }
});

test('leitura parada (velha) deixa de valer', { skip }, async () => {
  const app = await abrir([800, 480]);
  try {
    assert.match(await resposta(app), /^Tudo certo/);
    await app.page.evaluate(() => {
      const velho = () => JSON.stringify({ ok: true, changed: true, revision: 999, data: { valid: true, sequence: 999, telemetryAgeMs: 60000, live: {} } });
      for (const ponte of [window.OmegasNative, window.OmegasV7]) {
        for (const nome of ['getPresentSnapshot', 'getPresentSnapshotIfChanged']) if (ponte && ponte[nome]) ponte[nome] = velho;
      }
    });
    await T.pump(app.page, 3);
    assert.match(await resposta(app), /^Ainda não sei\n/);
  } finally { await app.context.close(); }
});

test('defeito guardado: Atenção, nome da peça e o que fazer', { skip }, async () => {
  const app = await abrir([640, 360], { params: { ...BOM, STATO_DIAGNOSI: ok([16, 0, 0, 0, 0]) } });
  try {
    assert.match(await resposta(app), /^Atenção: Sensor de pressão do gás\n+Confira o conector e o fio do sensor de pressão do gás\.$/);
    assert.match(await app.page.locator('.diag-summary').innerText(), /1 defeito guardado/);
  } finally { await app.context.close(); }
});

test('alerta do momento: Atenção em português, sem sigla, texto hostil escapado', { skip }, async () => {
  const alerta = a => ({ ...SNAP, realtimeIntelligence: { physicalAlerts: { activeAlerts: [a] } } });
  const app = await abrir([800, 480], { snap: alerta({ code: 'PDIFF_BAIXA_CARGA_REDUTOR', title: 'x', activeNow: true }) });
  try {
    assert.match(await resposta(app), /^Atenção: pressão do gás caiu ao acelerar\n+Leve o carro a um instalador de GNV antes de mexer nos ajustes\.$/);
    assert.match(await app.page.locator('.diag-summary').innerText(), /Pressão do gás caiu ao acelerar/);
    await dar(app, { params: BOM, snap: alerta({ code: 'NOVO', title: '<img src=x onerror=window.__pwn=1>', activeNow: true }) });
    await T.pump(app.page, 3, { data: true });
    assert.match(await resposta(app), /^Atenção: aviso da central/);
    assert.equal(await app.page.evaluate(() => window.__pwn || 0), 0);
  } finally { await app.context.close(); }
});

for (const vp of VIEWPORTS) {
  test(`visão principal sem rolagem e sem jargão @${vp.join('x')}`, { skip }, async () => {
    const piorCaso = { params: { ...BOM, STATO_DIAGNOSI: ok([255, 255, 255, 255, 255]) },
      snap: { ...SNAP, storage: { allFilesAccess: false }, obd: { connected: false, state: 'sem_permissao' },
        realtimeIntelligence: { physicalAlerts: { activeAlerts: ['PDIFF_BAIXA_CARGA_REDUTOR', 'SATURACAO_TEMPO_GAS_BICO', 'X'].map(code => ({ code, activeNow: true })) } } } };
    for (const caso of [{}, piorCaso, { usb: false }]) {
      const app = await abrir(vp, caso);
      try {
        const tela = app.page.locator('[data-screen="diagnostico"]');
        const m = await tela.evaluate(el => ({ sh: el.scrollHeight, ch: el.clientHeight, sw: el.scrollWidth, cw: el.clientWidth }));
        assert.ok(m.sh <= m.ch + 1, `rola na vertical: ${m.sh} > ${m.ch}`);
        assert.ok(m.sw <= m.cw + 1, `rola de lado: ${m.sw} > ${m.cw}`);
        const limite = (await tela.boundingBox());
        for (const box of [await app.page.locator('.diag-answer').boundingBox(), await app.page.locator('.diag-tech > summary').boundingBox()]) {
          assert.ok(box.y + box.height <= limite.y + limite.height + 1, 'resposta e Detalhes à vista');
        }
        assert.ok((await app.page.locator('.diag-tech > summary').boundingBox()).height >= 44, 'alvo de toque');
        // texto cortado dentro de um cartão também é rolagem escondida
        const cortados = await cartoes(app).evaluateAll(list => list.filter(c => c.scrollHeight > c.clientHeight + 1).map(c => c.innerText));
        assert.deepEqual(cortados, []);
        assert.equal(await app.page.locator('.diag-tech').evaluate(d => d.open), false);
        assert.doesNotMatch(await tela.innerText(), /\b(RPM|MAP|ECU|OBD|MP48|STFT|LTFT|Pdiff|ciclo)\b|MUL_ACT|Par 1:1/i);
        assert.doesNotMatch(await tela.innerHTML(), /antigravity|patch|MUL_ACT|Par 1:1/i);
      } finally { await app.context.close(); }
    }
  });
}

test('atualização automática não fecha os detalhes nem apaga o que foi digitado', { skip }, async () => {
  const app = await abrir([1280, 720]);
  try {
    await T.tap(app.page, '.diag-tech > summary');
    const preco = app.page.locator('#diagPriceGas');
    await preco.scrollIntoViewIfNeeded();
    await preco.fill('7,77');
    for (const [rpm, foco] of [[900, true], [1500, false]]) {
      if (!foco) await preco.evaluate(el => el.blur());
      await dar(app, { params: BOM, snap: { ...SNAP, live: { hasMp48: true, rpm }, sessionId: `s${rpm}`, config: { priceGasolineBrl: 6.2 } } });
      await T.pump(app.page, 3, { data: true });
      assert.match(await app.page.locator('.diag-tech').innerText(), new RegExp(`s${rpm}`), 'atualizou de fato');
      assert.equal(await app.page.locator('.diag-tech').evaluate(d => d.open), true);
      assert.equal(await preco.inputValue(), '7,77');
    }
  } finally { await app.context.close(); }
});

for (const vp of VIEWPORTS) {
  test(`"Tudo que a central informa" aberta não passa por baixo dos outros cartões @${vp.join('x')}`, { skip }, async () => {
    const app = await abrir(vp);
    try {
      await T.route(app, 'tools');
      await T.tap(app.page, '[data-adv-open="outras"]'); await T.pump(app.page, 3, { data: true });
      await T.tap(app.page, '.derivado-nomes > summary'); await T.pump(app.page, 6, { data: true });
      const m = await app.page.evaluate(() => {
        const painel = document.querySelector('.painel-derivado');
        const fim = painel.getBoundingClientRect().bottom;
        return { aberta: painel.querySelector('.derivado-nomes').open, lista: painel.querySelector('.derivado-nomes ul').getBoundingClientRect().bottom, fim,
          proximo: painel.nextElementSibling ? painel.nextElementSibling.getBoundingClientRect().top : Infinity };
      });
      assert.equal(m.aberta, true, 'continua aberta depois das atualizações');
      assert.ok(m.lista <= m.fim + 1, `lista vaza do quadro: ${m.lista} > ${m.fim}`);
      assert.ok(m.proximo >= m.fim - 1, `próximo cartão por cima: ${m.proximo} < ${m.fim}`);
    } finally { await app.context.close(); }
  });
}
