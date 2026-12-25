'use strict';
// Diagnóstico que responde "está tudo bem?" (Tarefa 6). Chromium com a bancada; as leituras da central vêm no formato
// getAdvancedParams().params[NOME] = {state, values}. Sem Chromium PULA.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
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
/** Vai passando de página até o elemento ficar inteiro dentro da área visível dos detalhes. */
async function irAte(app, seletor) {
  const dentro = () => app.page.evaluate(sel => {
    const a = document.querySelector('.diag-view').getBoundingClientRect(); const b = document.querySelector(sel).getBoundingClientRect();
    return b.left >= a.left - 1 && b.right <= a.right + 1;
  }, seletor);
  for (let i = 0; i < 60 && !(await dentro()); i += 1) await T.tap(app.page, '[data-diag-action="page-next"]');
  assert.ok(await dentro(), `não alcancei ${seletor}`);
}
const resposta = app => app.page.locator('.diag-answer').innerText();
const cartoes = app => app.page.locator('.diag-summary .diag-sum-card');

test('o topo diz o que o registro de defeitos diz, e só ele', { skip }, async () => {
  const app = await abrir([1280, 720]);
  try {
    assert.match(await resposta(app), /^Nenhum defeito na leitura feita ao conectar\n+A central vigia 7 itens\.$/);
    assert.equal(await cartoes(app).count(), 4);
    assert.match(await cartoes(app).first().innerText(), /^Defeitos guardados\s+Nenhum\s+Lido ao conectar$/i);
    const texto = await app.page.locator('.diag-summary').innerText();
    assert.doesNotMatch(texto, /vigia/);
    assert.deepEqual((await cartoes(app).nth(1).innerText()).split(/\n+/).map(t => t.trim().toLowerCase()), ['uso do gás', 'cerca de', '85%', 'do tempo no gás, segundo os contadores da central']);
    assert.doesNotMatch(await app.page.locator('[data-screen="diagnostico"]').innerText(), /Tudo certo/);
    assert.deepEqual(app.problems.page, []);
    assert.deepEqual(app.problems.console, []);
  } finally { await app.context.close(); }
});

test('sem cabo pede o cabo, mesmo com leitura antiga boa', { skip }, async () => {
  const app = await abrir([800, 480], { usb: false });
  try {
    assert.match(await resposta(app), /^Conecte o cabo da central\n+[^\n]+\.$/);
    assert.doesNotMatch(await app.page.locator('[data-screen="diagnostico"]').innerText(), /85%|Nenhum defeito|Lido ao conectar/);
  } finally { await app.context.close(); }
});

test('falta de leitura dos defeitos = "Ainda não sei"', { skip }, async () => {
  const casos = {
    'central recusou os defeitos': { params: { STATO_DIAGNOSI: { state: 'NAK', values: null } } },
    'nada lido ainda': { params: {} },
    'verificações não lidas': { params: { STATO_DIAGNOSI: ok([0, 0, 0, 0, 0]) } },
    'central não vigia nada': { params: { ...BOM, ABIL_DIAGNOSI: ok([0, 0, 0, 0, 0]) } },
  };
  for (const [nome, caso] of Object.entries(casos)) {
    const app = await abrir([800, 480], caso);
    try {
      assert.match(await resposta(app), /^Ainda não sei\n/, nome);
      assert.match(await app.page.locator('.diag-summary').innerText(), /Defeitos guardados\s+—/i, nome);
    } finally { await app.context.close(); }
  }
});

test('leitura parada: os avisos de agora viram "—"; o registro de defeitos continua', { skip }, async () => {
  const app = await abrir([800, 480]);
  try {
    assert.match(await app.page.locator('.diag-summary').innerText(), /Avisos de agora\s+Nenhum/i);
    await app.page.evaluate(() => {
      const velho = () => JSON.stringify({ ok: true, changed: true, revision: 999, data: { valid: true, sequence: 999, telemetryAgeMs: 60000, live: {} } });
      for (const ponte of [window.OmegasNative, window.OmegasV7]) {
        for (const nome of ['getPresentSnapshot', 'getPresentSnapshotIfChanged']) if (ponte && ponte[nome]) ponte[nome] = velho;
      }
    });
    await T.pump(app.page, 3);
    assert.match(await app.page.locator('.diag-summary').innerText(), /Avisos de agora\s+—/i);
    assert.match(await resposta(app), /^Nenhum defeito na leitura feita ao conectar/);
  } finally { await app.context.close(); }
});

test('defeito guardado: Atenção, nome da peça e o que fazer', { skip }, async () => {
  const app = await abrir([640, 360], { params: { ...BOM, STATO_DIAGNOSI: ok([16, 0, 0, 0, 0]) } });
  try {
    assert.match(await resposta(app), /^Atenção: Sensor de pressão do gás\n+Confira o conector e o fio do sensor de pressão do gás\.$/);
    assert.deepEqual((await cartoes(app).first().innerText()).split(/\n+/).map(s => s.trim().toLowerCase()), ['defeitos guardados', '1', 'sensor de pressão do gás · lido ao conectar']);
  } finally { await app.context.close(); }
});

test('aviso do momento não manda no topo; queda de pressão fica só nos detalhes; texto hostil escapado', { skip }, async () => {
  const alerta = a => ({ ...SNAP, realtimeIntelligence: { physicalAlerts: { activeAlerts: [a] } } });
  const app = await abrir([800, 480], { snap: alerta({ code: 'PDIFF_BAIXA_CARGA_REDUTOR', title: 'Queda de pressão do redutor em carga', activeNow: true }) });
  try {
    assert.match(await resposta(app), /^Nenhum defeito na leitura feita ao conectar/);
    assert.match(await app.page.locator('.diag-summary').innerText(), /Avisos de agora\s+Nenhum/i);
    assert.match(await app.page.locator('.diag-tech').textContent(), /Queda de pressão do redutor em carga/);
    await dar(app, { params: BOM, snap: alerta({ code: 'SATURACAO_TEMPO_GAS_BICO', activeNow: true }) });
    await T.pump(app.page, 3, { data: true });
    assert.match(await app.page.locator('.diag-summary').innerText(), /Injetores de gás no limite/);
    assert.match(await resposta(app), /^Nenhum defeito na leitura feita ao conectar/);
    await dar(app, { params: BOM, snap: alerta({ code: 'NOVO', title: '<img src=x onerror=window.__pwn=1>', activeNow: true }) });
    await T.pump(app.page, 3, { data: true });
    assert.equal(await app.page.evaluate(() => window.__pwn || 0), 0);
  } finally { await app.context.close(); }
});

test('nada sem prova: preço não informado = "—", possível causa, sem 999 cc, sem botão de reconectar', { skip }, async () => {
  const snap = { ...SNAP, config: { priceGasolineBrl: 6.2, priceGnvBrl: 4.6 }, metrics: { costPerKmBrl: 0.31, gnvMethod: 'x' }, trip: { totalCostBrl: 9.5 },
    obd: { connected: false, state: 'conectando' }, events: [{ label: 'Apagão', causeText: 'pressão do gás baixa', rpmMin: 300 }] };
  const app = await abrir([1280, 720], { snap });
  try {
    assert.match(await app.page.locator('.diag-summary').innerText(), /Procurando o leitor do carro sozinho/);
    const tudo = await app.page.locator('[data-screen="diagnostico"]').textContent();
    assert.doesNotMatch(tudo, /0,31|9,50|999|Reconectar/);
    assert.match(tudo, /Possível causa: pressão do gás baixa/);
    assert.equal((tudo.match(/Efeito não comprovado no seu carro/g) || []).length, 4);
    assert.equal(await app.page.locator('[data-diag-action="reconnect-obd"]').count(), 0);
    await T.tap(app.page, '.diag-tech > summary'); await T.pump(app.page, 2, { data: true });
    await irAte(app, '#diagPriceGas');
    await app.page.locator('#diagPriceGas').fill('6,00');
    await app.page.locator('#diagPriceGnv').fill('4,00');
    await irAte(app, '[data-diag-action="save-config"]');
    await app.page.evaluate(() => { window.OmegasNative.setDiagnosticoSettings = () => JSON.stringify({ ok: true }); });
    await T.tap(app.page, '[data-diag-action="save-config"]'); await T.pump(app.page, 3, { data: true });
    assert.match(await app.page.locator('[data-screen="diagnostico"]').textContent(), /0,31/);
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
    await irAte(app, '#diagPriceGas');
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
    const muitos = Object.fromEntries(Array.from({ length: 44 }, (_, i) => [`ITEM_${i}`, ok([i])]));
    const app = await abrir(vp, { params: { ...BOM, ...muitos } });
    try {
      await T.route(app, 'tools');
      // WebView anterior à 105 ignora qualquer regra com :has. file:// não deixa ler cssRules: troca as folhas pelo texto sem elas.
      const ui = path.resolve(__dirname, '../../app/src/main/assets/ui');
      const hrefs = await app.page.evaluate(() => [...document.querySelectorAll('link[rel="stylesheet"]')].map(l => l.getAttribute('href').split('?')[0]));
      const css = hrefs.map(h => fs.readFileSync(path.join(ui, h), 'utf8').replace(/[^{}]*:has\([^{}]*\{[^{}]*\}/g, '')).join('\n');
      await app.page.evaluate(texto => {
        const estilo = document.createElement('style'); estilo.textContent = texto;
        document.querySelector('link[rel="stylesheet"]').before(estilo);
        document.querySelectorAll('link[rel="stylesheet"]').forEach(l => l.remove());
      }, css);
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

const lista = (n, f) => Array.from({ length: n }, (_, i) => f(i));
const CHEIO = {
  params: { ...BOM, STATO_DIAGNOSI: ok([255, 255, 255, 255, 255]) },
  snap: { ...SNAP, storage: { allFilesAccess: false }, obd: { connected: false, state: 'sem_permissao' },
    events: lista(20, i => ({ label: `Evento ${i}`, causeText: 'pressão do gás baixa na retomada em subida longa', rpmMin: 400, mapBar: 0.5 })),
    suggestions: lista(12, i => ({ parameter: `Parâmetro ${i}`, currentValue: 120, suggestedValue: 126, reason: 'motivo comprido '.repeat(8), evidenceSummary: 'x'.repeat(90) })),
    drivers: lista(12, i => ({ outcome: 'DESFECHO', condition: `c${i}`, summary: 'resumo '.repeat(12) })),
    equivalenceCorrection: { mapCells: lista(18, i => ({ rpmBin: 2000 + i, petrolBinMs: 4.5, currentK: 120, suggestedK: 126, stepPct: 5, remainingPct: 2, pairCount: 9, message: 'dados insuficientes' })),
      curvePoints: lista(18, i => ({ pointIndex: i, petrolMs: 3 + i / 10, currentFactor: 1.1, suggestedFactor: 1.2, stepPct: 5, message: 'dados insuficientes' })) },
    realtimeIntelligence: { physicalAlerts: { activeAlerts: lista(3, i => ({ code: `X${i}`, title: `Aviso ${i}`, message: 'mensagem '.repeat(20), activeNow: true })) },
      kMapSteps: { steps: lista(12, i => ({ kLeft: 160, kRight: 176, jump: 16, petrolMs: 4, rpmLeft: 2000, rpmRight: 2500, plainSummary: 'degrau '.repeat(10) })),
        rampProposals: lista(24, i => ({ petrolMs: 4, rpmBin: 2000 + i, currentK: 160, proposedK: 164, deltaK: 4 })) } } },
};

for (const vp of VIEWPORTS) {
  test(`detalhes abertos com muita coisa: tudo alcançável por páginas, nada cortado, nada rola @${vp.join('x')}`, { skip }, async () => {
    const app = await abrir(vp, CHEIO);
    try {
      await T.tap(app.page, '.diag-tech > summary'); await T.pump(app.page, 3, { data: true });
      const m = await app.page.evaluate(() => {
        const view = document.querySelector('.diag-view'); const flow = view.querySelector('.diag-flow');
        const caixa = view.getBoundingClientRect(); const origem = flow.getBoundingClientRect().left;
        const passo = view.clientWidth + parseFloat(getComputedStyle(flow).columnGap);
        const rects = [];
        const walker = document.createTreeWalker(flow, NodeFilter.SHOW_TEXT);
        for (let n = walker.nextNode(); n; n = walker.nextNode()) {
          if (!n.textContent.trim()) continue;
          const range = document.createRange(); range.selectNodeContents(n);
          for (const r of range.getClientRects()) rects.push([r, n.textContent.trim().slice(0, 30)]);
        }
        for (const el of flow.querySelectorAll('button, input')) for (const r of el.getClientRects()) rects.push([r, el.id || el.textContent]);
        const cortados = []; let ultima = 0;
        for (const [r, nome] of rects) {
          const x = r.left - origem; const pagina = Math.floor((x + 1) / passo); ultima = Math.max(ultima, pagina);
          if (x - pagina * passo + r.width > view.clientWidth + 1 || r.top < caixa.top - 1 || r.bottom > caixa.bottom + 1) cortados.push(nome);
        }
        const tela = document.querySelector('[data-screen="diagnostico"]');
        return { total: rects.length, cortados: cortados.slice(0, 5), paginas: ultima + 1, rola: tela.scrollHeight > tela.clientHeight + 1 || tela.scrollWidth > tela.clientWidth + 1,
          baixo: document.querySelector('.diag-pager').getBoundingClientRect().bottom <= tela.getBoundingClientRect().bottom + 1,
          alvos: [...document.querySelectorAll('.diag-pager button, .diag-tech > summary')].every(b => b.getBoundingClientRect().height >= 44) };
      });
      assert.ok(m.total > 300, `muitos itens: ${m.total}`);
      assert.deepEqual(m.cortados, []);
      assert.equal(m.rola, false);
      assert.ok(m.baixo && m.alvos, 'botões de página à vista e com 44 px');
      const contador = () => app.page.locator('.diag-page-n').innerText();
      const [, total] = (await contador()).match(/^1 de (\d+)$/);
      assert.ok(Number(total) >= m.paginas, `o contador (${total}) alcança a última página com texto (${m.paginas})`);
      for (let i = 1; i < Number(total); i += 1) await T.tap(app.page, '[data-diag-action="page-next"]');
      assert.equal(await contador(), `${total} de ${total}`);
      assert.equal(await app.page.locator('[data-diag-action="page-next"]').isDisabled(), true);
      await T.tap(app.page, '.diag-tech > summary');
      assert.equal(await app.page.locator('.diag-tech').evaluate(d => d.open), false);
      assert.match(await resposta(app), /^Atenção: /);
    } finally { await app.context.close(); }
  });
}

test('o número é grande e, a partir de 1024 de largura, os cartões usam a altura da tela', { skip }, async () => {
  const fonte = {};
  for (const viewport of [[640, 360], [1024, 600], [1280, 720], [1920, 720]]) {
    const app = await abrir(viewport);
    try {
      const m = await app.page.evaluate(() => {
        const px = el => parseFloat(getComputedStyle(el).fontSize);
        const gas = document.querySelectorAll('.diag-sum-card')[1];
        const wrap = document.querySelector('.diag-wrap').getBoundingClientRect();
        const fim = document.querySelector('.diag-tech > summary').getBoundingClientRect().bottom;
        const cortado = [...document.querySelectorAll('.diag-sum-card')].some(c => c.scrollHeight > c.clientHeight + 1 || c.scrollWidth > c.clientWidth + 1);
        return { numero: px(gas.querySelector('b')), legenda: px(gas.querySelector('span')), sobra: wrap.bottom - fim, cortado };
      });
      fonte[viewport[0]] = m.numero;
      assert.ok(m.numero >= m.legenda * 1.6, `número pequeno em ${viewport}: ${JSON.stringify(m)}`);
      assert.equal(m.cortado, false, `cartão cortado em ${viewport}`);
      assert.ok(m.sobra >= -1, `passou da tela em ${viewport}`);
      if (viewport[0] >= 1024) assert.ok(m.sobra <= 16, `sobra ${m.sobra}px vazia em ${viewport}`);
    } finally { await app.context.close(); }
  }
  assert.ok(fonte[1280] > fonte[640], JSON.stringify(fonte));
});
