(function (root) {
  'use strict';

  const ns = root.OmegasUi = root.OmegasUi || {};

  const GLOSSARY = [
    ['Anti-apagão [0] — Rotação máxima para agir', 'Só entra em ação quando os giros do motor estão abaixo deste limite.'],
    ['Anti-apagão [1] — Queda de giros a cada 2 voltas do motor para ligar', 'Efeito não comprovado no seu carro.'],
    ['Anti-apagão [2] — Tempo fora do gás (ms)', 'Efeito não comprovado no seu carro.'],
    ['Anti-apagão [3] — Histerese (folga)', 'Efeito não comprovado no seu carro.'],
    ['Anti-apagão [4] — Queda para desligar', 'Efeito não comprovado no seu carro.'],
    ['RIF_PRESS_DIFF[0] — Pressão p/ voltar à gasolina', 'Pressão diferencial mínima do gás (em bar). Abaixo dela pelo tempo configurado, volta para a gasolina.'],
    ['TEMPO_RITORNO_BENZINA — Espera p/ voltar', 'Quantos segundos a pressão do gás pode ficar baixa antes de voltar à gasolina (255 = função desligada).'],
    ['MAP — Pressão na entrada do motor', 'Pressão do ar que entra no motor (em bar ou kPa). Sobe quando você pisa no acelerador.'],
    ['T.inj — Tempo de injeção da gasolina', 'Quanto tempo a central original do carro mantém o bico aberto (ms). É a referência para o gás igualar.'],
    ['Mapa K e Curva K', 'Multiplicadores que ajustam a quantidade de gás em cada região (Mapa K local) ou por tempo de injeção (Curva K global).'],
    ['Sonda O2 e Trims (STFT / LTFT)', 'Sensor do escapamento que mostra se a mistura está pobre (<0,2 V), rica (>0,8 V) ou equilibrada (oscilando). STFT/LTFT são as correções da ECU do carro.'],
    ['VE (Eficiência Volumétrica) e Avanço', 'VE mostra quanto ar entra em relação ao tamanho do motor. Avanço indica o ponto da faísca; atraso forte sob carga aparece como alerta.'],
  ];

  // Aviso do momento em palavras de quem dirige. Código fora da lista não ganha nome inventado.
  const AVISOS = {
    PDIFF_ALTA_MARCHA_LENTA: 'Pressão do gás alta na marcha lenta',
    PDIFF_BAIXA_CARGA_REDUTOR: 'Pressão do gás caiu ao acelerar',
    SATURACAO_TEMPO_GAS_BICO: 'Injetores de gás no limite',
  };
  // Dispara em uso normal (limite sem prova): aparece só nos Detalhes técnicos.
  const AVISO_SO_NOS_DETALHES = 'PDIFF_BAIXA_CARGA_REDUTOR';
  const PRECOS_INFORMADOS = 'omegas.diag.precos';
  function precosGuardados() { try { return root.localStorage?.getItem(PRECOS_INFORMADOS) === '1'; } catch (_) { return false; } }
  const emObservacao = a => String(a?.code || '').endsWith('_OBSERVANDO');
  const curta = nomes => nomes.slice(0, 2).join(' · ') + (nomes.length > 2 ? ` e mais ${nomes.length - 2}` : '');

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
      this.draft = {};   // o que a pessoa digitou e ainda não salvou
      this.page = 0;     // página dos Detalhes técnicos
      this.parts = {};   // último HTML de cada parte: só a que mudou é redesenhada
    }

    onEnter() {
      this.ensureScaffold();
      this.refresh(true);
    }

    ensureScaffold() {
      if (!this.host || this.bound) return;
      this.bound = true;
      this.host.addEventListener('toggle', () => { this.page = 0; this.layout(); }, true);
      root.addEventListener?.('resize', () => this.layout());
      this.host.addEventListener('input', ev => {
        if (ev.target?.id) this.draft[ev.target.id] = ev.target.value;
      });
      this.host.addEventListener('click', ev => {
        const btn = ev.target.closest?.('[data-diag-action]');
        if (!btn) return;
        const action = btn.dataset.diagAction;
        if (action === 'page-prev' || action === 'page-next') {
          this.page += action === 'page-next' ? 1 : -1;
          this.layout();
        } else if (action === 'pedir-analise') {
          const res = this.api.exportToAntigravityInbox();
          this.feedback = res && res.ok
            ? `Pacote copiado (${res.filesCopied || 0} arquivos) para ${res.path || 'Estudo do GNV/omegas_inbox/'}.`
            : (res?.error || 'Não foi possível copiar o pacote.');
          this.refresh(true);
        } else if (action === 'salvar-sugestoes') {
          const res = this.api.exportEquivalencePatch();
          this.feedback = res && res.ok
            ? `Sugestões salvas em ${res.mdPath || 'Download/Omegas'}.`
            : (res?.error || 'Não foi possível salvar as sugestões.');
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
      if (res && res.ok) {
        this.draft = {};
        if (clean.priceGasolineBrl && clean.priceGnvBrl) { try { root.localStorage?.setItem(PRECOS_INFORMADOS, '1'); } catch (_) {} }
      }
      this.feedback = res && res.ok
        ? 'Preferências locais salvas (preços e adaptador OBD).'
        : (res?.error || 'Não foi possível salvar.');
      this.refresh(true);
    }

    params() {
      try { return JSON.parse(root.OmegasAutoCal.getAdvancedParams()).params || {}; } catch (_) { return {}; }
    }

    /** Cabo ligado e quadro atual da central (mesma regra de "dado velho" da barra do topo). */
    connection() {
      const state = this.store?.get?.() || {};
      const usb = state.status?.usbConnected === true;
      return { usb, fresh: usb && !!ns.LiveBarModel && ns.LiveBarModel.read(state.telemetry).sourceState !== 'none' };
    }

    refresh(force = false) {
      if (!this.host) return;
      this.ensureScaffold();
      const snap = this.api.diagnosticoSnapshot() || {};
      const sig = JSON.stringify([snap, this.connection(), this.params(), this.feedback]);
      if (!force && sig === this.lastSignature) return;
      this.lastSignature = sig;
      this.render(snap);
    }

    /** A resposta única. Só o registro de defeitos lido da central decide; aviso do momento não manda no topo. */
    answer(saude, usb) {
      if (!usb) return { level: 'off', title: 'Conecte o cabo da central', say: 'Ligue o cabo USB na central e no aparelho, com a chave ligada.' };
      if (saude.defeitos.length) {
        const mais = saude.defeitos.length > 1 ? ` e mais ${saude.defeitos.length - 1}` : '';
        return { level: 'warn', title: `Atenção: ${saude.defeitos[0].nome}${mais}`, say: saude.defeitos[0].oQueFazer };
      }
      if (saude.estado === 'sem_defeito' && saude.verificadas > 0) {
        const n = saude.verificadas;
        return { level: 'ok', title: 'Nenhum defeito na leitura feita ao conectar', say: `A central vigia ${n} ${n === 1 ? 'item' : 'itens'}.` };
      }
      return { level: 'unknown', title: 'Ainda não sei', say: 'Deixe o cabo ligado, ligue o motor e espere a central responder.' };
    }

    topHtml(snap) {
      const { usb, fresh } = this.connection();
      const atual = fresh && snap.live?.hasMp48 === true;
      const lido = usb && ns.SaudeCentral ? ns.SaudeCentral.resumo(this.params()) : null;
      const saude = lido || { estado: 'desconhecido', titulo: '—', texto: '', defeitos: [], verificadas: null, usoGasPct: null };
      const lista = snap.realtimeIntelligence?.physicalAlerts?.activeAlerts;
      const avisos = Array.isArray(lista) ? lista : null;
      const resposta = this.answer(saude, usb);
      const visiveis = (avisos || []).filter(a => a.code !== AVISO_SO_NOS_DETALHES);
      const nomesAvisos = visiveis.filter(a => !emObservacao(a)).map(a => AVISOS[a.code] || 'Aviso da central');
      const leitor = snap.obd?.connected ? 'Leitor do carro ligado'
        : snap.obd?.state === 'conectando' ? 'Procurando o leitor do carro sozinho' : 'Leitor do carro (opcional) desligado';
      const semPermissao = snap.storage?.allFilesAccess === false || snap.obd?.state === 'sem_permissao';

      const cards = [
        ['Defeitos guardados', saude.defeitos.length ? String(saude.defeitos.length) : saude.verificadas > 0 && saude.estado === 'sem_defeito' ? 'Nenhum' : '—',
          // Os defeitos são lidos uma vez por conexão: a tela diz isso em vez de parecer ao vivo.
          saude.defeitos.length ? `${curta(saude.defeitos.map(d => d.nome))} · lido ao conectar`
            : saude.estado !== 'sem_defeito' ? saude.texto : saude.verificadas > 0 ? 'Lido ao conectar' : ''],
        ['Uso do gás', saude.usoGasPct === null ? '—' : `${saude.usoGasPct}%`,
          saude.usoGasPct === null ? '' : 'do tempo no gás, segundo os contadores da central'],
        ['Avisos de agora', !atual || !avisos ? '—' : nomesAvisos.length ? curta(nomesAvisos) : visiveis.length ? 'Conferindo' : 'Nenhum', ''],
        ['Conexão', !usb ? 'Cabo desligado' : atual ? 'Central respondendo' : 'Sem leitura da central',
          semPermissao ? 'Falta permissão: abra os detalhes' : leitor],
      ];
      return `
        <div class="diag-answer" data-level="${resposta.level}" role="status">
          <h2 id="diagTitle">${esc(resposta.title)}</h2>
          ${resposta.say ? `<p>${esc(resposta.say)}</p>` : ''}
        </div>
        <div class="diag-summary">${cards.map(([rotulo, valor, detalhe]) =>
          `<article class="diag-sum-card"><small>${esc(rotulo)}</small><b${/^\d+%?$/.test(valor) ? ' class="diag-num"' : ''}>${valor.endsWith('%') ? '<i>Cerca de</i>' : ''}${esc(valor)}</b>${detalhe ? `<span>${esc(detalhe)}</span>` : ''}</article>`).join('')}</div>`;
    }

    /** Redesenha só as partes que mudaram: o <details> fica no lugar (aberto continua aberto). */
    paint(parts) {
      const frame = body => `<div class="diag-wrap"><div data-diag="top">${body.top}</div>`
        + `<details class="diag-tech"><summary><span class="diag-open">Detalhes técnicos</span><span class="diag-close">‹ Voltar ao resumo</span></summary>`
        + `<div class="diag-pages"><div class="diag-view"><div class="diag-flow"><div data-diag="actions">${body.actions}</div><div data-diag="live">${body.live}</div><div data-diag="config">${body.config}</div></div></div>`
        + `<nav class="diag-pager" aria-label="Páginas dos detalhes"><button type="button" class="secondary" data-diag-action="page-prev">‹ Anterior</button><span class="diag-page-n"></span>`
        + `<button type="button" class="secondary" data-diag-action="page-next">Próximo ›</button></nav></div></details></div>`;
      if (!this.host.querySelector) { this.host.innerHTML = frame(parts); return; }
      if (!this.host.querySelector('.diag-tech')) {
        this.host.innerHTML = frame({ top: '', actions: '', live: '', config: '' });
        this.parts = {};
      }
      for (const [name, html] of Object.entries(parts)) {
        const node = this.host.querySelector(`[data-diag="${name}"]`);
        const typing = typeof document !== 'undefined' && node.contains(document.activeElement) && ['INPUT', 'SELECT'].includes(document.activeElement.tagName);
        if (this.parts[name] === html || typing) continue;
        this.parts[name] = html;
        node.innerHTML = html;
      }
      this.layout();
    }

    /** Sem rolagem: o conteúdo corre em colunas do tamanho da área visível e cada coluna é uma página. */
    layout() {
      const view = this.host?.querySelector?.('.diag-view');
      const flow = view?.querySelector('.diag-flow');
      if (!flow || !view.clientWidth) return;
      const gap = parseFloat(root.getComputedStyle(flow).columnGap) || 0;
      const step = view.clientWidth + gap;
      const total = Math.max(1, Math.round((flow.scrollWidth + gap) / step));
      const focused = typeof document !== 'undefined' && flow.contains(document.activeElement) ? document.activeElement : null;
      // campo em foco (teclado aberto muda a altura): a página acompanha o campo
      if (focused) this.page = Math.floor((focused.getBoundingClientRect().left - flow.getBoundingClientRect().left + 1) / step);
      this.page = Math.min(Math.max(this.page, 0), total - 1);
      flow.style.transform = `translateX(${-this.page * step}px)`;
      this.host.querySelector('.diag-page-n').textContent = `${this.page + 1} de ${total}`;
      this.host.querySelector('[data-diag-action="page-prev"]').disabled = this.page === 0;
      this.host.querySelector('[data-diag-action="page-next"]').disabled = this.page === total - 1;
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
      const rt = snap.realtimeIntelligence || {};
      const rtPairing = rt.pairing || {};
      const rtLayers = rt.layerSeparation || {};
      const rtSteps = rt.kMapSteps || {};
      const rtAlerts = rt.physicalAlerts || {};
      const rtObdMix = rt.obdMixture || {};
      const rel = snap.reliability || {};
      const align = rel.alignment || {};
      const vObd = snap.virtualObd || {};
      const precos = cfg.pricesInformed === true || precosGuardados();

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
          : 'estimativa pelo ar que entra no motor';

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
              <p class="diag-item-cause">Possível causa: ${esc(ev.causeText || '—')}</p>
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

      const lastPair = rtPairing.lastMatchedPair || eqCorr.lastMatchedPair || null;
      const envMapTol = rtPairing.envelopeMapTolBar ?? eqCorr.envelopeMapTolBar ?? 0.03;
      const envRpmTol = rtPairing.envelopeRpmTol ?? eqCorr.envelopeRpmTol ?? 150;
      const livePairHtml = lastPair
        ? `<div class="diag-live-pair"><b>Par ao vivo (MAP ±${num(envMapTol, 2)} bar · RPM ±${num(envRpmTol, 0)} · zero mínimo):</b> ${esc(lastPair.rpm)} rpm · ${num(lastPair.mapBar, 2)} bar${lastPair.deltaRpm != null ? ` (Δ${num(lastPair.deltaRpm, 0)} rpm / Δ${num(lastPair.deltaMapBar, 3)} bar)` : ''} · T.inj GNV ${num(lastPair.gnvPetrolMs, 2)} ms vs Gas ${num(lastPair.gasRefPetrolMs, 2)} ms → passo <b>${num(lastPair.stepPct, 1)}%</b> (erro ${num(lastPair.rawDeltaPct, 1)}%) · <span>${lastPair.obdUsed ? 'com OBD' : 'só MP48'}</span> ${confBadge(lastPair.confidencePct, lastPair.confidence, lastPair.confidenceFactors)}${lastPair.blockedByPhysicalLimit ? ` <strong class="diag-limit-tag">${esc(lastPair.physicalLimitNote || 'Limite físico (redutor/bico) — NÃO se resolve subindo K')}</strong>` : ''}</div>`
        : `<div class="diag-live-pair diag-live-pair-wait">Par ao vivo (MAP ±${num(envMapTol, 2)} bar · RPM ±${num(envRpmTol, 0)} · zero mínimo): aguardando 1 tick de GNV em envelope já visto na gasolina (funciona com ou sem OBD).</div>`;

      const layerWarnings = Array.isArray(rtLayers.warnings) ? rtLayers.warnings : [];
      const recLayer = rtLayers.recommendedLayer || '';
      const recLayerLabel = recLayer === 'MAPA_K'
        ? 'Mapa K local (rpm × MAP)'
        : recLayer === 'CURVA_K'
          ? 'Curva K global'
          : recLayer === 'NEUTRO_REVISAR_CAMADAS'
            ? 'Revisar as duas camadas antes de ajustar'
            : '—';
      const antiDoubleHtml = layerWarnings.length
        ? `<div class="diag-guard-box" role="alert">
            <strong>Guarda anti-dupla-correção (Mapa K local × Curva K global)</strong>
            <ul>${layerWarnings.map(w => `<li><b>${esc(w.bandLabel || w.sourceLayer)}</b> → <span>${esc(w.message)}</span></li>`).join('')}</ul>
            <div class="diag-item-meta">Camada recomendada: <b>${esc(recLayerLabel)}</b> — ${esc(rtLayers.recommendedReason || '')}</div>
          </div>`
        : `<div class="diag-item-meta diag-guard-ok">Separação Mapa K local × Curva K global: sem risco de dupla correção detectado.${rtLayers.recommendedReason ? ` ${esc(rtLayers.recommendedReason)}` : ''}</div>`;

      const activePhysAlerts = Array.isArray(rtAlerts.activeAlerts) ? rtAlerts.activeAlerts : [];
      const recentPhysAlerts = Array.isArray(rtAlerts.recentAlerts) ? rtAlerts.recentAlerts : [];
      const shownPhysAlerts = activePhysAlerts.length ? activePhysAlerts : recentPhysAlerts.filter(a => a.activeNow || a.confirmed5s);
      const physAlertBannerHtml = shownPhysAlerts.length
        ? `<section class="diag-card diag-card-wide diag-alert-card" role="alert" aria-label="Alertas de pressão e saturação física">
            <header>
              <div><h3>Alertas reais de pressão (Pdiff) e saturação física</h3><span>Referência Landi Renzo: nominal ${num(rtAlerts.nominalPdiffBar ?? 2.0, 2)} bar ± ${num(rtAlerts.nominalTolPct ?? 3, 0)}% · lenta &gt; ${num(rtAlerts.highIdleThresholdBar ?? 2.5, 2)} bar por 5 s · carga &lt; ${num(rtAlerts.lowLoadThresholdBar ?? 1.3, 2)} bar · tg ≥ ${num(rtAlerts.gasSaturationWarnMs ?? 22, 0)}–${num(rtAlerts.gasSaturationCritMs ?? 24, 0)} ms</span></div>
              ${rtAlerts.doNotRaiseK ? '<span class="diag-badge-ro">Limite físico — NÃO subir K</span>' : '<span class="diag-badge-ro">Só alerta</span>'}
            </header>
            <ul class="diag-list">${shownPhysAlerts.map(a => `<li class="diag-item">
              <div class="diag-item-head"><strong>${esc(a.title || a.code)}</strong><span><b>${num(a.value, 2)} ${esc(a.unit || '')}</b> · ${esc(a.severity || '')}${a.activeNow ? ' · ATIVO AGORA' : ' · recente'}</span></div>
              <p class="diag-item-cause">${esc(a.message || '')}</p>
            </li>`).join('')}</ul>
          </section>`
        : `<div class="diag-item-meta diag-phys-ok">Pressão e bicos: Pdiff ${rtAlerts.lastPressureDiffBar != null ? num(rtAlerts.lastPressureDiffBar, 2) + ' bar' : '—'} · tg ${rtAlerts.lastGasMs != null ? num(rtAlerts.lastGasMs, 2) + ' ms' : '—'} · sem alerta de alta pressão (&gt; 2,50 bar na lenta/5 s), queda em carga (&lt; 1,30 bar) ou saturação (≥ 22–24 ms).</div>`;

      const kStepsList = Array.isArray(rtSteps.steps) ? rtSteps.steps : [];
      const kRampList = Array.isArray(rtSteps.rampProposals) ? rtSteps.rampProposals : [];
      const kStepsHtml = kStepsList.length
        ? `<ul class="diag-list">${kStepsList.slice(0, 12).map(st => `<li class="diag-item">
            <div class="diag-item-head"><strong>Degrau ${esc(st.kLeft)} → ${esc(st.kRight)} (${st.jump > 0 ? '+' : ''}${esc(st.jump)} pts)</strong><span>${num(st.petrolMs, 1)} ms · ${esc(st.rpmLeft)} → ${esc(st.rpmRight)} rpm · ${esc(st.severity || '')}</span></div>
            <p class="diag-item-cause">${esc(st.plainSummary || '')}</p>
          </li>`).join('')}</ul>
          ${kRampList.length ? `<div class="diag-table-wrap"><table class="diag-table">
            <thead><tr><th>Célula</th><th>K atual</th><th>Rampa sugerida</th><th>Δ</th><th>Status</th></tr></thead>
            <tbody>${kRampList.slice(0, 24).map(rp => `<tr>
              <td>${num(rp.petrolMs, 1)} ms · ${esc(rp.rpmBin)} rpm</td>
              <td>${esc(rp.currentK)}</td>
              <td><b>${esc(rp.proposedK)}</b></td>
              <td>${rp.deltaK > 0 ? '+' : ''}${esc(rp.deltaK)}</td>
              <td><span class="diag-badge-ro">Só sugestão</span></td>
            </tr>`).join('')}</tbody>
          </table></div>` : ''}`
        : '<div class="diag-empty">Nenhum degrau brusco (&gt; 8 pontos entre colunas adjacentes de RPM) detectado no Mapa K lido.</div>';

      const mixturePrimaryLabel = rtObdMix.connected && rtObdMix.o2PrimaryLabel
        ? rtObdMix.o2PrimaryLabel
        : (m.mixtureLabel || '—');
      const stftVal = rtObdMix.stft1Pct != null ? rtObdMix.stft1Pct : obd.stftPct;
      const ltftVal = rtObdMix.ltft1Pct != null ? rtObdMix.ltft1Pct : obd.ltftPct;
      const mixtureSubDetail = rtObdMix.connected
        ? `O2 (primário): ${num(rtObdMix.o2LatestV ?? obd.o2B1S1V, 2)} V · STFT1 ${num(stftVal, 1)}% · LTFT1 ${num(ltftVal, 1)}% (${esc(rtObdMix.trimSecondaryLabel || 'secundário')})`
        : `O2: ${num(obd.o2B1S1V, 2)} V · STFT1 ${num(stftVal, 1)}% · LTFT1 ${num(ltftVal, 1)}%`;

      const eqSummaryMeta = `Pares casados sem mínimo (MAP ±${num(envMapTol, 2)} bar · RPM ±${num(envRpmTol, 0)}) · Meta restante: 0% · Atual restante: ${eqCorr.meanAbsRemainingPct != null ? num(eqCorr.meanAbsRemainingPct, 2) + '%' : '—'} · Tendência: ${esc(eqCorr.trendStatus || '—')} · Passo ±5%`;

      const glossaryHtml = GLOSSARY.map(([term, desc]) =>
        `<div class="diag-glossary-row"><b>${esc(term)}</b><span>${esc(desc)}</span></div>`
      ).join('');

      const defeitos = ns.SaudeCentral && this.connection().usb ? ns.SaudeCentral.resumo(this.params()).defeitos : [];
      const value = (id, saved) => esc(this.draft[id] ?? saved);
      const actions = `
          <div class="diag-head-actions">
            ${permBanners.join('')}
            <button type="button" class="secondary" data-diag-action="pedir-analise">Salvar pacote para análise</button>
            <button type="button" class="secondary" data-diag-action="salvar-sugestoes">Salvar sugestões em arquivo</button>
          </div>
          ${this.feedback ? `<div class="diag-feedback" role="status">${esc(this.feedback)}</div>` : ''}`;
      const liveHtml = `
          <div class="diag-item-meta">Sessão atual: ${esc(snap.sessionId || 'aguardando telemetria')} · Regime: <b>${esc(snap.activeRegimeId || '—')}</b> · Torque din.: ${num(m.torqueDynKgfm, 1)} kgfm · Carga: ${num(m.torqueLoadKgfm, 1)} kgfm · Avanço: ${num(m.timingDeg, 1)}° (${esc(m.timingStatus || '—')})</div>
          <div class="diag-item-meta">Qualidade: MP48 ${rel.mp48QualityScore ?? 0}/100 · OBD ${rel.obdQualityScore ?? 0}/100 · ${esc(lagText)} · ${esc(vObdSummary)}</div>
          ${defeitos.length ? `<section class="diag-card diag-card-wide"><header><h3>O que fazer com cada defeito</h3></header>
            <ul class="diag-list">${defeitos.map(d => `<li class="diag-item"><div class="diag-item-head"><strong>${esc(d.nome)}</strong></div><p class="diag-item-cause">${esc(d.oQueFazer)}</p></li>`).join('')}</ul></section>` : ''}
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
              <small>Mistura (Sonda O2 primária)</small>
              <b>${esc(mixturePrimaryLabel)}</b>
              <span>${esc(mixtureSubDetail)}</span>
            </article>
            <article class="diag-kpi">
              <small>Consumo instantâneo</small>
              <b>${esc(consInst)}</b>
              <span>Rendimento: ${esc(effInst)} (${esc(methodLabel)})</span>
            </article>
            <article class="diag-kpi">
              <small>Custo / km · Viagem</small>
              <b>${precos && m.costPerKmBrl != null ? `R$ ${num(m.costPerKmBrl, 2)}/km` : '—'}</b>
              <span>Dist.: ${num(trip.distanceKm, 2)} km · Gasto: ${precos && trip.totalCostBrl != null ? `R$ ${num(trip.totalCostBrl, 2)}` : '—'} · Base gas.: ${baseline.cellCount || 0} células</span>
            </article>
          </section>

          ${physAlertBannerHtml}

          <div class="diag-panels">
            <section class="diag-card diag-card-wide" aria-label="Correção de equivalência">
              <header>
                <div><h3>Correção de equivalência (Mapa K e Curva K)</h3><span>${esc(eqSummaryMeta)}</span></div>
              </header>
              ${livePairHtml}
              ${antiDoubleHtml}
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

            <section class="diag-card diag-card-wide" aria-label="Degraus bruscos no Mapa K">
              <header><h3>Degraus bruscos no Mapa K (&gt; 8 pts entre RPM adjacentes)</h3><span>Rampa suavizada célula por célula · somente sugestão (nunca grava sozinho)</span></header>
              ${kStepsHtml}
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

            <section class="diag-card diag-card-wide" aria-label="Glossário de parâmetros">
              <header><h3>Glossário em linguagem simples</h3><span>Todo termo técnico explicado em uma linha</span></header>
              <div class="diag-glossary">${glossaryHtml}</div>
            </section>
          </div>`;
      this.paint({ top: this.topHtml(snap), actions, live: liveHtml, config: `
            <section class="diag-card" aria-label="Configurações locais e pasta pública">
              <header><h3>Preços, leitor do carro e gravação</h3><span>${esc(storage.activeRoot || '/storage/emulated/0/Download/Omegas')}</span></header>
              <div class="diag-config-form">
                <label><span>Gasolina (R$/L)</span><input id="diagPriceGas" type="text" inputmode="decimal" value="${value('diagPriceGas', precos ? cfg.priceGasolineBrl ?? '' : '')}"></label>
                <label><span>GNV (R$/m³)</span><input id="diagPriceGnv" type="text" inputmode="decimal" value="${value('diagPriceGnv', precos ? cfg.priceGnvBrl ?? '' : '')}"></label>
                <label><span>AFR gasolina</span><input id="diagAfr" type="text" inputmode="decimal" value="${value('diagAfr', cfg.afrGasoline ?? 14.7)}"></label>
                <label><span>Nome BT OBD</span><input id="diagObdName" type="text" value="${value('diagObdName', obd.deviceName || 'OBDII')}"></label>
                <label><span>MAC BT OBD</span><input id="diagObdAddr" type="text" value="${value('diagObdAddr', obd.deviceAddress || '01:23:45:67:89:BA')}"></label>
                <button type="button" class="secondary" data-diag-action="save-config">Salvar ajustes</button>
              </div>
            </section>` });
    }
  }

  ns.DiagnosticoScreen = DiagnosticoScreen;
})(typeof window !== 'undefined' ? window : globalThis);
