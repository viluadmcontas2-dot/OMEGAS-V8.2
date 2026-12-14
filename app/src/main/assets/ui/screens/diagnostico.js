(function (root) {
  'use strict';

  const ns = root.OmegasUi = root.OmegasUi || {};

  const GLOSSARY = [
    ['Anti-apagão [0] — Rotação máxima para agir', 'Só entra em ação quando os giros do motor estão abaixo deste limite (ex.: parando ou pisando na embreagem).'],
    ['Anti-apagão [1] — Queda de rpm por ciclo para ligar', 'Quanto a rotação precisa despencar em duas voltas do motor para a proteção acionar.'],
    ['Anti-apagão [2] — Tempo fora do gás (ms)', 'Quantos milissegundos o motor fica na gasolina cada vez que a proteção age (1.500 ms = 1,5 s).'],
    ['Anti-apagão [3] — Histerese (folga)', 'Margem perto do limite para a proteção não ficar ligando e desligando sem parar.'],
    ['Anti-apagão [4] — Queda para desligar', 'Quando a rotação para de cair (queda menor que este número por ciclo), o gás pode voltar.'],
    ['RIF_PRESS_DIFF[0] — Pressão p/ voltar à gasolina', 'Pressão diferencial mínima do gás (em bar). Abaixo dela pelo tempo configurado, volta para a gasolina.'],
    ['TEMPO_RITORNO_BENZINA — Espera p/ voltar', 'Quantos segundos a pressão do gás pode ficar baixa antes de voltar à gasolina (255 = função desligada).'],
    ['MAP — Pressão na entrada do motor', 'Pressão do ar que entra no motor (em bar ou kPa). Sobe quando você pisa no acelerador.'],
    ['T.inj — Tempo de injeção da gasolina', 'Quanto tempo a central original do carro mantém o bico aberto (ms). É a referência para o gás igualar.'],
    ['Mapa K e Curva K', 'Multiplicadores que ajustam a quantidade de gás em cada região (Mapa K local) ou por tempo de injeção (Curva K global).'],
    ['Sonda O2 e Trims (STFT / LTFT)', 'Sensor do escapamento que mostra se a mistura está pobre (<0,2 V), rica (>0,8 V) ou equilibrada (oscilando). STFT/LTFT são as correções da ECU do carro.'],
    ['VE (Eficiência Volumétrica) e Avanço', 'VE mostra quanto ar entra em relação ao tamanho do motor (999 cc). Avanço indica o ponto da faísca; atraso forte sob carga aparece como alerta.'],
  ];

  function esc(v) {
    return String(v ?? '').replace(/[&<>"]/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));
  }

  function num(v, dec) {
    if (v === null || v === undefined || v === '' || !Number.isFinite(Number(v))) return '—';
    return Number(v).toFixed(dec).replace('.', ',');
  }

  function confBadge(pct, label, factors) {
    const p = Number(pct);
    const lbl = String(label || '').toUpperCase();
    if (!Number.isFinite(p) || p <= 0 || lbl === 'SEM_PAR_GAS') {
      return '<span class="diag-conf-badge diag-conf-baixa">Sem par gas.</span>';
    }
    const cls = p >= 75 || lbl === 'ALTA' ? 'diag-conf-alta' : p >= 50 || lbl === 'MEDIA' ? 'diag-conf-media' : 'diag-conf-baixa';
    const prettyLbl = lbl === 'MEDIA' ? 'MÉDIA' : lbl || (p >= 75 ? 'ALTA' : p >= 50 ? 'MÉDIA' : 'BAIXA');
    const tip = factors && typeof factors === 'object' && factors.proximityPct != null
      ? `Proximidade ${factors.proximityPct}% · Regime ${factors.regimePct}% · Estabilidade ${factors.stabilityPct}% · O2 ${factors.o2AgreementPct}% · Idade ${factors.freshnessPct}%`
      : 'Confiança pela qualidade do par (proximidade, estabilidade, O2, regime, idade)';
    return `<span class="diag-conf-badge ${cls}" title="${esc(tip)}">${Math.round(p)}% ${esc(prettyLbl)}</span>`;
  }

  function fmtTime(ms) {
    if (!Number.isFinite(Number(ms)) || Number(ms) <= 0) return '—';
    try {
      return new Date(Number(ms)).toLocaleTimeString('pt-BR', { hour: '2-digit', minute: '2-digit', second: '2-digit' });
    } catch (_) {
      return '—';
    }
  }

  class DiagnosticoScreen {
    constructor(store, api) {
      this.store = store;
      this.api = api;
      this.host = document.getElementById('diagnosticoScreenHost');
      this.lastSignature = '';
      this.feedback = '';
      this.bound = false;
    }

    onEnter() {
      this.ensureScaffold();
      this.refresh(true);
    }

    ensureScaffold() {
      if (!this.host || this.bound) return;
      this.bound = true;
      this.host.addEventListener('click', ev => {
        const btn = ev.target.closest?.('[data-diag-action]');
        if (!btn) return;
        const action = btn.dataset.diagAction;
        if (action === 'antigravity') {
          const res = this.api.exportToAntigravityInbox();
          this.feedback = res && res.ok
            ? `Pacote copiado (${res.filesCopied || 0} arquivos) para ${res.path || 'Estudo do GNV/omegas_inbox/'}.`
            : (res?.error || 'Não foi possível copiar o pacote.');
          this.refresh(true);
        } else if (action === 'export-patch') {
          const res = this.api.exportEquivalencePatch();
          this.feedback = res && res.ok
            ? `Patch salvo em ${res.mdPath || 'Download/Omegas/patches/'}.`
            : (res?.error || 'Não foi possível salvar o patch.');
          this.refresh(true);
        } else if (action === 'reconnect-obd') {
          this.api.reconnectObd();
          this.feedback = 'Reconexão do adaptador OBD solicitada.';
          this.refresh(true);
        } else if (action === 'grant-files') {
          this.api.requestAllFilesAccess();
        } else if (action === 'grant-bt') {
          this.api.requestBluetoothPermissions();
        } else if (action === 'save-config') {
          this.saveConfig();
        }
      });
    }

    saveConfig() {
      if (!this.host) return;
      const g = id => this.host.querySelector(`#${id}`)?.value;
      const payload = {
        priceGasolineBrl: Number(String(g('diagPriceGas') || '').replace(',', '.')),
        priceGnvBrl: Number(String(g('diagPriceGnv') || '').replace(',', '.')),
        afrGasoline: Number(String(g('diagAfr') || '').replace(',', '.')),
        obdDeviceName: String(g('diagObdName') || '').trim(),
        obdDeviceAddress: String(g('diagObdAddr') || '').trim(),
      };
      const clean = {};
      if (Number.isFinite(payload.priceGasolineBrl) && payload.priceGasolineBrl > 0) clean.priceGasolineBrl = payload.priceGasolineBrl;
      if (Number.isFinite(payload.priceGnvBrl) && payload.priceGnvBrl > 0) clean.priceGnvBrl = payload.priceGnvBrl;
      if (Number.isFinite(payload.afrGasoline) && payload.afrGasoline > 5) clean.afrGasoline = payload.afrGasoline;
      if (payload.obdDeviceName) clean.obdDeviceName = payload.obdDeviceName;
      if (payload.obdDeviceAddress) clean.obdDeviceAddress = payload.obdDeviceAddress;
      const res = this.api.setDiagnosticoSettings(clean);
      this.feedback = res && res.ok
        ? 'Preferências locais salvas (preços e adaptador OBD).'
        : (res?.error || 'Não foi possível salvar.');
      this.refresh(true);
    }

    isEditingConfig() {
      const active = document.activeElement;
      return !!(this.host && active && this.host.contains(active) && ['INPUT', 'SELECT'].includes(active.tagName));
    }

    refresh(force = false) {
      if (!this.host) return;
      this.ensureScaffold();
      if (!force && this.isEditingConfig()) return;

      const snap = this.api.diagnosticoSnapshot() || {};
      const sig = JSON.stringify(snap) + '|' + this.feedback;
      if (!force && sig === this.lastSignature) return;
      this.lastSignature = sig;
      this.render(snap);
    }

    render(snap) {
      const live = snap.live || {};
      const obd = snap.obd || {};
      const m = snap.metrics || {};
      const trip = snap.trip || {};
      const cfg = snap.config || {};
      const storage = snap.storage || {};
      const baseline = snap.baseline || {};
      const events = Array.isArray(snap.events) ? snap.events : [];
      const suggestions = Array.isArray(snap.suggestions) ? snap.suggestions : [];
      const changes = Array.isArray(snap.changes) ? snap.changes : [];
      const drivers = Array.isArray(snap.drivers) ? snap.drivers : [];
      const eqCorr = snap.equivalenceCorrection || {};
      const mapCells = Array.isArray(eqCorr.mapCells) ? eqCorr.mapCells : [];
      const curvePoints = Array.isArray(eqCorr.curvePoints) ? eqCorr.curvePoints : [];
      const rel = snap.reliability || {};
      const align = rel.alignment || {};
      const vObd = snap.virtualObd || {};

      const isGnv = live.fuelState === 'GNV';
      const consInst = isGnv
        ? (m.gnvM3Per100km != null ? `${num(m.gnvM3Per100km, 1)} m³/100 km` : (m.gnvM3h != null ? `${num(m.gnvM3h, 2)} m³/h` : '—'))
        : (m.gasolineLPer100km != null ? `${num(m.gasolineLPer100km, 1)} L/100 km` : (m.gasolineLh != null ? `${num(m.gasolineLh, 2)} L/h` : '—'));
      const effInst = isGnv
        ? (m.gnvKmPerM3 != null ? `${num(m.gnvKmPerM3, 1)} km/m³` : '—')
        : (m.gasolineKmPerL != null ? `${num(m.gasolineKmPerL, 1)} km/L` : '—');
      const methodLabel = m.gnvMethod === 'injetor_gas_ms'
        ? 'método: vazão do injetor GNV'
        : m.gnvMethod === 'equivalente_gasolina_x_k'
          ? 'método: equivalente-gasolina × K'
          : 'speed-density 999 cc';

      const obdStateLabel = obd.connected
        ? `Conectado (${obd.deviceName || 'OBD'} · ${obd.protocol || 'CAN'})`
        : obd.state === 'sem_permissao'
          ? 'Sem permissão Bluetooth'
          : obd.state === 'conectando'
            ? `Conectando (${obd.deviceName || 'OBD'})`
            : 'Desconectado (funcionando só com a central MP48)';

      const permBanners = [];
      if (storage.allFilesAccess === false) {
        permBanners.push('<button type="button" class="secondary diag-perm-btn" data-diag-action="grant-files">Autorizar pasta pública (Download/Omegas)</button>');
      }
      if (obd.state === 'sem_permissao') {
        permBanners.push('<button type="button" class="secondary diag-perm-btn" data-diag-action="grant-bt">Autorizar Bluetooth OBD</button>');
      }

      const eventsHtml = events.length
        ? events.slice(0, 15).map(ev => {
            const parts = [
              `Combustível: <b>${esc(ev.fuel || '—')}</b>`,
              `RPM mín: <b>${num(ev.rpmMin, 0)}</b>`,
              `Variação: <b>${num(ev.dRpmDt, 0)} rpm/s</b>`,
              `MAP: <b>${num(ev.mapBar, 2)} bar</b>`,
              `T.inj: <b>${num(ev.petrolMs, 2)} ms</b>`,
            ];
            if (ev.pressureDiffBar != null) parts.push(`Press. dif.: <b>${num(ev.pressureDiffBar, 2)} bar</b>`);
            if (ev.obdO2V != null) parts.push(`Sonda O2: <b>${num(ev.obdO2V, 2)} V</b>`);
            if (ev.voltaGasolinaTrigger) parts.push(`Gatilho: <b>${esc(ev.voltaGasolinaTrigger)}</b>`);
            return `<li class="diag-item">
              <div class="diag-item-head"><strong>${esc(ev.label || ev.type)}</strong><span>${fmtTime(ev.wallMs)}</span></div>
              <p class="diag-item-cause">${esc(ev.causeText || '—')}</p>
              <div class="diag-item-meta">${parts.join(' · ')}</div>
            </li>`;
          }).join('')
        : '<li class="diag-empty">Nenhum evento detectado nesta viagem ainda (apagões, tropeços, retomadas, trocas e voltas à gasolina aparecem aqui com janela de 5 s antes e depois).</li>';

      const suggestionsHtml = suggestions.length
        ? suggestions.map(s => `
          <li class="diag-item">
            <div class="diag-item-head">
              <strong>${esc(s.parameter)}</strong>
              <span>${confBadge(s.confidencePct, s.confidenceLabel)} <span class="diag-badge-ro">Só sugestão</span></span>
            </div>
            <div class="diag-change-val">Atual: <b>${esc(s.currentValue)}</b> → Sugerido: <b>${esc(s.suggestedValue)}</b></div>
            <p class="diag-item-cause">${esc(s.reason)}</p>
            <div class="diag-item-meta">Evidência: ${esc(s.evidenceSummary)}</div>
          </li>`).join('')
        : '<li class="diag-empty">Sem sugestões pendentes ainda (assim que um tick de GNV casar com referência de gasolina ou houver sinal de O2/queda, a sugestão aparece na hora).</li>';

      const changesHtml = changes.length
        ? changes.map(c => {
            const ch = c.change || {};
            const cls = c.sufficientData ? 'diag-item' : 'diag-item diag-item-muted';
            return `<li class="${cls}">
              <div class="diag-item-head"><strong>${esc(ch.parameter || 'Parâmetro')}: ${esc(ch.oldValue || '—')} → ${esc(ch.newValue || '—')}</strong><span>${fmtTime(ch.wallMs)}</span></div>
              <p class="diag-item-cause">${esc(c.verdict || '—')}</p>
            </li>`;
          }).join('')
        : '<li class="diag-empty">Nenhuma mudança de parâmetro registrada ainda. Sempre que a central for lida, as diferenças e seus efeitos em células rpm×MAP comparáveis aparecem aqui.</li>';

      const driversHtml = drivers.length
        ? drivers.slice(0, 12).map(d => {
            const suf = d.sufficient === true;
            const cls = suf ? 'diag-item' : 'diag-item diag-item-muted';
            const title = d.kind === 'REGIME_COMPARISON'
              ? `Regime ${d.paramDiff || ''}`
              : `${d.outcomeLabel || d.outcome || 'Desfecho'} · ${d.condition || '—'}`;
            const tag = suf ? `efeito ${num(d.effectPct, 0)}%` : 'dados insuficientes';
            return `<li class="${cls}">
              <div class="diag-item-head"><strong>${esc(title)}</strong><span>${esc(tag)}</span></div>
              <p class="diag-item-cause">${esc(d.summary || '—')}</p>
            </li>`;
          }).join('')
        : '<li class="diag-empty">Coletando amostras comparáveis por condição (marcha, combustível, célula rpm×MAP) para ranquear os fatores de cada desfecho.</li>';

      const vObdSummary = (!obd.connected && vObd.o2StateEst)
        ? `OBD virtual: O2 ${esc(vObd.o2StateEst)} (${num(vObd.o2EstV, 2)} V) · STFT ${num(vObd.stftEstPct, 1)}% · Torque ${num(vObd.torqueEstNm, 1)} N·m (conf. ${num((vObd.confidence || 0) * 100, 0)}%)`
        : 'OBD virtual: treinando em segundo plano quando MP48 e OBD estão juntos';
      const lagText = align.estimatedLagMs != null
        ? `Lag MP48↔OBD: ${align.estimatedLagMs} ms (r=${num(align.peakCorrelationR, 2)})`
        : 'Lag MP48↔OBD: —';

      const mapTableRows = mapCells.length
        ? mapCells.slice(0, 18).map(c => `<tr>
            <td>${esc(c.rpmBin)} rpm · ${num(c.petrolBinMs, 1)} ms</td>
            <td>${c.currentK != null ? esc(c.currentK) : '—'}</td>
            <td><b>${c.suggestedK != null ? esc(c.suggestedK) : (c.stepPct != null ? `${num(c.stepPct, 1)}%` : '—')}</b></td>
            <td>${c.stepPct != null ? `${num(c.stepPct, 1)}%` : '—'}</td>
            <td>${c.remainingPct != null ? `${num(c.remainingPct, 1)}%` : '—'}</td>
            <td>${esc(c.pairCount ?? c.nEffective ?? 0)} (${num(c.infoWeight ?? c.nEffective ?? 0, 1)})</td>
            <td>${c.sufficient ? confBadge(c.confidencePct, c.confidence, c.confidenceFactors) : esc(c.message)}</td>
          </tr>`).join('')
        : '<tr><td colspan="7" class="diag-empty">Sem pares gasolina × GNV na mesma célula rpm×MAP ainda.</td></tr>';

      const curveTableRows = curvePoints.length
        ? curvePoints.slice(0, 18).map(p => `<tr>
            <td>#${esc((p.pointIndex ?? 0) + 1)} · ${num(p.petrolMs, 2)} ms</td>
            <td>${p.currentFactor != null ? num(p.currentFactor, 3) : '—'}</td>
            <td><b>${p.suggestedFactor != null ? num(p.suggestedFactor, 3) : (p.stepPct != null ? `${num(p.stepPct, 1)}%` : '—')}</b></td>
            <td>${p.stepPct != null ? `${num(p.stepPct, 1)}%` : '—'}</td>
            <td>${p.remainingPct != null ? `${num(p.remainingPct, 1)}%` : '—'}</td>
            <td>${esc(p.pairCount ?? p.nEffective ?? 0)} (${num(p.infoWeight ?? p.nEffective ?? 0, 1)})</td>
            <td>${p.sufficient ? confBadge(p.confidencePct, p.confidence, p.confidenceFactors) : esc(p.message)}</td>
          </tr>`).join('')
        : '<tr><td colspan="7" class="diag-empty">Sem pares gasolina × GNV por tempo de injeção ainda.</td></tr>';

      const lastPair = eqCorr.lastMatchedPair || null;
      const livePairHtml = lastPair
        ? `<div class="diag-live-pair"><b>Par casado ao vivo:</b> ${esc(lastPair.rpm)} rpm · ${num(lastPair.mapBar, 2)} bar · T.inj GNV ${num(lastPair.gnvPetrolMs, 2)} ms vs Gas ${num(lastPair.gasRefPetrolMs, 2)} ms → passo <b>${num(lastPair.stepPct, 1)}%</b> (erro ${num(lastPair.rawDeltaPct, 1)}%) ${confBadge(lastPair.confidencePct, lastPair.confidence)}</div>`
        : '<div class="diag-live-pair diag-live-pair-wait">Par casado ao vivo: aguardando 1 tick de GNV em condição já vista na gasolina (sem mínimo de tempo ou contagem).</div>';

      const eqSummaryMeta = `Pares casados sem mínimo · Meta restante: 0% · Atual restante: ${eqCorr.meanAbsRemainingPct != null ? num(eqCorr.meanAbsRemainingPct, 2) + '%' : '—'} · Tendência: ${esc(eqCorr.trendStatus || '—')} · Passo ±5%`;

      const glossaryHtml = GLOSSARY.map(([term, desc]) =>
        `<div class="diag-glossary-row"><b>${esc(term)}</b><span>${esc(desc)}</span></div>`
      ).join('');

      this.host.innerHTML = `
        <div class="diag-wrap">
          <div class="page-intro diag-intro">
            <div>
              <small>INTELIGÊNCIA EMBARCADA · SOMENTE LEITURA</small>
              <h2 id="diagTitle">Diagnóstico do carro</h2>
              <p>Observa a central do gás e o OBD em tempo real sem gravar nada na central.</p>
            </div>
            <div class="diag-head-actions">
              ${permBanners.join('')}
              <button type="button" class="secondary" data-diag-action="reconnect-obd">Reconectar OBD</button>
              <button type="button" class="primary" data-diag-action="antigravity">Pedir análise ao Antigravity</button>
            </div>
          </div>

          ${this.feedback ? `<div class="diag-feedback" role="status">${esc(this.feedback)}</div>` : ''}

          <section class="diag-live-grid" aria-label="Status ao vivo">
            <article class="diag-kpi">
              <small>Combustível</small>
              <b>${esc(live.fuelState || '—')}</b>
              <span>${live.hasMp48 ? 'Central MP48 ativa' : 'Aguardando central MP48'}</span>
            </article>
            <article class="diag-kpi">
              <small>OBD (ECU do carro)</small>
              <b>${obd.connected ? 'Conectado' : 'Offline'}</b>
              <span>${esc(obdStateLabel)}</span>
            </article>
            <article class="diag-kpi">
              <small>Giros (RPM) · Marcha</small>
              <b>${num(live.rpm, 0)} rpm</b>
              <span>Marcha: ${m.gear ? `${m.gear}ª` : '—'} · VE: ${m.vePct != null ? `${num(m.vePct, 0)}%` : '—'}</span>
            </article>
            <article class="diag-kpi">
              <small>Mistura (Sonda O2)</small>
              <b>${esc(m.mixtureLabel || '—')}</b>
              <span>O2: ${num(obd.o2B1S1V, 2)} V · STFT ${num(obd.stftPct, 1)}% · LTFT ${num(obd.ltftPct, 1)}%</span>
            </article>
            <article class="diag-kpi">
              <small>Consumo instantâneo</small>
              <b>${esc(consInst)}</b>
              <span>Rendimento: ${esc(effInst)} (${esc(methodLabel)})</span>
            </article>
            <article class="diag-kpi">
              <small>Custo / km · Viagem</small>
              <b>${m.costPerKmBrl != null ? `R$ ${num(m.costPerKmBrl, 2)}/km` : '—'}</b>
              <span>Dist.: ${num(trip.distanceKm, 2)} km · Gasto: R$ ${num(trip.totalCostBrl, 2)} · Base gas.: ${baseline.cellCount || 0} células</span>
            </article>
          </section>

          <div class="diag-panels">
            <section class="diag-card diag-card-wide" aria-label="Correção de equivalência">
              <header>
                <div><h3>Correção de equivalência (Mapa K e Curva K)</h3><span>${esc(eqSummaryMeta)}</span></div>
                <button type="button" class="secondary" data-diag-action="export-patch">Exportar patch (.md + .json)</button>
              </header>
              ${livePairHtml}
              <div class="diag-eq-grid">
                <div>
                  <h4 class="diag-subhead">Mapa K (célula RPM × T.inj, colunas GIRI_PER_K)</h4>
                  <div class="diag-table-wrap">
                    <table class="diag-table">
                      <thead><tr><th>Célula</th><th>Atual</th><th>Sugerido</th><th>Passo</th><th>Restante</th><th>Pares (peso)</th><th>Confiança</th></tr></thead>
                      <tbody>${mapTableRows}</tbody>
                    </table>
                  </div>
                </div>
                <div>
                  <h4 class="diag-subhead">Curva K global (30 pontos por T.inj ms)</h4>
                  <div class="diag-table-wrap">
                    <table class="diag-table">
                      <thead><tr><th>Ponto</th><th>Atual</th><th>Sugerido</th><th>Passo</th><th>Restante</th><th>Pares (peso)</th><th>Confiança</th></tr></thead>
                      <tbody>${curveTableRows}</tbody>
                    </table>
                  </div>
                </div>
              </div>
            </section>

            <section class="diag-card" aria-label="Últimos eventos com causa">
              <header><h3>Últimos eventos com causa</h3><span>Janela 5 s antes / 5 s depois</span></header>
              <ul class="diag-list">${eventsHtml}</ul>
            </section>

            <section class="diag-card" aria-label="Sugestões somente leitura">
              <header><h3>Sugestões (nunca grava sozinho)</h3><span>Pares casados ao vivo (sem mínimo) · passo ±5% · confiança pela qualidade</span></header>
              <ul class="diag-list">${suggestionsHtml}</ul>
            </section>

            <section class="diag-card" aria-label="Mudanças e efeitos">
              <header><h3>Mudanças e efeitos</h3><span>Antes × depois em células rpm×MAP comparáveis</span></header>
              <ul class="diag-list">${changesHtml}</ul>
            </section>

            <section class="diag-card" aria-label="Fatores por desfecho">
              <header><h3>Fatores por desfecho</h3><span>Ranking pelo efeito medido em condições comparáveis</span></header>
              <ul class="diag-list">${driversHtml}</ul>
            </section>

            <section class="diag-card" aria-label="Configurações locais e pasta pública">
              <header><h3>Preços, adaptador OBD e gravação</h3><span>${esc(storage.activeRoot || '/storage/emulated/0/Download/Omegas')}</span></header>
              <div class="diag-config-form">
                <label><span>Gasolina (R$/L)</span><input id="diagPriceGas" type="text" inputmode="decimal" value="${esc(cfg.priceGasolineBrl ?? 6.2)}"></label>
                <label><span>GNV (R$/m³)</span><input id="diagPriceGnv" type="text" inputmode="decimal" value="${esc(cfg.priceGnvBrl ?? 4.6)}"></label>
                <label><span>AFR gasolina</span><input id="diagAfr" type="text" inputmode="decimal" value="${esc(cfg.afrGasoline ?? 14.7)}"></label>
                <label><span>Nome BT OBD</span><input id="diagObdName" type="text" value="${esc(obd.deviceName || 'OBDII')}"></label>
                <label><span>MAC BT OBD</span><input id="diagObdAddr" type="text" value="${esc(obd.deviceAddress || '01:23:45:67:89:BA')}"></label>
                <button type="button" class="secondary" data-diag-action="save-config">Salvar ajustes</button>
              </div>
              <div class="diag-item-meta">Sessão atual: ${esc(snap.sessionId || 'aguardando telemetria')} · Regime: <b>${esc(snap.activeRegimeId || '—')}</b> · Torque din.: ${num(m.torqueDynKgfm, 1)} kgfm · Carga: ${num(m.torqueLoadKgfm, 1)} kgfm · Avanço: ${num(m.timingDeg, 1)}° (${esc(m.timingStatus || '—')})</div>
              <div class="diag-item-meta">Qualidade: MP48 ${rel.mp48QualityScore ?? 0}/100 · OBD ${rel.obdQualityScore ?? 0}/100 · ${esc(lagText)} · ${esc(vObdSummary)}</div>
            </section>

            <section class="diag-card diag-card-wide" aria-label="Glossário de parâmetros">
              <header><h3>Glossário em linguagem simples</h3><span>Todo termo técnico explicado em uma linha</span></header>
              <div class="diag-glossary">${glossaryHtml}</div>
            </section>
          </div>
        </div>
      `;
    }
  }

  ns.DiagnosticoScreen = DiagnosticoScreen;
})(typeof window !== 'undefined' ? window : globalThis);
