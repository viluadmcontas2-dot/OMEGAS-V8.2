(function (root) {
  'use strict';
  // Faixas de rotação do mapa K (12 bins de RPM = vetor GIRI_PER_K 0x003D), editáveis como no software original Landi
  // ("Modify map refs."). Fluxo SEMPRE em 2 toques do dono: Conferir (lê a central e mostra antes → depois, NÃO grava) e
  // Gravar na central (só com o token da conferência; o nativo manda um "14 3D 00 <índice> lo hi soma" por coluna mudada,
  // cada um com ACK, e relê). Nada aqui grava sozinho, em laço ou por relógio: o único relógio só LÊ o status.
  const ns = root.OmegasUi = root.OmegasUi || {};
  const COUNT = 12, MIN_FIRST = 500, MAX_FIRST = 2000, MAX_LAST = 8000, MIN_GAP = 100, STEP = 50;
  const FACTORY = [850, 1350, 1850, 2500, 3000, 3500, 4000, 4500, 5000, 5500, 6000, 6500];

  /** Mesma regra do Kotlin (KRpmBinsCore.validateVector). Texto simples ou null. */
  function validateBins(v) {
    if (!Array.isArray(v) || v.length !== COUNT || !v.every(n => Number.isInteger(n))) return 'São 12 colunas, só números inteiros.';
    if (v[0] < MIN_FIRST || v[0] > MAX_FIRST) return 'A coluna 1 tem que ficar entre ' + MIN_FIRST + ' e ' + MAX_FIRST + ' rpm.';
    if (v[COUNT - 1] > MAX_LAST) return 'A coluna 12 não pode passar de ' + MAX_LAST + ' rpm.';
    for (let i = 1; i < COUNT; i++) {
      if (v[i] - v[i - 1] < MIN_GAP) return 'A coluna ' + (i + 1) + ' precisa ser maior que a coluna ' + i + ' em pelo menos ' + MIN_GAP + ' rpm.';
    }
    return null;
  }
  function changesOf(before, after) {
    const out = {};
    for (let i = 0; i < COUNT; i++) if (before[i] !== after[i]) out[i] = after[i];
    return out;
  }
  function parse(t) { try { return typeof t === 'string' ? JSON.parse(t) : (t || {}); } catch (_) { return {}; } }
  const num = n => (Number.isInteger(n) ? n.toLocaleString('pt-BR') : '—');

  class RpmBinsCard {
    constructor(doc, bridge) {
      this.doc = doc; this.bridge = bridge;
      this.read = null; this.draft = null; this.source = 'PADRAO';
      this.phase = 'idle'; this.token = null; this.message = ''; this.timer = null;
    }
    has(n) { return !!this.bridge && typeof this.bridge[n] === 'function'; }
    mount() {
      const host = this.doc.querySelector('[data-screen="map"]');
      if (!host || this.doc.getElementById('rpmBinsCard')) return;
      const box = this.doc.createElement('details');
      box.id = 'rpmBinsCard'; box.className = 'rpm-bins-card grp-card';
      box.innerHTML = '<summary><b>🧭 Faixas de rotação do mapa (colunas)</b> <span id="rpmBinsSource"></span></summary>' +
        '<p class="rpm-bins-why">Cada coluna do mapa vale para uma rotação do motor. Mudar estas faixas muda <b>onde</b> cada correção do mapa age. ' +
        'Ex.: baixar a coluna 1 de 850 para 700 deixa você corrigir a mistura na saída com o motor bem baixo. ' +
        '<b>A central só muda quando você toca em Gravar.</b></p>' +
        '<div id="rpmBinsGrid" class="rpm-bins-grid"></div>' +
        '<p id="rpmBinsMsg" class="rpm-bins-msg" role="status"></p>' +
        '<div class="inline-actions"><button type="button" class="secondary" id="rpmBinsFactory">Voltar ao padrão</button>' +
        '<button type="button" class="secondary" id="rpmBinsCancel">Cancelar</button>' +
        '<button type="button" class="primary" id="rpmBinsCheck">Conferir</button>' +
        '<button type="button" class="primary" id="rpmBinsWrite" hidden>Gravar na central</button></div>';
      (host.querySelector('.map-workspace') || host).appendChild(box);
      box.addEventListener('toggle', () => { if (box.open) this.readNow(); });
      box.addEventListener('click', ev => this.onClick(ev));
      this.render();
    }
    readNow() {
      if (!this.has('getKRpmBinsStatus')) { this.message = 'Indisponível nesta versão.'; this.render(); return; }
      if (this.has('readKRpmBins')) parse(this.bridge.readKRpmBins());
      this.watch(8);
    }
    /** Só LÊ o status por alguns segundos (nunca grava). */
    watch(seconds) {
      clearInterval(this.timer);
      let left = seconds * 2;
      this.timer = setInterval(() => { this.pull(); if (--left <= 0 || (this.phase !== 'checking' && this.phase !== 'writing' && this.read)) clearInterval(this.timer); }, 500);
      this.pull();
    }
    pull() {
      const s = parse(this.bridge.getKRpmBinsStatus());
      if (Array.isArray(s.rpmBins) && s.rpmBins.length === COUNT) {
        const fresh = !this.read || this.read.join() !== s.rpmBins.join();
        this.read = s.rpmBins.slice(); this.source = s.rpmBinsSource || 'PADRAO';
        if (fresh && (this.phase === 'idle' || this.phase === 'done')) this.draft = this.read.slice();
      }
      if (this.phase === 'checking' && s.state === 'READY' && s.token) {
        this.token = s.token; this.phase = 'ready';
        const ch = (s.changed || []).map(i => 'coluna ' + (i + 1) + ': ' + num(s.before[i]) + ' → ' + num(s.after[i]) + ' rpm');
        this.message = 'Conferido com a central. Vai mudar: ' + ch.join(' · ') + '. Toque em Gravar na central para confirmar.';
      } else if (this.phase === 'checking' && s.state === 'ERROR') { this.phase = 'idle'; this.message = s.message || 'Não consegui ler a central.'; }
      else if (this.phase === 'writing' && s.state === 'DONE') {
        this.phase = 'done'; this.token = null;
        this.message = s.outcome === 'CONFIRMED' ? 'Pronto. A central aceitou e as 12 faixas conferem.' : (s.message || 'Não consegui conferir. Olhe os valores.');
        if (Array.isArray(s.readback)) { this.read = s.readback.slice(); this.draft = this.read.slice(); }
      }
      this.render();
    }
    onClick(ev) {
      const t = ev.target.closest('button'); if (!t) return;
      const idx = t.dataset.col !== undefined ? Number(t.dataset.col) : -1;
      if (idx >= 0 && this.draft) {
        this.draft[idx] += t.dataset.dir === 'up' ? STEP : -STEP;
        this.phase = 'idle'; this.token = null; this.message = ''; this.render(); return;
      }
      if (t.id === 'rpmBinsFactory') { this.draft = FACTORY.slice(); this.phase = 'idle'; this.token = null; this.message = ''; this.render(); }
      if (t.id === 'rpmBinsCancel') { if (this.has('cancelKRpmBins')) this.bridge.cancelKRpmBins(); this.draft = this.read ? this.read.slice() : null; this.phase = 'idle'; this.token = null; this.message = 'Cancelado. Nada foi gravado.'; this.render(); }
      if (t.id === 'rpmBinsCheck') {
        if (!this.read || !this.draft || validateBins(this.draft)) return;
        const ch = changesOf(this.read, this.draft);
        if (!Object.keys(ch).length) { this.message = 'Nada mudou.'; this.render(); return; }
        const r = parse(this.bridge.prepareKRpmBins(JSON.stringify(ch)));
        if (r.ok === false) { this.message = r.error || 'Não consegui conferir.'; this.render(); return; }
        this.phase = 'checking'; this.message = 'Conferindo com a central… (nada é gravado agora)'; this.watch(10);
      }
      if (t.id === 'rpmBinsWrite' && this.phase === 'ready' && this.token) {
        const r = parse(this.bridge.confirmKRpmBins(this.token));
        if (r.ok === false) { this.message = r.error || 'Não gravou.'; this.phase = 'idle'; this.render(); return; }
        this.phase = 'writing'; this.message = 'Gravando e conferindo…'; this.watch(12);
      }
    }
    render() {
      const grid = this.doc.getElementById('rpmBinsGrid'); if (!grid) return;
      const src = this.doc.getElementById('rpmBinsSource');
      if (src) src.textContent = this.read ? (this.source === 'CENTRAL' ? '· lidas da central' : '· padrão (ainda não lidas)') : '';
      const v = this.draft;
      grid.innerHTML = v ? v.map((rpm, i) => {
        const moved = this.read && this.read[i] !== rpm;
        return '<div class="rpm-bin' + (moved ? ' moved' : '') + '"><small>Coluna ' + (i + 1) + '</small><b>' + num(rpm) + '</b><span>rpm</span>' +
          '<div><button type="button" data-col="' + i + '" data-dir="down" aria-label="Coluna ' + (i + 1) + ' menos 50">−</button>' +
          '<button type="button" data-col="' + i + '" data-dir="up" aria-label="Coluna ' + (i + 1) + ' mais 50">+</button></div></div>';
      }).join('') : '<span>Lendo as faixas da central…</span>';
      const problem = v ? validateBins(v) : null;
      const msg = this.doc.getElementById('rpmBinsMsg');
      if (msg) { msg.textContent = problem || this.message; msg.dataset.level = problem ? 'error' : ''; }
      const check = this.doc.getElementById('rpmBinsCheck'); const write = this.doc.getElementById('rpmBinsWrite');
      if (check) check.disabled = !v || !!problem || this.phase === 'checking' || this.phase === 'writing' || !this.has('prepareKRpmBins');
      if (write) { write.hidden = this.phase !== 'ready'; write.disabled = this.phase !== 'ready'; }
    }
  }

  ns.RpmBins = { validateBins, changesOf, FACTORY, RpmBinsCard };
  if (typeof module !== 'undefined' && module.exports) module.exports = ns.RpmBins;
  if (root.document) {
    const start = () => new RpmBinsCard(root.document, root.OmegasAutoCal).mount();
    if (root.document.readyState === 'loading') root.document.addEventListener('DOMContentLoaded', start); else start();
  }
})(typeof window !== 'undefined' ? window : globalThis);
