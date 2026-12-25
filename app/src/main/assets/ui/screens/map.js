(function (root) {
  'use strict';
  const ns = root.OmegasUi = root.OmegasUi || {};
  const DEFAULT_RPM_BINS = [850, 1350, 1850, 2500, 3000, 3500, 4000, 4500, 5000, 5500, 6000, 6500];

  // Desconhecido (null/vazio) fica desconhecido: Number(null) seria 0 e viraria "0,0% · equivalente".
  function finite(value) { return value === null || value === undefined || value === '' || !Number.isFinite(Number(value)) ? null : Number(value); }
  function parseJson(value) {
    if (!value) return null;
    if (typeof value !== 'string') return value;
    try { return JSON.parse(value); } catch (_) { return null; }
  }
  function validRpmBins(list) {
    return Array.isArray(list) && list.length === 12 && list.every(v => finite(v) !== null && Number(v) > 0);
  }
  function fmt(value, digits) {
    const n = finite(value);
    return n === null ? '—' : n.toLocaleString('pt-BR', { minimumFractionDigits: digits, maximumFractionDigits: digits });
  }
  function text(id, value) {
    const node = document.getElementById(id);
    const next = value == null ? '—' : String(value);
    if (node && node.textContent !== next) node.textContent = next; // mesmo texto: nenhuma escrita no DOM
  }

  class MapScreen {
    constructor(store, api, router) {
      this.store = store;
      this.api = api;
      this.router = router || null;
      this.root = document.querySelector('[data-screen="map"]');
      this.host = document.getElementById('mapGrid');
      this.editor = new root.OmegasMapEditor.MapEditor();
      this.cells = new Map();
      this.rowHeaders = [];
      this.columnHeaders = [];
      this.reading = false;
      this.readRequested = false;
      this.dragStart = null;
      this.review = null;
      this.lastOperationState = '';
      this.writeStartedAt = null;
      this.pendingContext = null;
      this.liveContext = null;
      this.curveImport = null;
      this.rpmBinsReadAsked = false;
      this.lastRenderedRpmBins = '';
      this.activeCell = null;
      this.ensureContextChrome();
      this.ensureSuggestionChrome();
      this.bind();
      if (typeof root.addEventListener === 'function') {
        root.addEventListener('omegas-rpm-bins-updated', event => {
          const detail = event?.detail;
          if (detail && validRpmBins(detail.rpmBins)) {
            this.applyLiveRpmBins(detail.rpmBins, detail.source || 'CENTRAL');
          }
        });
      }
    }

    /** Resolve os 12 bins de RPM reais (GIRI_PER_K 0x003D), caindo para o padrão só se ainda não houver leitura da central. */
    resolveLiveRpmBins(payloadAxes) {
      if (payloadAxes?.rpmBinsSource === 'CENTRAL' && validRpmBins(payloadAxes.rpmBins)) {
        return { bins: payloadAxes.rpmBins.map(v => Math.round(Number(v))), source: 'CENTRAL' };
      }
      const bridge = root.OmegasAutoCal;
      if (bridge && typeof bridge.getKRpmBinsStatus === 'function') {
        try {
          const s = parseJson(bridge.getKRpmBinsStatus());
          if (s?.rpmBinsSource === 'CENTRAL' && validRpmBins(s.rpmBins)) {
            return { bins: s.rpmBins.map(v => Math.round(Number(v))), source: 'CENTRAL' };
          }
        } catch (_) {}
      }
      if (bridge && typeof bridge.getAdvancedParams === 'function') {
        try {
          const adv = parseJson(bridge.getAdvancedParams());
          const entry = adv?.params?.GIRI_PER_K;
          if (entry?.state === 'OK' && validRpmBins(entry.values)) {
            return { bins: entry.values.map(v => Math.round(Number(v))), source: 'CENTRAL' };
          }
        } catch (_) {}
      }
      if (validRpmBins(payloadAxes?.rpmBins)) {
        return { bins: payloadAxes.rpmBins.map(v => Math.round(Number(v))), source: payloadAxes.rpmBinsSource || 'PADRAO' };
      }
      return { bins: DEFAULT_RPM_BINS.slice(), source: 'PADRAO' };
    }

    /** Somente leitura: pede os 12 bins GIRI_PER_K se ainda não vieram da central nesta sessão. */
    requestLiveRpmBinsRead() {
      if (this.rpmBinsReadAsked || this.editor.rpmBinsSource === 'CENTRAL') return;
      if (this.store.get()?.status?.usbConnected === false) return;
      const bridge = root.OmegasAutoCal;
      if (!bridge || typeof bridge.readKRpmBins !== 'function') return;
      this.rpmBinsReadAsked = true;
      try { bridge.readKRpmBins(); } catch (_) {}
    }

    /** Atualiza os 12 cabeçalhos de RPM da tabela in-place, sem perder seleção nem rolar a tela. */
    applyLiveRpmBins(bins, source) {
      if (!this.editor.hasMap() || !validRpmBins(bins)) return false;
      const roundedBins = bins.map(v => Math.round(Number(v)));
      const src = source || 'CENTRAL';
      const sig = `${src}:${roundedBins.join(',')}`;
      this.editor.setRpmBins(roundedBins, src);
      if (sig === this.lastRenderedRpmBins) return false;
      this.lastRenderedRpmBins = sig;
      const tip = src === 'CENTRAL'
        ? 'Selecionar ou desmarcar toda esta faixa de RPM (lida da central)'
        : 'Selecionar ou desmarcar toda esta faixa de RPM (padrão; aguardando leitura)';
      this.columnHeaders.forEach((header, column) => {
        if (!header) return;
        header.dataset.rpmSource = src;
        header.title = tip;
        const textVal = roundedBins[column].toLocaleString('pt-BR');
        const b = header.querySelector?.('b');
        if (b) { if (b.textContent !== textVal) b.textContent = textVal; }
        else header.innerHTML = `<b>${textVal}</b>`;
      });
      const snapshot = this.editor.snapshot();
      this.cells.forEach(cell => {
        const row = Number(cell.dataset.row);
        const col = Number(cell.dataset.column);
        cell.setAttribute?.('aria-label', `${fmt(snapshot.axes.petrolBins[row], 1)} ms, ${roundedBins[col]} RPM, K ${snapshot.rows[row][col]}`);
      });
      if (this.activeCell && Number.isInteger(this.activeCell.row) && Number.isInteger(this.activeCell.column)) {
        text('mapActiveCell', `${fmt(snapshot.axes.petrolBins[this.activeCell.row], 1)} ms · ${fmt(roundedBins[this.activeCell.column], 0)} RPM`);
      }
      return true;
    }

    syncLiveRpmBins() {
      if (!this.editor.hasMap()) return;
      const resolved = this.resolveLiveRpmBins(null);
      if (resolved.source === 'CENTRAL') {
        this.applyLiveRpmBins(resolved.bins, 'CENTRAL');
      }
    }

    key(row, column) { return `${row}:${column}`; }

    ensureContextChrome() {
      const intro = this.root?.querySelector('.page-intro.action-intro');
      const actions = intro?.querySelector('.inline-actions');
      if (intro && !document.getElementById('mapLiveLabel')) {
        const live = document.createElement('div');
        live.className = 'map-live-condition';
        live.innerHTML = '<small>AGORA</small><b id="mapLiveLabel">Aguardando condição válida</b><span id="mapLiveCell">célula —</span>';
        intro.insertBefore(live, actions || null);
      }
    }

    ensureSuggestionChrome() {
      const toolbar = this.root?.querySelector('.surface-toolbar > div');
      if (!toolbar || document.getElementById('mapShowEquivalence')) return;
      const status = this.root?.querySelector('.page-intro p');
      if (status) status.id = 'mapSuggestionStatus';
      const toggle = document.createElement('button');
      toggle.id = 'mapShowEquivalence';
      toggle.type = 'button';
      toggle.className = 'quiet-button';
      toggle.textContent = 'Equivalência % por RPM';
      toggle.addEventListener('click', () => {
        this.showEquivalence = !this.showEquivalence;
        this.host.hidden = !!this.showEquivalence;
        document.getElementById('mapEquivalence').hidden = !this.showEquivalence;
        toggle.textContent = this.showEquivalence ? 'Voltar ao Mapa K' : 'Equivalência % por RPM';
      });
      toolbar.appendChild(toggle);
      const prepare = document.createElement('button');
      prepare.id = 'mapPrepareSuggestion';
      prepare.type = 'button';
      prepare.className = 'quiet-button';
      prepare.textContent = 'Preparar sugestão';
      prepare.disabled = true;
      prepare.addEventListener('click', () => this.prepareMapSuggestion());
      toolbar.appendChild(prepare);
      const faixas = document.createElement('button');
      faixas.id = 'mapRpmBinsButton';
      faixas.type = 'button';
      faixas.className = 'quiet-button';
      faixas.textContent = 'Faixas de giro';
      faixas.addEventListener('click', () => {
        const card = document.getElementById('rpmBinsCard');
        if (card) card.open = !card.open;
      });
      toolbar.appendChild(faixas);
      const table = document.createElement('div');
      table.id = 'mapEquivalence';
      table.hidden = true;
      table.style.cssText = 'min-height:0;flex:1;overflow:hidden;padding:8px';
      table.innerHTML = this.equivalenceTable(null);
      this.host.parentNode.appendChild(table);
    }

    /** Só apresenta números calculados pelo Kotlin. Faixas de gasolina do Ledger, não nós da curva. */
    equivalenceTable(equivalence) {
      const cells = Array.isArray(equivalence?.cells) ? equivalence.cells : [];
      if (!cells.length) return '<p>Equivalência GNV × gasolina por faixa e RPM: —</p>';
      const columns = [...new Set(cells.map(c => c.column))].filter(Number.isInteger).sort((a, b) => a - b);
      const bands = [...new Set(cells.map(c => c.band))].filter(Number.isInteger).sort((a, b) => a - b);
      const header = columns.map(c => `<th scope="col">${fmt(cells.find(x => x.column === c)?.rpm, 0)}</th>`).join('');
      const rows = bands.map(b => {
        const band = cells.find(c => c.band === b);
        return `<tr><th scope="row">${fmt(band.fromMs, 1)}–${fmt(band.toMs, 1)}</th>` + columns.map(c => {
          const value = finite(cells.find(x => x.band === b && x.column === c)?.errorPercent);
          return `<td style="text-align:center;padding:8px 2px">${value === null ? '—' : fmt(value, 1) + '%'}</td>`;
        }).join('') + '</tr>';
      }).join('');
      return `<table style="width:100%;table-layout:fixed;font-size:12px"><caption>Equivalente em GNV × gasolina · diferença % · somente leitura</caption><thead><tr><th scope="col">Faixa ms / RPM</th>${header}</tr></thead><tbody>${rows}</tbody></table>`;
    }

    renderMapSuggestion(suggestion) {
      this.mapSuggestion = suggestion || null;
      const canPrepare = suggestion?.verdict === 'SUGERIR' && Array.isArray(suggestion.cells) && suggestion.cells.length > 0;
      text('mapSuggestionStatus', canPrepare ? `Sugestão pendente: ${suggestion.cells.length} células. Prepare e confira antes de gravar.`
        : suggestion?.verdict === 'JA_OK' ? 'Sem diferença local a corrigir nas faixas medidas.'
          : suggestion?.reason === 'LIMITE_DO_MAPA' ? 'A correção atingiu o limite do Mapa K. Nada será preparado.'
            : 'Ainda faltam dados confirmados para sugerir um ajuste local.');
      const button = document.getElementById('mapPrepareSuggestion');
      const blocked = !canPrepare || !this.editor.hasMap() || !!this.reading || !!this.curvePlan || !!this.curveImport;
      if (button && button.disabled !== blocked) button.disabled = blocked;
      const table = document.getElementById('mapEquivalence');
      const html = this.equivalenceTable(suggestion?.equivalence);
      if (table && html !== this.lastEquivalenceHtml) { table.innerHTML = html; this.lastEquivalenceHtml = html; }
    }

    /**
     * Consulta a sugestão na ponte e redesenha (gancho de status da rota Mapa K e fim de leitura). Ponte própria e barata
     * (getMapSuggestion, memorizada no serviço): a Equivalência inteira recalcularia índice e bandas a cada amostra.
     */
    refreshSuggestion() {
      this.syncLiveRpmBins();
      this.renderMapSuggestion(ns.AutoCalApi?.mapSuggestion?.());
    }

    prepareMapSuggestion() {
      // Refaz a consulta no toque quando há ponte; o estado apresentado pode ter sido invalidado por curva/mapa novos.
      if (ns.AutoCalApi?.mapSuggestion) this.renderMapSuggestion(ns.AutoCalApi.mapSuggestion());
      const suggestion = this.mapSuggestion;
      if (suggestion?.verdict !== 'SUGERIR' || !Array.isArray(suggestion.cells) || !suggestion.cells.length ||
          !this.editor.hasMap() || this.reading || this.curvePlan || this.curveImport || this.root?.classList.contains('is-writing')) return;
      this.showEquivalence = false;
      if (this.host) this.host.hidden = false;
      const table = document.getElementById('mapEquivalence');
      if (table) table.hidden = true;
      text('mapShowEquivalence', 'Equivalência % por RPM');
      // Nunca usa alvos guardados: o caminho existente pede prévia Kotlin sobre o mapa atualmente lido.
      this.applyContext({ suggestion: { mapChanges: suggestion.cells.map(c => ({
        row: c.row, column: c.column, deltaPercent: c.deltaPercent,
      })) } });
    }

    bind() {
      document.getElementById('mapSelectAll')?.addEventListener('click', () => {
        try { this.editor.selectAll(); this.review = null; this.renderEditor(); this.refreshSelectionPreview(); }
        catch (error) { this.alert(error.message); }
      });
      document.getElementById('mapClearSelection')?.addEventListener('click', () => {
        this.editor.clearSelection(); this.refusal = ''; this.review = null; this.renderEditor(); this.renderGrid();
      });
      document.getElementById('mapAdjustmentMode')?.addEventListener('change', () => this.applyAdjustment());
      document.getElementById('mapAdjustmentValue')?.addEventListener('input', () => this.applyAdjustment());
      document.querySelectorAll('[data-map-nudge]').forEach(button => button.addEventListener('click', () => {
        const input = document.getElementById('mapAdjustmentValue');
        if (!input) return;
        input.value = String((finite(input.value) || 0) + Number(button.dataset.mapNudge || 0));
        this.applyAdjustment();
      }));
      // Atalho = o mesmo rascunho percentual do ajuste fino; nada é gravado aqui. Sobre o valor lido, então repetir não acumula.
      document.querySelectorAll('[data-map-shortcut]').forEach(button => button.addEventListener('click', () => {
        const mode = document.getElementById('mapAdjustmentMode');
        const input = document.getElementById('mapAdjustmentValue');
        if (!mode || !input || this.root?.classList.contains('is-writing')) return;
        mode.value = 'percent';
        input.value = button.dataset.mapShortcut;
        this.applyAdjustment();
      }));
      document.getElementById('mapFineToggle')?.addEventListener('click', event => {
        const fine = !!this.root?.querySelector('.map-editor-panel')?.classList.toggle('show-fine');
        event.currentTarget.setAttribute('aria-pressed', String(fine));
        event.currentTarget.textContent = fine ? 'Voltar aos atalhos' : 'Ajuste fino';
      });
      document.getElementById('mapFromCurve')?.addEventListener('click', () => this.startCurveToMap());
      document.getElementById('mapFinishCurve')?.addEventListener('click', () => this.runCurveStage());
      document.getElementById('mapReviewButton')?.addEventListener('click', () => this.writePrepared());
    }

    onEnter(context) {
      this.pendingContext = context || null;
      if (!this.editor.hasMap() && !this.reading) {
        this.startRead(true);
        return;
      }
      if (this.editor.hasMap()) {
        this.syncLiveRpmBins();
        this.requestLiveRpmBinsRead();
        this.applyContext(this.pendingContext);
      }
    }

    /** Atualização automática ao reconectar a central (sem botão Reler). Nunca apaga edição, revisão ou gravação em curso. */
    autoSync(justConnected) {
      if (justConnected) this.rpmBinsReadAsked = false;
      if (this.reading || this.curveImport || this.review || this.root?.classList.contains('is-writing')) return;
      if (!this.editor.hasMap() || justConnected) this.startRead(true);
    }

    settleReadFailure(message) {
      this.reading = false;
      if (this.curveImport) { this.curveImport = null; const b = document.getElementById('mapFromCurve'); if (b) b.disabled = false; }
      this.editor.reset();
      this.cells.clear();
      this.rowHeaders = [];
      this.columnHeaders = [];
      if (this.host) {
        this.host.innerHTML = '<div class="map-empty-state"><b>Mapa indisponível</b><span>Leitura da central não confirmada. Verifique a conexão e tente novamente.</span></div>';
      }
      text('mapSourceStatus', 'Mapa não confirmado');
      this.store.patch({ map: { ...this.store.get().map, state: 'failed', data: null, selection: 0, review: null } });
      if (message) this.alert(message);
    }

    startRead(automatic) {
      if (this.reading) return;
      const result = this.api.startMapRead();
      if (!result?.ok || !result?.started) {
        this.settleReadFailure(result?.error || 'Não foi possível iniciar a leitura do Mapa K.');
        return;
      }
      this.reading = true;
      this.readRequested = true;
      this.review = null;
      this.rpmBinsReadAsked = false;
      this.lastRenderedRpmBins = '';
      this.activeCell = null;
      this.editor.reset();
      this.cells.clear();
      this.rowHeaders = [];
      this.columnHeaders = [];
      if (this.host) this.host.innerHTML = '<div class="map-empty-state"><div class="spinner"></div><b>Lendo Mapa K da central</b><span>13 linhas físicas · somente leitura</span></div>';
      text('mapSourceStatus', automatic ? 'Leitura automática em andamento' : 'Relendo diretamente da central');
      this.store.patch({ map: { ...this.store.get().map, state: 'reading', data: null, selection: 0, review: null } });
    }

    /**
     * Curva K → Mapa K (rotina própria; o ExportToK do original não é usado). Relê o Mapa K e a Curva K da central AGORA (nada
     * fixo: o mapa pode ter qualquer valor), refatora o produto Mapa × Curva (core/curve-to-map.js) e deixa a PROPOSTA na
     * grade. Gravar = mapa (fluxo manual, ACK + leitura de volta) e, em seguida, a curva neutra (core/balance-runner.js).
     */
    startCurveToMap() {
      const gate = root.OmegasWriteGate?.check((root.OmegasUi || {}).AutoCalApi?.equivalence?.()?.autopilot);
      if (gate && !gate.ok) { this.alert(gate.message); return; }
      if (!this.editor.hasMap() || this.reading || this.curveImport || this.root?.classList.contains('is-writing')) return;
      this.curveImport = { phase: 'map', startedAt: Date.now() };
      this.curvePlan = null;
      this.renderCurveStage();
      const button = document.getElementById('mapFromCurve');
      if (button) button.disabled = true;
      this.startRead(false);
      if (!this.reading) this.finishCurveImport('Não foi possível reler o Mapa K. Nada foi proposto.');
    }

    finishCurveImport(message) {
      this.curveImport = null;
      const button = document.getElementById('mapFromCurve');
      if (button) button.disabled = false;
      if (message) this.alert(message);
    }

    /** Chamado quando o Mapa K acabou de ser relido: agora lê a curva. */
    continueCurveToMap() {
      const pending = this.curveImport;
      if (!pending || pending.phase !== 'map') return;
      const started = this.api.startCurveRead();
      if (!started?.ok || !started?.started) {
        this.finishCurveImport(started?.error || 'Não foi possível ler a Curva K.');
        return;
      }
      this.curveImport = { phase: 'curve', startedAt: Date.now() };
      text('mapSourceStatus', 'Lendo a Curva K para propor o Mapa K');
    }

    pollCurveToMap() {
      const pending = this.curveImport;
      if (!pending || pending.phase !== 'curve') return;
      const operation = this.api.curveOperation();
      if (!operation || operation.busy) {
        // Sem resposta final e o USB caiu (evento): a espera termina e nada é proposto. Resposta final vale mesmo offline.
        if (this.store.get()?.status?.usbConnected === false) {
          this.finishCurveImport('USB desconectado: a leitura da Curva K foi interrompida. Nada foi proposto.');
        }
        return;
      }
      if (!operation.ok || !Array.isArray(operation.points) || operation.points.length !== 30 ||
          (operation.state !== 'COMPLETED' && !operation.demo)) {
        this.finishCurveImport(operation.error || 'A Curva K não retornou os 30 pontos válidos. Nada foi proposto.');
        return;
      }
      const message = this.applyCurveToMap(operation.points);
      text('mapSourceStatus', 'Mapa lido da central');
      this.finishCurveImport(message);
    }

    /** Devolve a mensagem para o dono; a proposta fica nas células (alvos) e "Gravar" fica disponível. */
    applyCurveToMap(points) {
      const planner = root.OmegasCurveToMap;
      if (!planner) return 'Rotina Curva K → Mapa K indisponível.';
      const snapshot = this.editor.snapshot();
      this.curvePlan = null;
      // Refino do piloto (Kotlin): vale em QUALQUER fase, também com a central ainda no automático (dono, 2026-10-13: não esperar o
      // 3º AutoMatch). O motor calcula a proposta o tempo todo com os nossos pontos; só pontos cujo valor na central ainda é o da
      // proposta entram (refinementTargets descarta os que a central já mexeu).
      const pilot = (root.OmegasUi || {}).AutoCalApi?.equivalence?.()?.autopilot;
      const proposal = pilot?.proposal?.known && Number(pilot?.proposal?.count) > 0 ? pilot.proposal.points : null;
      const refined = proposal && planner.refinementTargets ? planner.refinementTargets(points, proposal) : null;
      const result = planner.balance({
        tbp: points.map(point => point.petrolMs),
        k: points.map(point => point.factor),
        rowMs: snapshot.axes.petrolBins,
        cells: snapshot.rows,
        refine: refined && refined.applied ? refined.refine : null,
        // Exportação PARCIAL (dono, 2026-10-16: "não pode ser 100%"): metade do ln(K) vai para o mapa e o mapa nunca sobe acima de 200.
        share: planner.EXPORT_SHARE, softMax: planner.EXPORT_SOFT_MAX,
      });
      const summary = result.summary;
      if (!summary.rowsUsed) return 'Nenhuma linha do Mapa K cai dentro da faixa da Curva K: nada a passar para o Mapa K.';
      if (!summary.cellsChanged) return summary.nodesChanged ? 'Só a curva mudaria (o mapa já absorve tudo): use a aba Ajuste global se quiser mexer nela.' : 'Mapa K e Curva K já estão equilibrados (curva neutra nas linhas): nada a fazer.';
      const changes = [];
      result.rows.forEach(row => row.cells.forEach(cell => {
        if (cell.target !== cell.current) changes.push({ row: row.row, column: cell.column, target: cell.target });
      }));
      const nodes = result.nodes.filter(node => node.changed).map(({ index, currentRaw, targetRaw }) => ({ index, currentRaw, targetRaw }));
      this.editor.clearSelection();
      try {
        if (changes.length) this.editor.setTargetOverrides(changes);
      } catch (error) {
        this.editor.clearSelection();
        this.review = null;
        this.renderGrid();
        this.renderEditor();
        return error.message;
      }
      this.curvePlan = { changes, nodes, armed: false };
      this.review = null;
      this.renderGrid();
      this.renderEditor();
      const share = Math.round(summary.curveShare * 100);
      const extra = [
        share >= 1 ? `curva com até ${share}%` : '',
        summary.tightCells ? `${summary.tightCells} células sem folga` : '',
        summary.saturatedCells ? `${summary.saturatedCells} células não cabem em 100–255` : '',
      ].filter(Boolean).join(' · ');
      // A curva da central sai serrilhada do AutoMatch; ela é suavizada ANTES de virar mapa (senão o serrilhado vai junto).
      const smoothed = summary.smoothed && summary.roughnessBefore - summary.roughnessAfter >= 1
        ? ` · curva suavizada (serrilhado ${summary.roughnessBefore.toFixed(0)}% → ${summary.roughnessAfter.toFixed(0)}%)` : '';
      const refinedText = summary.refinedNodes ? ` · inclui o refino (${summary.refinedNodes} ${summary.refinedNodes === 1 ? 'ponto' : 'pontos'})` : '';
      return `Proposta: ${changes.length} células + ${nodes.length} pontos da curva${refinedText}${smoothed} · erro ${summary.maxRowErrorPct.toFixed(1)}%${extra ? ` · ${extra}` : ''}. Grave: mapa, depois curva.`;
    }

    /**
     * Segunda etapa: a curva refatorada, só depois do mapa confirmado pela central. Também é o que "Concluir curva" repete:
     * se a etapa falha (tempo limite, ECU recusou, curva mudou), o plano fica armado com `failed` — um plano novo partiria
     * do produto já dobrado (mapa novo × curva velha) e fixaria a dobra. A releitura trata curva já no alvo como concluída.
     */
    async runCurveStage() {
      const plan = this.curvePlan;
      const runner = root.OmegasBalanceRunner;
      if (!plan?.armed || plan.running || !runner) return;
      if (!plan.nodes.length) { this.curvePlan = null; this.renderCurveStage(); return; }
      plan.running = true;
      this.renderCurveStage();
      text('mapSourceStatus', 'Gravando a Curva K (etapa 2 de 2)');
      globalThis.OmegasApp?.operationStatus?.update('map-curve-stage', 'Curva · gravando', 'Etapa 2 de 2 · a central confirma cada ponto.');
      let outcome;
      try { outcome = await runner.writeCurveStage(this.api, plan.nodes, { reason: 'Curva K → Mapa K: curva refatorada' }); }
      catch (error) { outcome = { ok: false, error: error?.message || String(error) }; }
      plan.running = false;
      if (outcome.ok) {
        this.curvePlan = null;
        text('mapSourceStatus', 'Mapa lido da central');
        globalThis.OmegasApp?.operationStatus?.clear('map-curve-stage');
        this.alert('Mapa e Curva K gravados e conferidos pela central. A curva ficou neutra nas linhas do mapa; o AutoCal segue aprendendo o resto.');
      } else {
        plan.failed = outcome.error;
        text('mapSourceStatus', 'Curva K pendente (etapa 2 de 2)');
        globalThis.OmegasApp?.operationStatus?.fail('map-curve-stage', 'Curva · pendente',
          outcome?.error || 'O mapa foi gravado, mas a curva não foi confirmada. Toque em “Concluir curva” para tentar de novo.');
        this.alert(outcome.stale
          ? 'O mapa foi gravado, mas a Curva K mudou desde o plano e a curva planejada NÃO foi gravada. Até concluir, a correção pode estar em dobro nas linhas do mapa. Confira a Curva K em Ajuste global; “Concluir curva” tenta de novo.'
          : `O mapa foi gravado, mas a curva NÃO: ${outcome.error} Até concluir, a correção está em dobro nas linhas do mapa. Toque em “Concluir curva” para gravar só a curva planejada.`);
      }
      this.renderCurveStage();
    }

    /** "Concluir curva" só existe com a etapa 2 pendente (mapa já gravado, curva planejada ainda não confirmada); `hidden` não ocupa lugar. */
    renderCurveStage() {
      const button = document.getElementById('mapFinishCurve');
      if (button) button.hidden = !(this.curvePlan?.armed && this.curvePlan.failed && !this.curvePlan.running);
    }

    poll() {
      this.pollCurveToMap();
      const wasReading = this.reading;
      if (this.reading) {
        const result = this.api.mapReadResult();
        if (!result?.busy && result?.state !== 'READING') {
          this.reading = false;
          if (!result?.ok || result?.state === 'FAILED') {
            this.settleReadFailure(result?.error || 'Falha ao ler o Mapa K.');
          } else {
            try {
              const resolved = this.resolveLiveRpmBins(result.axes);
              const payload = {
                ...result,
                axes: {
                  ...(result.axes || {}),
                  rpmBins: resolved.bins,
                  rpmBinsSource: resolved.source,
                },
              };
              this.editor.load(payload);
              this.buildGrid();
              this.lastRenderedRpmBins = `${resolved.source}:${resolved.bins.join(',')}`;
              this.renderGrid();
              this.renderEditor();
              text('mapSourceStatus', 'Mapa lido da central');
              this.store.patch({ map: { ...this.store.get().map, state: 'ready', data: payload, selection: 0, review: null } });
              this.applyContext(this.pendingContext || this.store.get().routeContext);
              this.continueCurveToMap();
              if (resolved.source !== 'CENTRAL') this.requestLiveRpmBinsRead();
            } catch (error) {
              this.settleReadFailure(error.message);
            }
          }
        }
      }
      this.pollWrite();
      // Leitura acabou de terminar: a sugestão é redesenhada já com o mapa novo e o botão liberado.
      if (wasReading && !this.reading) this.refreshSuggestion();
    }

    buildGrid() {
      if (!this.host || !this.editor.hasMap()) return;
      this.host.innerHTML = '';
      this.cells.clear();
      this.rowHeaders = [];
      this.columnHeaders = [];
      const snapshot = this.editor.snapshot();
      const table = document.createElement('div');
      table.className = 'map-k-grid map-k-grid-with-axes';
      table.style.setProperty('--map-columns', '12');

      const corner = document.createElement('div');
      corner.className = 'map-axis-corner';
      corner.innerHTML = '<small>INJEÇÃO</small><b>ms ↓ · RPM →</b>';
      table.appendChild(corner);

      const rpmSource = snapshot.rpmBinsSource || 'PADRAO';
      const rpmBins = validRpmBins(snapshot.axes.rpmBins) ? snapshot.axes.rpmBins : DEFAULT_RPM_BINS;
      const rpmTip = rpmSource === 'CENTRAL'
        ? 'Selecionar ou desmarcar toda esta faixa de RPM (lida da central)'
        : 'Selecionar ou desmarcar toda esta faixa de RPM (padrão; aguardando leitura)';

      for (let column = 0; column < 12; column += 1) {
        const header = document.createElement('button');
        header.type = 'button';
        header.className = 'map-axis-header map-rpm-header';
        header.dataset.selectColumn = String(column);
        header.dataset.rpmSource = rpmSource;
        header.innerHTML = `<b>${Math.round(rpmBins[column] ?? DEFAULT_RPM_BINS[column]).toLocaleString('pt-BR')}</b>`;
        header.title = rpmTip;
        this.columnHeaders.push(header);
        table.appendChild(header);
      }

      for (let row = 0; row < 12; row += 1) {
        const rowHeader = document.createElement('button');
        rowHeader.type = 'button';
        rowHeader.className = 'map-axis-header map-ms-header';
        rowHeader.dataset.selectRow = String(row);
        rowHeader.innerHTML = `<b>${fmt(snapshot.axes.petrolBins[row], 1)} ms</b>`;
        rowHeader.title = 'Selecionar ou desmarcar toda esta faixa de Petrol Inj.';
        this.rowHeaders.push(rowHeader);
        table.appendChild(rowHeader);
        for (let column = 0; column < 12; column += 1) {
          const cell = document.createElement('button');
          cell.type = 'button';
          cell.className = 'map-k-cell';
          cell.dataset.row = String(row);
          cell.dataset.column = String(column);
          cell.dataset.key = this.key(row, column);
          cell.setAttribute('aria-label', `${fmt(snapshot.axes.petrolBins[row], 1)} ms, ${Math.round(rpmBins[column] ?? DEFAULT_RPM_BINS[column])} RPM, K ${snapshot.rows[row][column]}`);
          cell.innerHTML = `<b>${snapshot.rows[row][column]}</b><span></span>`;
          this.cells.set(this.key(row, column), cell);
          table.appendChild(cell);
        }
      }
      this.host.appendChild(table);
      const technical = document.createElement('div');
      technical.className = 'technical-row-note';
      // Uma vez só, em palavras do dono (2026-10-11); a 13ª linha (0C) fica fora da grade e da escrita manual.
      technical.innerHTML = '<b>Última linha: só leitura</b><span>13ª linha da central, fora desta grade</span>';
      this.host.appendChild(technical);

      table.addEventListener('click', event => {
        const columnHeader = event.target.closest('[data-select-column]');
        const rowHeader = event.target.closest('[data-select-row]');
        if (columnHeader) {
          try {
            this.editor.toggleColumn(Number(columnHeader.dataset.selectColumn));
            this.review = null;
            this.renderEditor();
            this.refreshSelectionPreview();
          } catch (error) { this.alert(error.message); }
          return;
        }
        if (rowHeader) {
          try {
            this.editor.toggleRow(Number(rowHeader.dataset.selectRow));
            this.review = null;
            this.renderEditor();
            this.refreshSelectionPreview();
          } catch (error) { this.alert(error.message); }
        }
      });
      table.addEventListener('pointerdown', event => {
        const cell = event.target.closest('.map-k-cell');
        if (!cell) return;
        this.dragStart = { row: Number(cell.dataset.row), column: Number(cell.dataset.column) };
        try { cell.setPointerCapture?.(event.pointerId); } catch (_) {}
      });
      table.addEventListener('pointerup', event => {
        const cell = event.target.closest('.map-k-cell');
        if (!cell || !this.dragStart) return;
        const end = { row: Number(cell.dataset.row), column: Number(cell.dataset.column) };
        try {
          if (end.row === this.dragStart.row && end.column === this.dragStart.column) this.editor.toggle(end.row, end.column);
          else this.editor.selectRange(this.dragStart.row, this.dragStart.column, end.row, end.column, true);
          this.review = null;
          this.renderEditor(end.row, end.column);
          this.refreshSelectionPreview();
        } catch (error) { this.alert(error.message); }
        this.dragStart = null;
      });
    }

    refreshSelectionPreview() {
      if (!this.editor.selectionCount()) {
        this.renderGrid();
        return;
      }
      const value = finite(document.getElementById('mapAdjustmentValue')?.value);
      if (value === null) {
        this.renderGrid();
        return;
      }
      this.applyAdjustment();
    }

    applyAdjustment() {
      if (!this.editor.hasMap()) return;
      const mode = document.getElementById('mapAdjustmentMode')?.value || 'percent';
      const value = finite(document.getElementById('mapAdjustmentValue')?.value);
      if (value === null) return;
      try {
        this.refusal = '';
        this.limitedCount = 0;
        this.editor.setAdjustment(mode, value);
        // Somar/percentual 0 não muda nada (dono, 2026-10-11): sem prévia, sem aviso, "Gravar" fica desabilitado.
        const noChange = value === 0 && mode !== 'target';
        if (!noChange && this.editor.selectionCount() > 0) {
          const preview = this.api.previewMapAdjustment(this.editor.selectedCells(), mode, value);
          if (!preview?.ok || !Array.isArray(preview.items)) throw new Error(preview?.error || 'Prévia do Mapa K indisponível.');
          this.editor.applyNativePreview(preview.items);
          this.limitedCount = finite(preview.limitedCount) || 0;
        }
        this.review = null;
        this.renderGrid();
        this.renderEditor();
      } catch (error) {
        // Recusado: a grade volta ao valor lido, o motivo fica à vista e não há o que gravar.
        this.refusal = error.message;
        this.review = null;
        this.renderGrid();
        this.renderEditor();
        this.alert(error.message);
      }
    }

    renderGrid() {
      if (!this.editor.hasMap()) return;
      const snapshot = this.editor.snapshot();
      let previewItems = new Map();
      if (this.editor.selectionCount() > 0) {
        try { previewItems = new Map(this.editor.buildReview().items.map(item => [this.key(item.row, item.column), item])); }
        catch (_) {}
      }
      this.cells.forEach((cell, cellKey) => {
        const row = Number(cell.dataset.row);
        const column = Number(cell.dataset.column);
        const selected = this.editor.isSelected(row, column);
        const preview = previewItems.get(cellKey);
        cell.classList.toggle('selected', selected);
        cell.classList.toggle('preview', !!preview);
        const valueNode = cell.querySelector('b');
        const deltaNode = cell.querySelector('span');
        if (valueNode) valueNode.textContent = preview ? String(preview.target) : String(snapshot.rows[row][column]);
        if (deltaNode) deltaNode.textContent = preview ? `${preview.current}→${preview.target}` : '';
      });
      this.columnHeaders.forEach((header, column) => {
        const all = Array.from({ length: 12 }, (_, row) => this.editor.isSelected(row, column)).every(Boolean);
        header.classList.toggle('selected', all);
      });
      this.rowHeaders.forEach((header, row) => {
        const all = Array.from({ length: 12 }, (_, column) => this.editor.isSelected(row, column)).every(Boolean);
        header.classList.toggle('selected', all);
      });
    }

    renderEditor(activeRow, activeColumn) {
      const count = this.editor.selectionCount();
      // "Gravar" só com algo a gravar (dono, 2026-10-11): selecionado sem mudança diz "Escolha quanto mudar".
      const changes = count ? this.editor.changeCount() : 0;
      text('mapSelectionCount', `${count} selecionada${count === 1 ? '' : 's'}`);
      const button = document.getElementById('mapReviewButton');
      if (button) {
        button.disabled = count === 0 || changes === 0;
        button.textContent = !count ? 'Gravar na central'
          : !changes ? 'Gravar na central'
            : `Gravar ${changes} ${changes === 1 ? 'alteração' : 'alterações'} na central`;
      }
      if (Number.isInteger(activeRow) && Number.isInteger(activeColumn) && this.editor.hasMap()) {
        this.activeCell = { row: activeRow, column: activeColumn };
        const snapshot = this.editor.snapshot();
        text('mapActiveCell', `${fmt(snapshot.axes.petrolBins[activeRow], 1)} ms · ${fmt(snapshot.axes.rpmBins[activeColumn], 0)} RPM`);
      }
      this.renderShortcuts(count, changes);
      this.renderCurveStage();
      this.store.patch({ map: { ...this.store.get().map, selection: count, review: this.review } });
    }

    /** Antes → depois do rascunho (menor–maior das células que mudam). */
    renderShortcuts(count, changes) {
      document.querySelectorAll('[data-map-shortcut]').forEach(button => { button.disabled = count === 0; });
      let message = 'Regule com o motor já quente. Toque nas células do mapa e depois em um atalho.';
      if (count && changes) {
        const items = this.editor.buildReview().items;
        const range = key => {
          const values = items.map(item => item[key]);
          const low = Math.min(...values);
          const high = Math.max(...values);
          return low === high ? String(low) : `${low} a ${high}`;
        };
        const cut = this.limitedCount ? ` ${this.limitedCount} ${this.limitedCount === 1 ? 'célula cortada' : 'células cortadas'} no limite.` : '';
        message = `Antes → depois: ${range('current')} → ${range('target')}.${cut} Ainda não gravado.`;
      } else if (count) {
        const tried = finite(document.getElementById('mapAdjustmentValue')?.value);
        message = tried ? 'Já está no limite: nada muda.' : 'Escolha quanto mudar.';
      }
      if (this.refusal) message = this.refusal;
      text('mapShortcutSummary', message);
    }

    renderLiveContext(context) {
      this.liveContext = context || null;
      text('mapLiveLabel', context?.label || 'Aguardando condição válida');
      const cell = context && Number.isInteger(context.row) && Number.isInteger(context.column)
        ? `célula ${context.row + 1}×${context.column + 1}`
        : 'célula —';
      text('mapLiveCell', cell);
    }

    writePrepared() {
      try {
        if (this.editor.targetOverrides?.size !== this.editor.selectionCount()) this.applyAdjustment();
        this.review = this.editor.buildReview();
      } catch (error) {
        this.alert(error.message);
        return;
      }
      if (!this.review?.items?.length) return;
      // Proposta do Curva K → Mapa K gravada sem edição: é ela que arma a etapa 2 (curva) e passa pela porta de gravação NO
      // TOQUE (dono, 2026-10-16: a proposta pode ter sido montada antes de a central voltar ao automático, ex.: Reaprender GNV).
      // Edição manual de célula não passa pela porta. Uma etapa 2 já pendente (falhou antes) não morre por uma edição manual.
      const plan = this.curvePlan;
      let proposal = false;
      if (plan && !plan.armed) {
        const sent = new Map(this.review.items.map(item => [`${item.row}:${item.column}`, item.target]));
        proposal = sent.size === plan.changes.length && plan.changes.every(c => sent.get(`${c.row}:${c.column}`) === c.target);
        if (!proposal) this.curvePlan = null;
      }
      if (proposal) {
        const gate = root.OmegasWriteGate?.check((root.OmegasUi || {}).AutoCalApi?.equivalence?.()?.autopilot);
        if (gate && !gate.ok) { this.alert(gate.message); this.review = null; this.renderEditor(); return; }
      }
      const result = this.api.writeMap(this.review.items, 'Ajuste manual confirmado na UI clean-slate');
      if (!result?.ok || !result?.started) {
        this.alert(result?.error || 'A escrita não iniciou.');
        this.review = null;
        this.renderEditor();
        return;
      }
      if (proposal) plan.armed = true;
      this.root?.classList.add('is-writing');
      this.lastOperationState = '';
      // A ponte guarda uma "última operação" só para Curva K, Mapa K, backup e reset: esta tela só segue a gravação que iniciou.
      this.writeStartedAt = result.startedAt ?? null;
      globalThis.OmegasApp?.operationStatus?.update('map', 'Mapa · preparando escrita', `${this.review.count} células · aguardando confirmação da central`);
      this.store.patch({ map: { ...this.store.get().map, state: 'writing', operation: result, review: this.review } });
    }

    pollWrite() {
      const operation = this.api.mapWriteOperation();
      if (!operation || operation.state === 'IDLE' || operation.state === 'UNAVAILABLE') return;
      if (this.writeStartedAt == null || operation.startedAt !== this.writeStartedAt) return; // operação da Curva K ou antiga
      const wasVerifying = this.lastOperationState === 'VERIFYING';
      const state = operation.verificationPending ? 'VERIFYING' : operation.state;
      if (state === this.lastOperationState && !operation.busy) return;
      this.lastOperationState = state;
      if (operation.busy) {
        const total = operation.totalCells || this.review?.count || 0;
        const detail = operation.writerMessage || `A central confirmou ${operation.confirmedCells || 0} de ${total} células`;
        globalThis.OmegasApp?.operationStatus?.update('map', 'Mapa · gravando', detail);
        return;
      }
      if (operation.verificationPending) {
        this.root?.classList.remove('is-writing', 'has-result');
        globalThis.OmegasApp?.operationStatus?.clear('map');
        globalThis.OmegasApp?.writeVerify?.begin();
        return;
      }
      if (operation.state === 'BATCH_CONFIRMED' && (operation.readbackValid === true || operation.acked === true)) {
        if (!wasVerifying) {
          this.root?.classList.remove('is-writing', 'has-result');
          globalThis.OmegasApp?.operationStatus?.clear('map');
          globalThis.OmegasApp?.writeVerify?.begin();
        }
        this.writeStartedAt = null;
        this.editor.reset();
        const reread = () => this.startRead(true);
        // Só a gravação da própria proposta puxa a etapa 2; uma etapa 2 pendente (falhou antes) espera o toque em "Concluir curva".
        if (this.curvePlan?.armed && !this.curvePlan.failed) {
          if (operation.readbackValid === true) {
            this.runCurveStage().then(reread, reread);
            return;
          }
          this.curvePlan = null;
          this.renderCurveStage();
        }
        reread();
      } else if (operation.state === 'BATCH_PARTIAL_FAILED' || operation.ok === false) {
        this.root?.classList.remove('is-writing', 'has-result');
        const failure = operation.failure || {};
        globalThis.OmegasApp?.operationStatus?.fail('map', 'Mapa · não confirmado',
          `${operation.confirmedCells || 0} células confirmadas antes da falha. ${failure.error || operation.error || 'Releia o mapa ao reconectar.'}`);
        this.writeStartedAt = null;
        if (!this.curvePlan?.failed) this.curvePlan = null; // a etapa 2 pendente de antes não morre por uma gravação manual falhar
        this.editor.reset();
      }
    }

    applyContext(context) {
      if (!context || !this.editor.hasMap()) return;
      const suggestion = context.suggestion;
      const changes = Array.isArray(suggestion?.mapChanges) ? suggestion.mapChanges : [];
      try {
        // Ajuste local do Refino (dono, 2026-10-11: a curva aprende tudo e sabe onde ajustar o quê): só o percentual por
        // célula. O alvo sai da prévia Kotlin (MapKManualPlanner), o mesmo caminho do ajuste percentual manual, sobre o
        // valor lido da central — a conta do Mapa K não é feita no JS.
        const percentOnly = changes.length > 0 && changes.every(c => c && c.after == null && c.target == null && finite(c.deltaPercent) !== null);
        if (percentOnly) {
          const groups = new Map();
          changes.forEach(c => {
            const delta = finite(c.deltaPercent);
            if (!groups.has(delta)) groups.set(delta, []);
            groups.get(delta).push({ row: Number(c.row), column: Number(c.column) });
          });
          const targets = [];
          for (const [delta, cells] of groups) {
            this.editor.clearSelection();
            cells.forEach(cell => this.editor.toggle(cell.row, cell.column));
            const preview = this.api.previewMapAdjustment(this.editor.selectedCells(), 'percent', delta);
            if (!preview?.ok || !Array.isArray(preview.items)) throw new Error(preview?.error || 'Prévia do Mapa K indisponível.');
            preview.items.forEach(item => targets.push({ row: Number(item.row), column: Number(item.column), after: Number(item.target) }));
          }
          this.editor.setTargetOverrides(targets);
          const first = targets[0] || changes[0];
          this.renderGrid();
          this.renderEditor(Number(first.row), Number(first.column));
          return;
        }
        if (changes.length) {
          this.editor.setTargetOverrides(changes);
          const first = changes[0];
          this.renderGrid();
          this.renderEditor(Number(first.row), Number(first.column));
          return;
        }
        if (suggestion) {
          const row = Number(suggestion.row);
          const column = Number(suggestion.column);
          if (Number.isInteger(row) && Number.isInteger(column)) {
            this.editor.selectOnly(row, column);
            document.getElementById('mapAdjustmentMode').value = 'percent';
            document.getElementById('mapAdjustmentValue').value = String(Number(suggestion.deltaPercent || 0));
            this.applyAdjustment();
            this.renderEditor(row, column);
            return;
          }
        }
        const row = Number(context.cell?.row ?? context.row);
        const column = Number(context.cell?.column ?? context.column);
        if (Number.isInteger(row) && Number.isInteger(column)) {
          this.editor.selectOnly(row, column);
          this.renderGrid();
          this.renderEditor(row, column);
          document.getElementById('mapAdjustmentValue')?.focus?.();
        }
      } catch (error) { this.alert(error.message); }
    }

    alert(message) {
      this.store.patch({ alert: { level: 'warning', message: String(message || 'Operação indisponível') } });
    }
  }

  ns.MapScreen = MapScreen;
})(typeof window !== 'undefined' ? window : globalThis);