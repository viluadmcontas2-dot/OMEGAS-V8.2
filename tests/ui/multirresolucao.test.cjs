// Mede a UI real da WebView no Chromium, sem Android e sem tocar na central.
const assert = require('node:assert/strict');
const test = require('node:test');
const path = require('node:path');
const { pathToFileURL } = require('node:url');
let chromium;
try { ({ chromium } = require('playwright')); } catch (e) {
  if (e.code !== 'MODULE_NOT_FOUND') throw e;
}
const root = process.env.OMEGAS_UI_TEST_ROOT || path.resolve(__dirname, '../..');
const { fakeBridge } = require(path.join(root, 'tools/ci/_ponte_falsa.cjs'));
const appURL = pathToFileURL(path.join(root, 'app/src/main/assets/ui/index.html')).href;
const routes = ['overview', 'autocal', 'refino', 'map', 'curve', 'tools'];
const matrix = [
  // Device pixels are represented with CSS width/height × DPR; no physical phone is contacted.
  ['720×1180 retrato @2', 360, 590, 2, true],
  ['1180×720 paisagem @2', 590, 360, 2, false, true],
  ['1080×2400 retrato @3', 360, 800, 3, true],
  ['2400×1080 paisagem @3', 800, 360, 3, false],
  ['720×1180 retrato @2, fonte 130%', 360, 590, 2, true, false, 1.3],
  ['1080×2400 retrato @3, fonte 130%', 360, 800, 3, true, false, 1.3],
  ['1180×720 paisagem @2, fonte 130%', 590, 360, 2, false, true, 1.3],
  ['2400×1080 paisagem @3, fonte 130%', 800, 360, 3, false, false, 1.3],
  ['telefone compacto', 360, 640, 3, true],
  ['telefone grande', 412, 915, 2.625, true],
  ['1080×1920', 1080, 1920, 1, true],
  ['telefone paisagem compacto', 640, 360, 3, false, true],
  ['telefone paisagem', 740, 360, 3, false, true],
  ['central 800×480', 800, 480, 1, false],
  ['central 1024×600', 1024, 600, 1, false],
  ['central 1280×720', 1280, 720, 1, false],
  ['1920×1080', 1920, 1080, 1, false],
];

test('seis destinos, leituras ao vivo e ícones decorativos cabem em ' + matrix.length + ' combinações de tela e fonte', {
  skip: !chromium && 'Playwright não instalado',
  timeout: 120000,
}, async () => {
  const executablePath = process.env.OMEGAS_CHROMIUM_BIN;
  const launch = { headless: true, args: ['--no-sandbox'] };
  if (executablePath) launch.executablePath = executablePath;
  const browser = await chromium.launch(launch);
  try {
    for (const [name, width, height, deviceScaleFactor, portrait, compactLandscape, fontScale = 1] of matrix) {
      const ctx = await browser.newContext({ viewport: { width, height }, deviceScaleFactor, hasTouch: true });
      try {
        const page = await ctx.newPage();
        const errors = [];
        page.on('pageerror', error => errors.push(error.message));
        await page.route(/^https?:\/\//, route => route.abort());
        await page.addInitScript(fakeBridge);
        await page.goto(appURL, { waitUntil: 'load' });
        const render = await page.evaluate(scale => {
          const root = document.documentElement;
          const initial = parseFloat(getComputedStyle(root).fontSize);
          if (scale !== 1) {
            root.dataset.fonteGrande = '1';
            root.style.setProperty('font-size', initial * scale + 'px', 'important');
          }
          return { width: innerWidth, height: innerHeight, dpr: devicePixelRatio,
            actualScale: parseFloat(getComputedStyle(root).fontSize) / initial };
        }, fontScale);
        assert.deepEqual([render.width, render.height, render.dpr], [width, height, deviceScaleFactor], name);
        assert.ok(Math.abs(render.actualScale - fontScale) < 0.01, name + ' escala de fonte efetiva');
        const buttons = page.locator('.side-nav button[data-route]');
        assert.deepEqual(await buttons.evaluateAll(nodes => nodes.map(n => n.dataset.route)), routes, name);
        for (const route of routes) {
          const what = name + ' / ' + route;
          if (route === 'refino') await page.locator('.side-nav button[data-route="autocal"]').tap();
          if (route === 'curve') await page.locator('.side-nav button[data-route="map"]').tap();
          await page.locator('.side-nav button[data-route="' + route + '"]').tap();
          await page.locator('.screen.active').first().waitFor();
          const stats = await page.evaluate(() => {
            const nav = [...document.querySelectorAll('.side-nav button[data-route]')].filter(e => { const r = e.getBoundingClientRect(); return r.width > 0 && r.height > 0; });
            const live = [...document.querySelectorAll('#liveBar .live-cell')];
            const within = r => r.top >= -1 && r.left >= -1 && r.bottom <= innerHeight + 1 && r.right <= innerWidth + 1;
            const hasCompleteLabel = e => {
              const s = e.querySelector('span');
              if (!s) return false;
              const r = s.getBoundingClientRect(), b = e.getBoundingClientRect();
              return r.width > 0 && r.height > 0 && s.scrollWidth <= s.clientWidth + 1 &&
                r.left >= b.left - 1 && r.right <= b.right + 1 && r.top >= b.top - 1 && r.bottom <= b.bottom + 1;
            };
            return {
              active: document.querySelector('.side-nav button.active')?.dataset.route,
              screen: document.querySelector('.screen.active')?.getBoundingClientRect().height || 0,
              docOverflow: document.documentElement.scrollWidth - innerWidth,
              top: new Set(live.filter(cell => {
                const rect = cell.getBoundingClientRect();
                return rect.width > 0 && rect.height > 0 && within(rect);
              }).map(cell => cell.dataset.live)).size,
              buttons: nav.map(e => {
                const r = e.getBoundingClientRect();
                const icon = e.querySelector('svg.nav-icon[aria-hidden="true"][focusable="false"]');
                const ir = icon?.getBoundingClientRect();
                const hit = document.elementFromPoint(r.x + r.width / 2, r.y + r.height / 2);
                return { x: r.x, y: r.y, height: r.height, width: r.width, fit: within(r), hit: e.contains(hit),
                  label: hasCompleteLabel(e), icon: !!ir && ir.width >= 12 && ir.height >= 12 && within(ir) };
              }),
            };
          });
          assert.equal(stats.active, route, what);
          assert.ok(stats.screen > 0, what + ' corpo visível');
          assert.ok(stats.docOverflow <= 1, what + ' sem rolagem horizontal da página');
          assert.ok(stats.top >= 6, what + ' ao menos seis leituras inteiras no viewport (barra do topo agora tem também pressões e nível do gás): ' + stats.top);
          assert.ok(stats.buttons.length >= 4, what + ' quatro destinos principais visíveis');
          assert.ok(stats.buttons.every(b => b.fit && b.hit && b.label && b.width >= 40 &&
            b.height >= (portrait ? 48 : compactLandscape ? 44 : 34)), what + ' destinos visíveis inteiros e clicáveis ' + JSON.stringify(stats.buttons));
          if (portrait || compactLandscape) assert.ok(stats.buttons.every(b => Math.abs(b.y - stats.buttons[0].y) < 2),
            what + ' abas visíveis na mesma linha');
          if (width > 1000 && !portrait && !compactLandscape) assert.ok(stats.buttons.every(b => b.icon), what + ' ícones presentes e dentro do viewport');
        }
        assert.deepEqual(errors, [], name + ' sem exceções JS');
      } finally { await ctx.close(); }
    }
  } finally { await browser.close(); }
});
