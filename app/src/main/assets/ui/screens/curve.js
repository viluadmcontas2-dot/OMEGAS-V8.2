(function (root) {
  'use strict';
  const ns = root.OmegasUi = root.OmegasUi || {};
  const PROPOSAL_ROWS = 4;
  // "Longe de 1,0" (AGENTS.md, fatos de campo): voltar a 1,0 só é perigoso com correção grande (~1,5).
  const FAR_FROM_NEUTRAL = 1.5;

  // Desconhecido (null/vazio) fica desconhecido: Number(null) seria 0 e viraria "0,0% · equivalente".
  function finite(value) { return value === null || value === undefined || value === '' || !Number.isFinite(Number(value)) ? null : Number(value); }
  function fmt(value, digits) {
    const n = finite(value);
    return n === null ? '—' : n.toLocaleString('pt-BR', { minimumFractionDigits: digits, maximumFractionDigits: digits });
  }
  function text(id, value) {
    const node = document.getElementById(id);
    if (!node) return;
    const next = value == null ? '—' : String(value);
    if (node.textContent !== next) node.textContent = next;
  }
  // Campo "Fator desejado" com vírgula decimal (dono, 2026-10-11: "1,02", como o resto do app); aceita vírgula ou ponto.
  // Mesmos dígitos de antes (sem arredondar o alvo normalizado pela central), só a vírgula muda.
  function factorText(value) {
    const n = finite(value);
    if (n === null) return '';
    // Valor da central (Q14) tem cauda longa: mostra 4 casas, que cabem no campo. Valor curto fica como é.
    const short = n.toFixed(4);
    return (Number(short) === n ? String(n) : short).replace('.', ',');
  }
  function parseFactor(value) {
    return finite(typeof value === 'string' ? value.trim().replace(',', '.') : value);
  }
  // Arrasto de nó (dono, 2026-10-13): mesmos limites do botão de ajuste fino (0,6 a 1,8); passo de 0,001 (precisão da central em Q14 é maior).
  // Teto de gravação da curva K (dono, 2026-10-13): nenhum nó sobe acima de 1,8 por erro. Mesmo valor do KFactorProtocol.MAX_WRITE_FACTOR.
  const DRAG_FACTOR_MIN = 0.6;
  const DRAG_FACTOR_MAX = 1.8;
  function dragFactor(yView, scale) {
    const raw = scale.min + ((scale.height - scale.padY - yView) / (scale.height - scale.padY * 2)) * (scale.max - scale.min);
    return Math.round(Math.min(DRAG_FACTOR_MAX, Math.max(DRAG_FACTOR_MIN, raw)) * 1000) / 1000;
  }
  function escapeHtml(value) {
    return String(value ?? '').replace(/[&<>"]/g, char => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[char]));
  }

  class CurveScreen {
    constructor(store, api) {
      this.store = store;
      this.api = api;
      this.root = document.querySelector('[data-screen="curve"]');
      this.data = null;
      this.activeIndex = null;
      this.proposals = new Map();
      this.pendingSuggestion = null;
      this.reading = false;
      this.pendingSmoothSnapshot = null;
      this.writing = false;
      this.backupTask = null;
      this.restoreContext = null;
      // Gravação que parou no meio: os pontos pedidos, com o valor de antes, para o Desfazer por toque.
      this.interrupted = null;
      this.undoing = false;
      this.undoRefusal = '';
      this.bind();
    }

    bind() {
      // A leitura é automática (reconexão + 15 s), mas o botão fica para o dono forçar a releitura quando quiser (2026-10-13).
      document.getElementById('curveReadButton')?.addEventListener('click', () => this.startRead());
      document.getElementById('curveBackupSave')?.addEventListener('click', () => this.saveBackup());
      document.getElementById('curveResetButton')?.addEventListener('click', () => this.resetCurve());
      document.getElementById('curveBackupRestore')?.addEventListener('click', () => this.writeRestore());
      document.getElementById('curveBackupSelect')?.addEventListener('change', event => {
        const fileName = String(event.target?.value || '');
        this.cancelRestorePreview('');
        if (fileName) this.prepareRestore(fileName);
      });
      document.getElementById('curvePointPicker')?.addEventListener('change', event => {
        const value = event.target?.value;
        if (value !== '' && value != null) this.selectPoint(Number(value));
      });
      document.getElementById('curveSmoothButton')?.addEventListener('click', () => this.prepareSmoothing());
      document.getElementById('curvePreparePoint')?.addEventListener('click', () => this.prepareActivePoint());
      // Fator digitado e confirmado já vira prévia (em tela baixa não há botão "Preparar"). Nada é gravado.
      document.getElementById('curveTargetFactor')?.addEventListener('change', () => this.prepareActivePoint());
      // Botão apagado não tira o foco sozinho: qualquer toque fora do campo o solta, e o valor digitado vira prévia.
      this.root?.addEventListener?.('pointerdown', event => {
        const input = document.getElementById('curveTargetFactor');
        // Gravar que estava apagado neste toque só prepara: gravar exige um toque com o botão já aceso.
        this.skipReviewClick = event.target?.id === 'curveReviewButton' && event.target.disabled === true;
        if (input && document.activeElement === input && event.target !== input) input.blur();
      }, true);
      document.querySelectorAll('[data-curve-nudge]').forEach(button => button.addEventListener('click', () => this.nudgeActive(Number(button.dataset.curveNudge) || 0)));
      document.getElementById('curveClearProposals')?.addEventListener('click', () => {
        this.cancelRestorePreview('Restauração descartada · nenhuma escrita enviada');
        this.pendingSuggestion = null;
        const suggestion = document.getElementById('curveSuggestionFocus');
        if (suggestion) suggestion.hidden = true;
        this.proposals.clear();
        this.syncActiveEditor();
        this.renderChart();
        this.renderProposalList();
      });
      document.getElementById('curveReviewButton')?.addEventListener('click', () => {
        if (this.skipReviewClick) { this.skipReviewClick = false; return; }
        this.writePrepared();
      });
      this.bindDrag();
      this.plotPortrait = globalThis.matchMedia?.('(orientation: portrait)');
      this.plotCompact = globalThis.matchMedia?.('(orientation: landscape) and (max-height: 480px)');
      const redrawPlot = () => { if (this.root?.classList.contains('active')) this.renderChart(); };
      this.plotPortrait?.addEventListener?.('change', redrawPlot);
      this.plotCompact?.addEventListener?.('change', redrawPlot);
      this.renderResetState();
    }

    /** "Curva K toda em 1,0": desligado sem curva lida; aviso à vista só quando a curva está longe de 1,0. */
    renderResetState() {
      const button = document.getElementById('curveResetButton');
      if (!button) return;
      const points = this.points();
      button.disabled = !points.length;
      // O aviso vai dentro do próprio botão: fica à vista sem tirar espaço do rodapé nas telas baixas.
      const warning = !points.length ? 'curva não lida'
        : points.some(point => finite(point.factor) >= FAR_FROM_NEUTRAL) ? '⚠ pode desligar o gás'
          : '';
      const label = `Curva K toda em 1,0${warning ? `<small>${warning}</small>` : ''}`;
      if (button.innerHTML !== label) button.innerHTML = label;
    }

    /**
     * Aviso da gravação interrompida, sempre a partir da ÚLTIMA leitura da central. Sem leitura = "não sei".
     * O Desfazer só existe com leitura e só age no toque.
     */
    renderInterrupted() {
      const host = document.getElementById('curveSuggestionFocus');
      if (!host || !this.interrupted) return;
      host.hidden = false;
      // Sempre pela última leitura, ponto a ponto, contra {antes, alvo}: nunca pela contagem de confirmações.
      if (!this.points().length) {
        host.innerHTML = '<b>Não sei como ficou na central. Reconecte o cabo para eu conferir.</b>';
        return;
      }
      // Outra central, ou a curva mudou depois: os valores guardados não valem para ela. Sem Desfazer.
      if (this.curveChanged) {
        this.interrupted = null;
        host.innerHTML = '<b>A curva mudou desde a gravação que parou. Confira antes de mexer.</b>';
        return;
      }
      const wanted = this.interrupted;
      const changed = this.changedByInterrupted();
      const written = wanted.filter(item => this.rawAt(item.index) === item.targetRaw).length;
      if (!changed.length || written === wanted.length) {
        this.interrupted = null;
        host.innerHTML = `<b>${changed.length ? 'Gravado' : 'A gravação falhou. A central continua como antes.'}</b>`;
        return;
      }
      const strange = changed.filter(item => this.rawAt(item.index) !== item.targetRaw)
        .map(item => `Ponto ${item.index + 1}: ${fmt(this.rawAt(item.index) / 16384, 3)}`);
      host.innerHTML = `<b>Gravei só uma parte: ${written} de ${wanted.length}. Veja o que ficou na central.</b>${strange.length ? `<span>${strange.join(' · ')} (nem o antes nem o novo)</span>` : ''}<button type="button" class="primary" data-curve-undo>Desfazer</button>${this.undoRefusal ? `<small>${escapeHtml(this.undoRefusal)}</small>` : ''}`;
      host.querySelector('[data-curve-undo]')?.addEventListener('click', () => this.undoInterrupted());
    }

    rawAt(index) {
      const point = this.points().find(item => Number(item.index) === index);
      if (!point) return null;
      return finite(point.factorRaw) ?? Math.round(Number(point.factor) * 16384);
    }

    changedByInterrupted() {
      return (this.interrupted || []).filter(item => this.rawAt(item.index) !== item.currentRaw);
    }

    undoInterrupted() {
      if (this.reading || this.writing || this.backupTask || !this.points().length) return;
      const points = this.changedByInterrupted().map(item => ({ index: item.index, currentRaw: this.rawAt(item.index), targetRaw: item.currentRaw }));
      if (!points.length) return;
      const result = this.api.writeCurve(points, 'Desfazer gravação interrompida da Curva K');
      if (!result?.ok || !result?.started) { this.alert(result?.error || 'O Desfazer não começou. Nada foi gravado.'); return; }
      this.undoing = true;
      this.undoRefusal = '';
      this.writing = true;
      this.root?.classList.add('is-writing');
      globalThis.OmegasApp?.operationStatus?.update('curve', 'Curva · desfazendo', `${points.length} pontos · aguardando confirmação da central.`);
    }

    /**
     * Arrastar um nó da Curva K (como no original, que grava ao soltar): aqui soltar só PREPARA a prévia do ponto;
     * a escrita continua exigindo a revisão e a leitura de volta (invariante do dono). Durante o arrasto só o nó,
     * a linha tracejada e o valor mudam (um quadro por requestAnimationFrame); nada é relido nem redesenhado por inteiro.
     */
    bindDrag() {
      const host = document.getElementById('curveChart');
      if (!host || typeof host.addEventListener !== 'function') return;
      const raf = typeof requestAnimationFrame === 'function' ? requestAnimationFrame : callback => setTimeout(callback, 16);
      host.addEventListener('pointerdown', event => {
        // O nó visível (data-curve-dot) fica por cima da área de toque (data-curve-index): os dois iniciam o arrasto.
        const hit = event.target?.closest?.('[data-curve-index], [data-curve-dot]');
        if (!hit || !this.chartScale || event.button > 0 || this.writing) return;
        let index = Number(hit.dataset.curveIndex ?? hit.dataset.curveDot);
        // Em uma curva apertada os alvos se sobrepõem. A ordem do SVG
        // não pode decidir qual ponto o dedo selecionou.
        const svg = hit.ownerSVGElement;
        const matrix = svg?.getScreenCTM?.();
        const touch = svg?.createSVGPoint?.();
        if (touch && matrix?.a && matrix?.d) {
          touch.x = event.clientX;
          touch.y = event.clientY;
          const here = touch.matrixTransform(matrix.inverse());
          let closest = Infinity;
          for (const dot of svg.querySelectorAll('[data-curve-dot]')) {
            const distance = (dot.cx.baseVal.value - here.x) ** 2 + (dot.cy.baseVal.value - here.y) ** 2;
            if (distance < closest) {
              closest = distance;
              index = Number(dot.dataset.curveDot);
            }
          }
        }
        const point = this.points().find(item => Number(item.index) === index);
        if (!point) return;
        event.preventDefault();
        this.drag = null;
        this.selectPoint(index);
        const start = this.proposals.get(index)?.targetFactor ?? point.factor;
        this.drag = { index, pointerId: event.pointerId, start: Number(start), factor: Number(start), moved: false, frame: 0 };
        try { host.setPointerCapture?.(event.pointerId); } catch (_) { /* sem captura: o arrasto segue pelo host */ }
        host.classList?.add('dragging');
      });
      host.addEventListener('pointermove', event => {
        const drag = this.drag;
        if (!drag || event.pointerId !== drag.pointerId || !this.chartScale) return;
        const svg = host.querySelector('svg');
        const box = svg?.getBoundingClientRect?.();
        if (!box || !(box.height > 0)) return;
        const matrix = svg.getScreenCTM?.();
        const svgPoint = svg.createSVGPoint?.();
        // As margens geradas pelo preserveAspectRatio não fazem parte do gráfico.
        let yView = ((event.clientY - box.top) / box.height) * this.chartScale.height;
        if (svgPoint && matrix?.a && matrix?.d) {
          svgPoint.x = event.clientX;
          svgPoint.y = event.clientY;
          yView = svgPoint.matrixTransform(matrix.inverse()).y;
        }
        drag.factor = dragFactor(yView, this.chartScale);
        drag.moved = drag.moved || Math.abs(drag.factor - drag.start) >= 0.001;
        if (!drag.frame) drag.frame = raf(() => { drag.frame = 0; this.paintDrag(); });
      });
      const finish = event => {
        const drag = this.drag;
        if (!drag || (event && event.pointerId !== drag.pointerId)) return;
        this.drag = null;
        host.classList?.remove('dragging');
        try { host.releasePointerCapture?.(drag.pointerId); } catch (_) { /* já solto */ }
        if (!drag.moved) { this.renderChart(); return; }
        const input = document.getElementById('curveTargetFactor');
        if (input) input.value = factorText(drag.factor);
        this.prepareActivePoint();
      };
      host.addEventListener('pointerup', finish);
      host.addEventListener('pointercancel', event => {
        const drag = this.drag;
        if (!drag || event.pointerId !== drag.pointerId) return;
        this.drag = null;
        host.classList?.remove('dragging');
        this.renderChart();
      });
    }

    /** Move só o que muda durante o arrasto: nó, linha tracejada e o valor mostrado. */
    paintDrag() {
      const drag = this.drag;
      const scale = this.chartScale;
      const host = document.getElementById('curveChart');
      if (!drag || !scale || !host) return;
      const y = scale.yFor(drag.factor).toFixed(1);
      host.querySelectorAll(`[data-curve-index="${drag.index}"], [data-curve-dot="${drag.index}"]`).forEach(node => node.setAttribute('cy', y));
      const path = host.querySelector('.curve-line.proposal');
      if (path) {
        path.setAttribute('d', this.points().map((point, position) => {
          const value = Number(point.index) === drag.index ? drag.factor : (this.proposals.get(Number(point.index))?.targetFactor ?? point.factor);
          return `${position ? 'L' : 'M'} ${scale.xFor(position).toFixed(1)} ${scale.yFor(Number(value)).toFixed(1)}`;
        }).join(' '));
      }
      const input = document.getElementById('curveTargetFactor');
      if (input) input.value = factorText(drag.factor);
      text('curveTargetNormalized', `${fmt(drag.start, 4)} → ${fmt(drag.factor, 4)}`);
    }

    onEnter(context) {
      const suggestion = context && context.suggestion;
      if (suggestion) {
        this.pendingSuggestion = suggestion;
        this.renderSuggestionFocus(suggestion);
      }
      // Toda entrada na aba relê a Curva K da central (dono, 2026-10-11); o botão Reler central continua.
      if (!this.reading && !this.writing && !this.backupTask) this.startRead(true);
      if (this.data && suggestion) {
        this.focusSuggestion(suggestion);
        this.prepareSuggestion(suggestion, true);
      }
      if (!this.backupTask && !this.restoreContext) text('curveBackupStatus', '');
      this.refreshBackups();
    }

    refreshBackups() {
      const select = document.getElementById('curveBackupSelect');
      const restore = document.getElementById('curveBackupRestore');
      if (!select) return;
      const backups = this.api.curveBackups();
      const rows = Array.isArray(backups) ? backups : [];
      // "Backups (N)" compacto no rodapé (dono, 2026-10-11); a lista completa abre ao tocar.
      select.innerHTML = `<option value="">Backups (${rows.length})</option>` + rows.map(item => {
        const when = Number(item.createdAt) > 0 ? new Date(Number(item.createdAt)).toLocaleString('pt-BR') : 'data desconhecida';
        const kind = item.type === 'MANUAL_SNAPSHOT' ? 'salvo' : 'automático';
        return `<option value="${escapeHtml(item.fileName)}">${escapeHtml(item.label || 'Curva K')} · ${escapeHtml(when)} · ${kind}</option>`;
      }).join('');
      select.disabled = rows.length === 0;
      if (restore) {
        restore.disabled = true;
        restore.textContent = 'Restaurar backup';
      }
    }

    saveBackup() {
      if (this.reading || this.writing || this.backupTask) return;
      const result = this.api.startCurveBackup('Curva salva manualmente');
      if (!result?.ok || !result?.started) {
        this.alert(result?.error || 'Não foi possível salvar a Curva K.');
        return;
      }
      this.backupTask = 'save';
      text('curveBackupStatus', 'Salvando curva atual…');
    }

    /**
     * "Curva K toda em 1,0" em um toque (dono, 2026-10-11: sem dupla confirmação; proteção = cópia antes).
     * 1) guarda uma cópia da curva atual pelo mesmo caminho do botão "Guardar backup";
     * 2) só com a cópia confirmada (poll → startResetAfterBackup) o reset começa; cópia que falha não reseta.
     */
    resetCurve() {
      if (this.reading || this.writing || this.backupTask) return;
      const backup = this.api.startCurveBackup('Cópia antes de pôr a Curva K em 1,0');
      if (!backup?.ok || !backup?.started) {
        this.alert(`Não foi possível guardar a cópia da curva. A Curva K não foi mexida. ${backup?.error || ''}`.trim());
        return;
      }
      this.backupTask = 'reset-backup';
      this.resetBackupStartedAt = backup.startedAt ?? null;
      text('curveBackupStatus', 'Guardando cópia antes de pôr em 1,0…');
    }

    /** Segundo passo do reset: só roda depois da cópia confirmada (arquivo + hash) da curva atual. */
    startResetAfterBackup() {
      this.cancelRestorePreview('');
      this.proposals.clear();
      this.renderChart();
      this.renderProposalList();
      const result = this.api.resetCurve();
      if (!result?.ok || !result?.started) {
        this.alert(result?.error || 'Não foi possível pôr a Curva K em 1,0. A cópia ficou guardada.');
        return;
      }
      this.writing = true;
      this.root?.classList.add('is-writing');
      globalThis.OmegasApp?.operationStatus?.update('curve', 'Curva · gravando', 'Pondo a Curva K toda em 1,0 · aguardando confirmação da central.');
    }

    prepareRestore(fileName = String(document.getElementById('curveBackupSelect')?.value || '')) {
      if (this.reading || this.writing || this.backupTask) return;
      if (!fileName) return;
      const restore = document.getElementById('curveBackupRestore');
      if (restore) {
        restore.disabled = true;
        restore.textContent = 'Validando backup…';
      }
      this.restoreContext = null;
      this.proposals.clear();
      this.renderChart();
      this.renderProposalList();
      const result = this.api.prepareCurveRestore(fileName);
      if (!result?.ok || !result?.started) {
        const select = document.getElementById('curveBackupSelect');
        if (select) select.value = '';
        if (restore) {
          restore.disabled = true;
          restore.textContent = 'Restaurar backup';
        }
        this.alert(result?.error || 'Não foi possível preparar a restauração.');
        return;
      }
      this.backupTask = 'restore-preview';
      text('curveBackupStatus', 'Conferindo backup e curva atual…');
    }

    writeRestore() {
      if (this.reading || this.writing || this.backupTask) return;
      if (!this.restoreContext || !this.proposals.size) {
        this.alert('Escolha um backup e aguarde a prévia antes de restaurar.');
        return;
      }
      this.writePrepared();
    }

    cancelRestorePreview(message) {
      if (!this.restoreContext) return;
      this.restoreContext = null;
      const select = document.getElementById('curveBackupSelect');
      const restore = document.getElementById('curveBackupRestore');
      if (select) select.value = '';
      if (restore) {
        restore.disabled = true;
        restore.textContent = 'Restaurar backup';
      }
      if (message) text('curveBackupStatus', message);
    }

    settleReadFailure(message) {
      this.pendingSmoothSnapshot = null;
      this.reading = false;
      this.data = null;
      // Sem leitura confirmada não há base para propostas: tudo volta a "—".
      this.proposals.clear();
      this.cancelRestorePreview('');
      this.renderChart();
      this.renderProposalList();
      this.root?.classList.remove('is-reading');
      text('curveSourceStatus', 'Curva não confirmada');
      this.store.patch({ curve: { ...this.store.get().curve, state: 'failed', data: null, status: {} } });
      this.renderInterrupted();
      if (message) this.alert(message);
    }

    /**
     * Atualização automática (dono, 2026-10-13: "não tenho que clicar em Reler"): o app.js chama isto ao reconectar a central e
     * a cada 15 s na aba. Leitura silenciosa: sem faixa "Lendo…", só troca o gráfico se a central mudou. Não mexe enquanto o
     * dono edita (proposta preparada) ou grava.
     */
    autoSync(justConnected) {
      if (this.reading || this.writing || this.backupTask) return;
      if (this.data && this.proposals.size > 0 && !justConnected) return;
      this.startRead(true, !!this.data);
    }

    startRead(onEnter = false, silent = false) {
      if (this.reading || this.writing) return;
      const result = this.api.startCurveRead();
      if (!result?.ok || !result?.started) {
        // Releitura de entrada sem ECU não vira aviso a cada toque na aba; a curva mostrada é dita como a última lida.
        if (onEnter && this.data) { text('curveSourceStatus', 'Última leitura · Central sem resposta'); return; }
        // Sem curva na tela, o gráfico diz o que fazer (dono, 2026-10-11) em vez de "a leitura começa ao abrir".
        if (!this.data) { text('curveSourceStatus', 'Curva não lida'); this.renderChart(); }
        this.alert(result?.error || 'Não foi possível iniciar a leitura da Curva K.');
        return;
      }
      // A curva anterior fica na tela durante a leitura; ao chegar, só sobrevivem propostas feitas sobre o mesmo valor da central.
      this.reading = true;
      if (!this.data) {
        const host = document.getElementById('curveChart');
        if (host) host.innerHTML = '<div class="chart-empty">Lendo a Curva K da central…</div>';
      }
      if (!silent) {
        text('curveSourceStatus', 'Lendo 30 pontos diretamente da central');
        this.root?.classList.add('is-reading');
      }
      if (this.pendingSuggestion) this.renderSuggestionFocus(this.pendingSuggestion);
    }

    poll() {
      if (!this.reading && !this.writing && !this.backupTask) return;
      const operation = this.api.curveOperation();
      if (!operation) return;
      if (this.backupTask && !operation.busy) {
        const task = this.backupTask;
        this.backupTask = null;
        if (task === 'reset-backup') {
          // A cópia precisa ser esta (mesmo início), estar completa e ter arquivo + hash; senão a curva não é mexida.
          const startedAt = this.resetBackupStartedAt;
          this.resetBackupStartedAt = null;
          const sameOperation = startedAt == null || operation.startedAt == null || operation.startedAt === startedAt;
          const saved = operation.state === 'COMPLETED' && operation.ok === true && sameOperation &&
            Boolean(operation.fileName) && Boolean(operation.hash);
          this.refreshBackups();
          if (!saved) {
            text('curveBackupStatus', 'Cópia não guardada · Curva K não foi mexida');
            this.alert(`Não foi possível guardar a cópia da curva. A Curva K não foi mexida. ${operation.error || ''}`.trim());
            return;
          }
          text('curveBackupStatus', 'Cópia guardada · pondo a Curva K em 1,0');
          this.startResetAfterBackup();
          return;
        }
        if (operation.state !== 'COMPLETED' || !operation.ok) {
          this.restoreContext = null;
          const select = document.getElementById('curveBackupSelect');
          const restore = document.getElementById('curveBackupRestore');
          if (select) select.value = '';
          if (restore) {
            restore.disabled = true;
            restore.textContent = 'Restaurar backup';
          }
          text('curveBackupStatus', 'Backup indisponível');
          this.alert(operation.error || 'Operação de backup da Curva K falhou.');
          return;
        }
        if (task === 'save') {
          if (operation.curve && Array.isArray(operation.curve.points) && operation.curve.points.length === 30) {
            this.data = operation.curve;
            this.renderChart();
          }
          text('curveBackupStatus', (operation.publicPath || 'Download/Omegas') + ' · ' + String(operation.hash || '').slice(0, 8));
          this.refreshBackups();
          return;
        }
        if (task === 'restore-preview') {
          const points = Array.isArray(operation.points) ? operation.points : [];
          if (operation.currentCurve && Array.isArray(operation.currentCurve.points)) {
            this.data = operation.currentCurve;
            this.renderChart();
          }
          if (!points.length) {
            this.restoreContext = null;
            const restore = document.getElementById('curveBackupRestore');
            if (restore) {
              restore.disabled = true;
              restore.textContent = 'Já está igual';
            }
            text('curveBackupStatus', 'A central já está igual ao backup');
            this.alert('A Curva K atual já é idêntica ao backup escolhido.');
            return;
          }
          this.restoreContext = {
            fileName: operation.fileName,
            hash: operation.hash,
            createdAt: operation.createdAt,
            label: operation.label || 'Backup Curva K',
          };
          this.proposals.clear();
          points.forEach(item => this.proposals.set(Number(item.index), {
            index: Number(item.index),
            petrolMs: Number(item.petrolMs),
            currentRaw: Number(item.currentRaw),
            targetRaw: Number(item.targetRaw),
            currentFactor: Number(item.currentFactor),
            targetFactor: Number(item.targetFactor),
            deltaPercent: Number(item.deltaPercent),
          }));
          this.renderProposalList();
          const restore = document.getElementById('curveBackupRestore');
          if (restore) {
            restore.disabled = false;
            restore.textContent = `Restaurar ${points.length} ponto${points.length === 1 ? '' : 's'} na central`;
          }
          text('curveBackupStatus', 'Restauração pronta · confira o antes→depois e use o botão Restaurar');
          return;
        }
      }

      if (this.reading && !operation.busy) {
        if (operation.state !== 'COMPLETED' && !operation.demo) {
          this.settleReadFailure(operation.error || 'A leitura da Curva K não foi confirmada pela central.');
          return;
        }
        this.reading = false;
        this.root?.classList.remove('is-reading');
        if (!operation.ok || !Array.isArray(operation.points) || operation.points.length !== 30) {
          this.settleReadFailure(operation.error || 'A Curva K não retornou os 30 pontos válidos.');
          return;
        }
        const previous = this.data;
        this.data = operation;
        this.dropStaleProposals(operation.points, previous);
        text('curveSourceStatus', 'Central confirmada · 30 pontos');
        this.renderChart();
        this.renderProposalList();
        if (this.pendingSuggestion) {
          this.renderSuggestionFocus(this.pendingSuggestion);
          this.focusSuggestion(this.pendingSuggestion);
          this.prepareSuggestion(this.pendingSuggestion, true);
        } else {
          this.selectPoint(this.activeIndex ?? 0);
        }
        // Pendência guardada em arquivo (app fechado no meio): vem junto da leitura.
        this.curveChanged = operation.interrupted?.curveChanged === true;
        if (!this.interrupted && operation.interrupted?.points?.length) this.interrupted = this.attemptedPoints(operation.interrupted.points);
        this.renderInterrupted();
        this.store.patch({ curve: { ...this.store.get().curve, state: 'ready', data: operation, status: {} } });
        this.resumeSmoothing();
        return;
      }

      if (this.writing) {
        if (operation.busy) {
          const label = operation.writerMessage || operation.message || 'Curva · gravando';
          globalThis.OmegasApp?.operationStatus?.update('curve', label, `A central confirmou ${operation.confirmedCells || 0} de ${operation.totalCells || 30} pontos.`);
        }
        if (!operation.busy) {
          if (operation.state === 'BATCH_CONFIRMED' && this.root?.classList.contains('is-writing')) {
            this.root.classList.remove('is-writing', 'has-result');
            globalThis.OmegasApp?.operationStatus?.clear('curve');
            globalThis.OmegasApp?.writeVerify?.begin();
          }
          if (operation.verificationPending) return;
          this.writing = false;
          if (operation.state === 'BATCH_CONFIRMED' && (operation.readbackValid === true || (!this.restoreContext && operation.acked === true))) {
            this.data = null;
            this.proposals.clear();
            this.pendingSuggestion = null;
            if (this.restoreContext) text('curveBackupStatus', 'Backup restaurado e confirmado pela central');
            this.restoreContext = null;
            this.interrupted = null;
            this.undoing = false;
            this.renderSuggestionClear();
            this.refreshBackups();
            this.startRead();
          } else {
            this.root?.classList.remove('is-writing', 'has-result');
            globalThis.OmegasApp?.operationStatus?.fail('curve', operation.details?.partial && operation.details?.readbackKnown ? 'Curva · gravou só uma parte' : 'Curva · não confirmada',
              operation.error || operation.message || 'A central não confirmou toda a operação. Releia a curva ao reconectar.');
            // readbackKnown só vem quando algum quadro de escrita saiu. Desfazer que falha mantém o valor de antes original.
            const details = operation.details;
            if (!this.undoing && details?.readbackKnown !== undefined && Array.isArray(details.points)) {
              this.interrupted = this.attemptedPoints(details.points);
              this.undoRefusal = '';
            }
            if (this.undoing) this.undoRefusal = String(operation.error || operation.message || '');
            this.undoing = false;
            this.data = null;
            if (this.restoreContext) text('curveBackupStatus', 'Restauração não confirmada · releitura obrigatória');
            this.restoreContext = null;
            this.proposals.clear();
            this.renderProposalList();
            this.renderChart();
            if (this.interrupted) { this.renderInterrupted(); this.startRead(); }
          }
        }
      }
    }

    attemptedPoints(points) {
      return points.map(item => ({ index: Number(item.index), currentRaw: Number(item.currentRaw), targetRaw: Number(item.targetRaw) }));
    }

    renderSuggestionClear() {
      const host = document.getElementById('curveSuggestionFocus');
      if (host) { host.hidden = true; host.innerHTML = ''; }
    }

    /** Uma prévia pertence ao eixo, ao valor de origem e à conexão em que foi preparada. */
    dropStaleProposals(points, previous = null) {
      const fresh = new Map((Array.isArray(points) ? points : []).map(point => [Number(point.index), point]));
      const before = this.proposals.size;
      const newConnection = previous?.sessionId != null && previous.sessionId !== this.data?.sessionId;
      const oldPoints = Array.isArray(previous?.points) ? previous.points : [];
      const newAxis = oldPoints.length > 0 && oldPoints.some(point =>
        finite(point.petrolMs) !== finite(fresh.get(Number(point.index))?.petrolMs));
      for (const [index, preview] of this.proposals) {
        if (newConnection || newAxis || !this.matchesPreviewBase(fresh.get(index), preview)) this.proposals.delete(index);
      }
      if (this.proposals.size !== before) {
        if (this.restoreContext) {
          this.proposals.clear();
          this.cancelRestorePreview('A Curva K mudou na central · escolha o backup de novo');
        } else {
          this.pendingSuggestion = null;
          const suggestion = document.getElementById('curveSuggestionFocus');
          if (suggestion) suggestion.hidden = true;
          this.alert('A leitura mudou. Os pontos preparados sobre os valores anteriores foram descartados.');
        }
      }
    }

    matchesPreviewBase(point, preview) {
      if (!point || Number(point.index) !== Number(preview?.index)) return false;
      const factor = finite(point.factor);
      const raw = finite(point.factorRaw) ?? (factor === null ? null : Math.round(factor * 16384));
      const axis = finite(point.petrolMs);
      return raw !== null && raw === finite(preview.currentRaw) &&
        finite(preview.petrolMs) === axis;
    }

    points() { return Array.isArray(this.data?.points) ? this.data.points : []; }

    selectPoint(index) {
      const point = this.points().find(item => Number(item.index) === Number(index));
      if (!point) return;
      this.activeIndex = Number(point.index);
      const picker = document.getElementById('curvePointPicker');
      if (picker) picker.value = String(this.activeIndex);
      this.syncActiveEditor();
      this.renderChart();
    }

    syncActiveEditor() {
      const point = this.points().find(item => Number(item.index) === this.activeIndex);
      const preview = this.proposals.get(this.activeIndex);
      text('curveActivePoint', point ? `Ponto ${this.activeIndex + 1} · ${fmt(point.petrolMs, 2)} ms` : 'Selecione um ponto');
      text('curveCurrentFactor', fmt(point?.factor, 4));
      const input = document.getElementById('curveTargetFactor');
      if (input) input.value = factorText(preview?.targetFactor ?? point?.factor);
      text('curveTargetNormalized', preview ? `${fmt(preview.currentFactor, 4)} → ${fmt(preview.targetFactor, 4)}` : 'Nenhuma prévia neste ponto');
    }

    nudgeActive(delta) {
      if (this.activeIndex === null || !delta) return;
      const input = document.getElementById('curveTargetFactor');
      const current = parseFactor(input?.value) ?? finite(this.points().find(item => Number(item.index) === this.activeIndex)?.factor);
      if (current === null) return;
      if (input) input.value = factorText(Number(Math.max(DRAG_FACTOR_MIN, Math.min(DRAG_FACTOR_MAX, current + delta)).toFixed(4)));
      this.prepareActivePoint();
    }

    focusSuggestion(suggestion) {
      const changes = Array.isArray(suggestion?.curveChanges) ? suggestion.curveChanges : [];
      if (changes.length) {
        this.selectPoint(Number(changes[0].index));
        return this.points().find(item => Number(item.index) === Number(changes[0].index)) || null;
      }
      const point = this.resolveSuggestionPoint(suggestion);
      if (point) this.selectPoint(Number(point.index));
      return point;
    }

    resolveSuggestionPoint(suggestion) {
      if (!suggestion) return null;
      const explicitIndex = finite(suggestion.index);
      if (explicitIndex !== null) {
        const exact = this.points().find(item => Number(item.index) === Number(explicitIndex));
        if (exact) return exact;
      }
      const targetMs = finite(suggestion.petrolMs);
      if (targetMs === null || !this.points().length) return null;
      return this.points().slice().sort((a, b) =>
        Math.abs(Number(a.petrolMs) - targetMs) - Math.abs(Number(b.petrolMs) - targetMs)
      )[0] || null;
    }

    smoothingSnapshot(points) {
      return JSON.stringify(points.map(point => [point.index, point.petrolMs, point.factorRaw, point.factor]));
    }

    resumeSmoothing() {
      if (!this.pendingSmoothSnapshot) return;
      const snapshot = this.pendingSmoothSnapshot;
      this.pendingSmoothSnapshot = null;
      if (snapshot !== this.smoothingSnapshot(this.points())) {
        this.alert('A curva mudou na central. Confira os valores atualizados antes de suavizar.');
        return;
      }
      this.prepareSmoothing(false);
    }

    prepareSmoothing(allowRefresh = true) {
      if (this.reading) { this.alert('Aguarde a atualização da curva terminar.'); return; }
      if (this.writing || this.drag || this.backupTask) return;
      if (this.restoreContext || this.proposals.size) {
        this.alert('Confira ou limpe a prévia atual antes de suavizar.');
        return;
      }
      const points = this.points();
      if (points.length !== 30 || points.some((point, index) => Number(point.index) !== index)) {
        this.alert('Aguarde a leitura dos 30 pontos da Curva K.');
        return;
      }
      try {
        const result = ns.CurveSmoothing.smooth(points.map(point => point.factor));
        if (!result.changed.length) {
          this.alert('A curva já está suave. Nenhum ponto foi alterado.');
          return;
        }
        // Validar todos antes de aceitar qualquer um: mesma prévia nativa do arrasto.
        const previews = result.changed.map(change => this.api.previewCurvePoint(change.index, change.after));
        const failed = previews.find(preview => !preview?.ok);
        if (previews.some(preview => !preview?.ok)) {
          if (failed?.error === 'Leia a curva K factor nesta conexão') {
            if (allowRefresh) {
              this.pendingSmoothSnapshot = this.smoothingSnapshot(points);
              this.startRead(false, false);
              if (this.reading) {
                this.alert('Atualizando a curva confirmada pela central. Nada foi gravado.');
                return;
              }
              this.pendingSmoothSnapshot = null;
            }
            this.alert('A central não confirmou uma leitura nesta conexão. Nenhuma prévia foi preparada.');
          } else {
            this.alert(failed?.error || 'A central não disponibilizou a prévia. Nada foi gravado.');
          }
          return;
        }
        if (previews.some((preview, position) => !this.matchesPreviewBase(points[result.changed[position].index], preview))) {
          this.alert('A curva mudou desde a leitura exibida. Nenhuma prévia foi preparada.');
          return;
        }
        previews.forEach(preview => this.acceptPreview(preview, true));
        this.renderChart();
        this.renderProposalList();
        this.alert('Confira os pontos preparados; nada foi gravado. Para aplicar, toque em Gravar na central.');
      } catch (error) {
        this.alert(error.message || 'Não foi possível suavizar a curva.');
      }
    }

    prepareActivePoint() {
      if (this.activeIndex === null) return;
      if (this.restoreContext) {
        this.cancelRestorePreview('Prévia de restauração descartada por edição manual');
        this.proposals.clear();
      }
      const typed = document.getElementById('curveTargetFactor')?.value;
      const shown = this.proposals.get(this.activeIndex)?.targetFactor ?? this.points().find(item => Number(item.index) === this.activeIndex)?.factor;
      // Campo intocado mostra o valor arredondado: a prévia usa o valor inteiro, sem criar diferença de arredondamento.
      const requested = typed === factorText(shown) ? finite(shown) : parseFactor(typed);
      if (requested === null) { this.alert('Informe o fator K desejado.'); return; }
      const preview = this.api.previewCurvePoint(this.activeIndex, requested);
      if (!preview?.ok) { this.alert(preview?.error || 'Prévia da Curva K inválida.'); return; }
      const point = this.points().find(item => Number(item.index) === this.activeIndex);
      if (!this.matchesPreviewBase(point, preview)) {
        this.alert('A curva mudou desde a leitura exibida. Atualize a curva e tente novamente.');
        return;
      }
      this.acceptPreview(preview);
    }

    prepareSuggestion(suggestion = this.pendingSuggestion, silent = false) {
      if (!suggestion || !this.data) {
        if (!silent) this.alert('Aguarde a leitura da Curva K antes de preparar a sugestão.');
        return false;
      }
      const persistentChanges = Array.isArray(suggestion.curveChanges) ? suggestion.curveChanges : [];
      if (persistentChanges.length) {
        const points = this.points();
        const previews = [];
        const seen = new Set();
        for (const change of persistentChanges) {
          const index = change?.index;
          const requested = change?.after;
          const point = points.find(item => Number(item.index) === index);
          if (!Number.isInteger(index) || !Number.isFinite(requested) || !point || seen.has(index)) {
            this.alert('A sugestão contém um ponto inválido. Nenhum ponto foi preparado.');
            return false;
          }
          const preview = this.api.previewCurvePoint(index, requested);
          if (!preview?.ok) {
            this.alert((preview?.error || 'A central não disponibilizou a prévia.') + ' Nenhum ponto foi preparado.');
            return false;
          }
          if (!this.matchesPreviewBase(point, preview)) {
            this.alert('A curva mudou desde a leitura exibida. Nenhuma sugestão foi preparada.');
            return false;
          }
          seen.add(index);
          previews.push(preview);
        }
        if (this.restoreContext) {
          this.cancelRestorePreview('Prévia de restauração descartada por nova sugestão');
          this.proposals.clear();
        }
        for (const preview of previews) {
          preview.preparedFromSuggestion = true;
          preview.suggestionId = suggestion.id || '';
          this.acceptPreview(preview, true);
        }
        const changed = previews.some(preview => preview.changed === true);
        this.renderChart();
        this.renderProposalList();
        this.renderSuggestionFocus(suggestion, { changed });
        return changed;
      }

      if (!silent) this.alert('Esta sugestão ainda não tem um valor exato para gravar.');
      return false;
    }

    acceptPreview(preview, deferRender = false) {
      const index = Number(preview.index);
      if (!Number.isInteger(index)) {
        this.alert('Prévia da Curva K sem índice válido.');
        return;
      }
      if (!preview.changed) this.proposals.delete(index);
      else this.proposals.set(index, preview);
      const input = document.getElementById('curveTargetFactor');
      if (input && index === this.activeIndex && finite(preview.targetFactor) !== null) input.value = factorText(preview.targetFactor);
      if (index === this.activeIndex) text('curveTargetNormalized', preview.changed ? `${fmt(preview.currentFactor, 4)} → ${fmt(preview.targetFactor, 4)}` : 'Sem alteração');
      if (!deferRender) {
        this.renderChart();
        this.renderProposalList();
      }
    }

    renderChart() {
      const host = document.getElementById('curveChart');
      // Durante o arrasto ninguém redesenha o gráfico por baixo do dedo (a leitura periódica também passa aqui).
      if (this.drag) return;
      this.renderResetState();
      const points = this.points();
      const picker = document.getElementById('curvePointPicker');
      if (picker) {
        const options = '<option value="">Selecione um ponto</option>' + points.map(point =>
          `<option value="${Number(point.index)}">Ponto ${Number(point.index) + 1} de 30 · ${fmt(point.petrolMs, 2)} ms</option>`
        ).join('');
        if (options !== this.pickerOptions) {
          this.pickerOptions = options;
          picker.innerHTML = options;
        }
        const selected = points.some(point => Number(point.index) === this.activeIndex) ? String(this.activeIndex) : '';
        if (picker.value !== selected) picker.value = selected;
        picker.disabled = points.length === 0;
      }
      if (!host) return;
      if (!points.length) {
        host.innerHTML = '<div class="chart-empty">Curva não lida. Ligue a central: ela aparece sozinha.</div>';
        return;
      }
      // Em telas estreitas, ocupar altura de verdade sem esticar o traço ou os nós.
      const [width, height, padX, padY] = this.plotPortrait?.matches
        ? [360, 272, 20, 25]
        : this.plotCompact?.matches ? [565, 258, 30, 18] : [920, 350, 42, 34];
      const factors = points.map(item => finite(this.proposals.get(Number(item.index))?.targetFactor ?? item.factor) || 0);
      const min = Math.max(0.55, Math.min(...factors, ...points.map(item => finite(item.factor) || 0)) - 0.08);
      const max = Math.max(min + 0.2, Math.max(...factors, ...points.map(item => finite(item.factor) || 0)) + 0.08);
      const xFor = index => padX + (index / Math.max(1, points.length - 1)) * (width - padX * 2);
      const yFor = factor => height - padY - ((factor - min) / (max - min)) * (height - padY * 2);
      this.chartScale = { min, max, width, height, padX, padY, xFor, yFor };
      // Alvo de toque: 20 no celular (dedo), 15 com mouse; os nós ficam a ~28 px um do outro.
      let hitRadius = typeof matchMedia === 'function' && matchMedia('(pointer: coarse)').matches ? 20 : 15;
      // Tela baixa: o desenho encolhe; o alvo continua com 44 px na tela (o pointerdown escolhe a bolinha mais próxima).
      const shrink = Math.min(host.clientWidth / width, host.clientHeight / height);
      if (this.plotCompact?.matches && shrink > 0) hitRadius = Math.max(hitRadius, 22 / shrink);
      const actualPath = points.map((point, index) => `${index ? 'L' : 'M'} ${xFor(index).toFixed(1)} ${yFor(Number(point.factor)).toFixed(1)}`).join(' ');
      const proposalPath = points.map((point, index) => {
        const proposal = this.proposals.get(Number(point.index));
        const value = proposal ? proposal.targetFactor : point.factor;
        return `${index ? 'L' : 'M'} ${xFor(index).toFixed(1)} ${yFor(Number(value)).toFixed(1)}`;
      }).join(' ');
      host.innerHTML = `<svg class="curve-svg" viewBox="0 0 ${width} ${height}" role="img" aria-label="Curva K com 30 pontos editáveis"><path class="curve-line actual" d="${actualPath}"></path><path class="curve-line proposal" d="${proposalPath}"></path>${points.map((point, index) => {
        const selected = Number(point.index) === this.activeIndex;
        const proposed = this.proposals.has(Number(point.index));
        const y = yFor(proposed ? this.proposals.get(Number(point.index)).targetFactor : point.factor).toFixed(1);
        const x = xFor(index).toFixed(1);
        const label = index % 5 === 0 || index === points.length - 1 ? `<text class="curve-point-label" x="${x}" y="${height - 8}" text-anchor="middle">${fmt(point.petrolMs, 1)}</text>` : '';
        return `<circle class="curve-point-hit" data-curve-index="${point.index}" cx="${x}" cy="${y}" r="${hitRadius}" tabindex="0" role="button" aria-label="Ponto ${Number(point.index) + 1}, ${fmt(point.petrolMs, 2)} ms"></circle><circle class="curve-point ${selected ? 'active' : ''} ${proposed ? 'proposed' : ''}" data-curve-dot="${point.index}" cx="${x}" cy="${y}" r="${selected ? 9 : 7}"></circle>${label}`;
      }).join('')}</svg>`;
      host.querySelectorAll('[data-curve-index]').forEach(point => {
        const select = () => this.selectPoint(Number(point.dataset.curveIndex));
        point.addEventListener('click', select);
        point.addEventListener('keydown', event => { if (event.key === 'Enter' || event.key === ' ') { event.preventDefault(); select(); } });
      });
    }

    renderProposalList() {
      const host = document.getElementById('curveProposalList');
      if (!host) return;
      const items = [...this.proposals.values()].sort((a, b) => Number(a.index) - Number(b.index));
      // Sem sub-rolagem (dono, 2026-10-11): as primeiras linhas aqui; os demais podem ser revistos pelo seletor.
      const shown = items.slice(0, PROPOSAL_ROWS);
      const more = items.length - shown.length;
      host.innerHTML = items.length
        ? shown.map(item => {
          const before = fmt(item.currentFactor, 4);
          const after = fmt(item.targetFactor, 4);
          return `<div><span class="curve-proposal-point">Ponto ${Number(item.index) + 1}<small>${fmt(item.petrolMs, 2)} ms</small></span><b><span class="curve-proposal-sr">Antes: ${before}; depois: ${after}</span><span aria-hidden="true">${before} → ${after}</span></b><small>${item.deltaPercent > 0 ? '+' : ''}${fmt(item.deltaPercent, 1)}%</small></div>`;
        }).join('')
          + (more > 0 ? `<p class="proposal-more">+${more} ponto${more === 1 ? '' : 's'} · confira pelo seletor</p>` : '')
        : '<p>Escolha um ponto no seletor ou no gráfico e prepare a alteração.</p>';
      const review = document.getElementById('curveReviewButton');
      if (review) {
        if (this.restoreContext) {
          review.disabled = true;
          review.textContent = 'Toque em Restaurar, no rodapé';
        } else {
          review.disabled = items.length === 0;
          review.textContent = items.length
            ? `Gravar ${items.length} ponto${items.length === 1 ? '' : 's'} na central`
            : 'Gravar na central';
        }
      }
    }

    renderSuggestionFocus(suggestion, preparedPreview = null) {
      const host = document.getElementById('curveSuggestionFocus');
      if (!host || !suggestion) return;
      this.pendingSuggestion = suggestion;
      host.hidden = false;
      const persistentChanges = Array.isArray(suggestion.curveChanges) ? suggestion.curveChanges : [];
      const prepared = preparedPreview?.changed === true || persistentChanges.some(change => this.proposals.has(Number(change.index)));
      const label = persistentChanges.length
        ? `${persistentChanges.length} ponto${persistentChanges.length === 1 ? '' : 's'} da Curva K`
        : 'ainda sem valor exato para gravar';
      host.innerHTML = `<b>${prepared ? 'Sugestão preparada para revisão' : 'Sugestão global em revisão'}</b><span>${escapeHtml(label)}</span><small>${escapeHtml(suggestion.rationale || suggestion.reason || suggestion.explanation || '')}</small><button type="button" data-curve-prepare-suggestion ${this.data && persistentChanges.length ? '' : 'disabled'}>${prepared ? 'Preparar de novo' : 'Preparar sugestão'}</button><small>${prepared ? 'Confira o antes → depois; nada foi gravado.' : 'Preparar não grava na central.'}</small>`;
      host.querySelector('[data-curve-prepare-suggestion]')?.addEventListener('click', () => this.prepareSuggestion(suggestion));
    }

    writePrepared() {
      if (this.reading || this.writing) return;
      const points = [...this.proposals.values()].map(item => ({
        index: Number(item.index),
        currentRaw: Number(item.currentRaw),
        targetRaw: Number(item.targetRaw),
      }));
      if (!points.length) return;
      const restoring = this.restoreContext !== null;
      const reason = restoring
        ? `Restaurar backup Curva K ${this.restoreContext.fileName}`
        : 'Ajuste manual confirmado na UI clean-slate';
      const result = this.api.writeCurve(points, reason);
      if (!result?.ok || !result?.started) {
        if (restoring) {
          this.restoreContext = null;
          this.proposals.clear();
          this.renderProposalList();
          text('curveBackupStatus', 'Restauração não iniciada');
        }
        this.alert(result?.error || 'A escrita da Curva K não iniciou.');
        return;
      }
      this.writing = true;
      this.root?.classList.add('is-writing');
      globalThis.OmegasApp?.operationStatus?.update('curve', restoring ? 'Curva · restaurando backup' : 'Curva · gravando',
        `${points.length} pontos · aguardando confirmação da central.`);
    }

    alert(message) { this.store.patch({ alert: { level: 'warning', message: String(message || 'Operação indisponível') } }); }
  }

  ns.CurveScreen = CurveScreen;
  ns.CurveDrag = { dragFactor, FACTOR_MIN: DRAG_FACTOR_MIN, FACTOR_MAX: DRAG_FACTOR_MAX };
})(typeof window !== 'undefined' ? window : globalThis);