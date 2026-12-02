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
const routes = ['autocal', 'refino', 'map', 'curve', 'tools'];
const matrix = [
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

test('cinco abas e leituras ao vivo cabem em nove tamanhos, com ícones decorativos', {
  skip: !chromium && 'Playwright não instalado',
  timeout: 60000,
}, async () => {
  const executablePath = process.env.OMEGAS_CHROMIUM_BIN;
  const launch = { headless: true, args: ['--no-sandbox'] };
  if (executablePath) launch.executablePath = executablePath;
  const browser = await chromium.launch(launch);
  try {
    for (const [name, width, height, deviceScaleFactor, portrait, compactLandscape] of matrix) {
      const ctx = await browser.newContext({ viewport: { width, height }, deviceScaleFactor, hasTouch: true });
      try {
        const page = await ctx.newPage();
        const errors = [];
        page.on('pageerror', error => errors.push(error.message));
        await page.route(/^https?:\/\//, route => route.abort());
        await page.addInitScript(fakeBridge);
        await page.goto(appURL, { waitUntil: 'load' });
        const buttons = page.locator('.side-nav button[data-route]');
        assert.deepEqual(await buttons.evaluateAll(nodes => nodes.map(n => n.dataset.route)), routes, name);
        for (const route of routes) {
          const what = name + ' / ' + route;
          await page.locator('.side-nav button[data-route="' + route + '"]').tap();
          await page.locator('.screen.active').first().waitFor();
          const stats = await page.evaluate(() => {
            const nav = [...document.querySelectorAll('.side-nav button[data-route]')];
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
          assert.equal(stats.top, 6, what + ' seis leituras no viewport');
          assert.ok(stats.buttons.every(b => b.fit && b.hit && b.label && b.width >= 40 &&
            b.height >= (portrait ? 48 : compactLandscape ? 44 : 34)), what + ' cinco alvos inteiros e clicáveis ' + JSON.stringify(stats.buttons));
          if (portrait || compactLandscape) assert.ok(stats.buttons.every(b => Math.abs(b.y - stats.buttons[0].y) < 2),
            what + ' cinco abas na mesma linha');
          assert.ok(stats.buttons.every(b => b.icon), what + ' ícones presentes e dentro do viewport');
        }
        assert.deepEqual(errors, [], name + ' sem exceções JS');
      } finally { await ctx.close(); }
    }
  } finally { await browser.close(); }
});
