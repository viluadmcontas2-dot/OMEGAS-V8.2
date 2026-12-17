(function (ui) {
  'use strict';
  const fuels = { PETROL: 'Gasolina', GAS: 'GNV' };
  const fmt = n => Number(n.toFixed(3)).toLocaleString('pt-BR', { minimumFractionDigits: 2, maximumFractionDigits: 3 });
  const key = p => p.fuel + ':' + p.index;

  function mount(app, model) {
    const host = app.panel.querySelector('#coverageGuide');
    if (!host) return;
    const original = ui.AutoCalOriginal;
    const keys = Object.keys(fuels);
    host.innerHTML = '<div class="coverage">' + keys.map(fuel =>
      '<b>' + fuels[fuel] + '</b>' + [0,1,2,3].map(i =>
        '<button type="button" data-fuel="' + fuel + '" data-z="' + i + '">Z' + (i+1) + ' —</button>').join('')
    ).join('') + '</div><div class="hint"><strong></strong><span></span></div><button type="button" class="secondary review">Pontos e zonas</button>';
    const buttons = [...host.querySelectorAll('[data-z]')];
    const title = host.querySelector('strong');
    const hint = host.querySelector('.hint span');
    const dialog = document.createElement('dialog');
    dialog.id = 'pointReview';
    dialog.setAttribute('aria-label','Revisar pontos e zonas');
    document.body.appendChild(dialog);
    let focus = null, previous, epoch, chart;
    const write = (el, value) => { if (el.textContent !== value) el.textContent = value; };
    function context() {
      const p = app.projection || {};
      const e = p.liveAcquisitionEpoch || {};
      const live = model.livePoint(app.store.get().telemetry);
      const session = JSON.stringify([p.sessionId, e.usbSessionId, e.gasGeneration, e.petrolGeneration]);
      const valid = app.api?.available?.() && p.ok === true && app.store.get().status?.usbConnected === true &&
        app.store.get().route === 'autocal' && Number(p.sessionId) > 0 && Number(p.nativeStatus?.sessionId) === Number(p.sessionId) &&
        (e.usbSessionId == null || Number(e.usbSessionId) === Number(p.sessionId)) && !!p.nativeSnapshot?.available;
      const snapshot = valid ? p.nativeSnapshot : {};
      const human = valid ? model.humanState(snapshot, app.acquisitionState, p) : {};
      const flags = { GAS: human.gasZoneFlags, PETROL: human.petrolZoneFlags };
      const ranges = model.zoneSurface(snapshot, human);
      const fuel = model.liveFuelState(live?.fuel);
      const active = valid && fuel.active ? (fuel.kind === 'gas' ? 'GAS' : 'PETROL') : null;
      const zone = active && ranges.length ? model.currentZone(snapshot, live) : null;
      return { flags, ranges, live, active, zone, human, session, valid, snapshot, comparable: e.comparisonAllowed !== false };
    }
    function update() {
      const {flags,ranges,live,active,zone,human,session,valid} = context();
      if (epoch !== session || !valid) {
        focus = null;
        if (dialog.open && epoch !== session) dialog.close();
        epoch = session;
      }
      const missing = ranges.filter(z => flags[active]?.[z.zone - 1] === false);
      const distance = z => Math.max(z.lower - live.mapBar, live.mapBar - z.upper, 0);
      const nearest = missing.find(z=>z.zone===zone) || missing.sort((a,b) => distance(a)-distance(b))[0];
      const target = focus || (nearest && {fuel:active, i:nearest.zone-1});
      const band = ranges[target?.i];
      const total = keys.flatMap(f => flags[f] || []).filter(v=>v===false).length;
      const low = active && live.rpm !== null && live.rpm < app.minRpmLearn;
      const now = zone ? fuels[active] + ' · Z' + zone : 'AutoCal';
      let line = !valid ? 'Aguardando a central' : !flags.GAS || !flags.PETROL ? 'Cobertura parcial' :
        total ? (total === 1 ? 'Falta 1 zona' : 'Faltam ' + total + ' zonas') : 'Todas as zonas confirmadas';
      let detail = 'Toque em uma zona para ver a faixa de MAP.';
      if (target) {
        const flag = flags[target.fuel]?.[target.i];
        line = (flag == null ? 'Sem leitura' : flag ? 'Coletada' : 'Falta') + ' · ' + fuels[target.fuel] + ' Z' + (target.i+1);
        detail = band ? 'MAP ' + fmt(band.lower) + '–' + fmt(band.upper) + ' bar' : 'Aguardando limites de MAP';
        if (active === target.fuel && zone === target.i+1 && flag === false) detail += ' · aguarde confirmação';
        if (focus) detail += ' · toque de novo para soltar';
      } else if (active && flags[active]?.every(Boolean) && total) {
        detail = 'Falta coletar em ' + (active === 'GAS' ? 'gasolina' : 'GNV') + '. Qualquer ordem.';
      }
      if (!valid) detail = 'Sem confirmação de coleta';
      else if (human.enabled === 0) detail = 'Aprendizado pausado na central';
      else if (low) detail = (band ? detail + ' · ' : '') + 'Filtro abaixo de ' + app.minRpmLearn + ' rpm pode limpar pontos novos';
      else if (!active && !focus) detail = 'Aguardando combustível e telemetria válidos';
      const graph = app.panel.querySelector('.ao-main svg');
      if (target && !focus && !low && human.enabled === 1 && flags[target.fuel === 'GAS' ? 'PETROL' : 'GAS']?.[target.i] === true) {
        detail += target.fuel === 'GAS' ? ' · gasolina já coletada' : ' · GNV já coletado';
      }
      if (valid && active && flags[active] && !missing.length && !ranges.length && flags[active].includes(false)) detail = 'Aguardando limites de MAP';
      if (valid && !focus && target && total > 1) line += ' · ' + total + ' pendentes';
      const signature = JSON.stringify([now,line,detail,flags,active,zone,target]);
      if (previous === signature && graph === chart) return;
      previous = signature;
      chart = graph;
      write(title, now + '  ·  ' + line);
      write(hint, detail);
      for (const btn of buttons) {
        const f = btn.dataset.fuel, i = Number(btn.dataset.z), flag = flags[f]?.[i];
        btn.dataset.state = flag == null ? 'unknown' : flag ? 'ok' : 'missing';
        btn.classList.toggle('here', f === active && zone === i+1);
        btn.setAttribute('aria-pressed', String(focus?.fuel === f && focus.i === i));
        btn.setAttribute('aria-label', fuels[f] + ' zona ' + (i+1) + (flag == null ? ' sem leitura' : flag ? ' coletada' : ' pendente'));
        write(btn, 'Z' + (i+1) + (flag == null ? ' —' : flag ? ' ✓' : ' !'));
      }
      graph?.querySelectorAll('.ao-zone').forEach(rect => {
        const i = Number(rect.dataset.zone);
        rect.classList.toggle('pendingZone', !!band && target.i === i && flags[target.fuel]?.[i] === false);
        rect.classList.toggle('chosenZone', !!band && target.i === i);
      });
    }
    host.querySelector('.coverage').onclick = event => {
      const btn = event.target.closest('button[data-z]');
      if (!btn) return;
      const fuel = btn.dataset.fuel, i = Number(btn.dataset.z);
      focus = focus?.fuel === fuel && focus.i === i ? null : {fuel,i};
      update();
    };

    function points(snapshot) {
      return keys.flatMap(f => model.acquiredPoints(snapshot, f));
    }
    function review(initial = [], group) {
      const start = context();
      const list = points(start.snapshot);
      const selected = new Set(initial);
      if (group) {
        selected.clear();
        list.filter(p => p.fuel === group.fuel && p.zone === group.i+1).forEach(p => selected.add(key(p)));
      }
      dialog.innerHTML = '<header><h2>Pontos e zonas</h2><button class="secondary" data-close>Voltar</button></header>' +
        '<p>Marque pontos ou toque em Z1–Z4 para selecionar os pontos medidos da zona. A limpeza afeta só os marcados.</p>' +
        '<div class="groups"></div><p class="summary" role="status"></p>' +
        '<footer><button class="secondary" data-clear>Desmarcar tudo</button><button class="primary" data-next>Revisar limpeza</button></footer>';
      const summary = dialog.querySelector('.summary');
      const next = dialog.querySelector('[data-next]');
      const groups = dialog.querySelector('.groups');
      const cancel = dialog.querySelector('[data-clear]');
      let confirming = false;
      const chosen = () => list.filter(p=>selected.has(key(p)));
      function paint() {
        const count = chosen().length;
        next.disabled = !count || !start.valid || !start.comparable;
        summary.textContent = !start.comparable ? 'Aguarde a atualização das medições da central.' : !list.length ? 'Ainda não há pontos medidos para revisar.' :
          count ? chosen().map(p => p.fuelLabel + ' Z' + p.zone + ' · P' + p.point).join('  /  ') : 'Nenhum ponto marcado';
        groups.querySelectorAll('[data-point]').forEach(b=>b.setAttribute('aria-pressed',String(selected.has(b.dataset.point))));
        groups.querySelectorAll('[data-group]').forEach(b=>{
          const items = [...b.parentNode.querySelectorAll('[data-point]')];
          b.setAttribute('aria-pressed',String(!!items.length && items.every(i=>selected.has(i.dataset.point))));
        });
      }
      for (const f of keys) {
        const col = document.createElement('section');
        col.innerHTML = '<h3>' + fuels[f] + '</h3>';
        for (let i=0;i<4;i++) {
          const row = document.createElement('div');
          const items = list.filter(p=>p.fuel===f && p.zone===i+1);
          row.innerHTML = '<button data-group>Z' + (i+1) + '</button>';
          const toggle = row.firstChild;
          toggle.disabled = !items.length;
          toggle.onclick = () => {
            const all = items.every(p=>selected.has(key(p)));
            items.forEach(p=>all ? selected.delete(key(p)) : selected.add(key(p)));
            paint();
          };
          if (!items.length) row.append('Sem pontos');
          for (const p of items) {
            const b = document.createElement('button');
            b.dataset.point = key(p);
            b.innerHTML = 'P' + p.point + '<small>' + p.counter + '/' + (p.threshold || '—') + '</small>';
            b.title = fmt(p.mapBar) + ' bar · ' + fmt(p.petrolMs) + ' ms';
            b.onclick = () => {
              if (selected.has(key(p))) selected.delete(key(p)); else selected.add(key(p));
              paint();
              summary.textContent = p.fuelLabel + ' · P' + p.point + ' · ' + b.title + ' · ' + p.counter +
                ' medições · mínimo ' + (p.threshold || '—') + ' · ' + selected.size + ' marcados';
            };
            row.append(b);
          }
          col.append(row);
        }
        groups.append(col);
      }
      cancel.onclick = () => {
        if (!confirming) selected.clear();
        confirming = false;
        groups.hidden = false;
        cancel.textContent = 'Desmarcar tudo';
        next.textContent = 'Revisar limpeza';
        paint();
      };
      dialog.querySelector('[data-close]').onclick = () => dialog.close();
      next.onclick = () => {
        const targets = chosen();
        if (!targets.length) return;
        if (!confirming) {
          confirming = true;
          groups.hidden = true;
          paint();
          summary.prepend('A central vai apagar as medições destes pontos para reaprender. ');
          cancel.textContent = 'Editar seleção';
          next.textContent = 'Confirmar limpeza (' + targets.length + ')';
          cancel.focus();
          return;
        }
        app.refresh();
        if (!dialog.open) return;
        const current = context();
        const fresh = points(current.snapshot);
        if (!current.valid || !current.comparable || !current.live || current.session !== start.session || app.operationalPending ||
            app.clearer?.view().pending || targets.some(p=>!fresh.some(q=>key(p)===key(q) &&
              p.counter===q.counter && p.mapBar===q.mapBar && p.petrolMs===q.petrolMs))) {
          summary.textContent = 'Leitura alterada, indisponível ou central ocupada. Volte e revise os pontos novamente.';
          next.disabled = true;
          return;
        }
        next.disabled = true;
        dialog.close();
        app.reacquireTargets(targets.map(({fuel,index})=>({fuel,index})));
      };
      paint();
      dialog.showModal();
    }
    host.querySelector('.review').onclick = () => review([...app.selectedAcquiredPoints],focus);
    function confirmReset(action, button) {
      const start = context();
      const labels = {RESET_GAS:'Apagar todo o aprendizado de GNV', RESET_PETROL:'Apagar todo o aprendizado de gasolina',
        RESET_ALL:'Apagar o aprendizado dos dois combustíveis', RESET_K_FACTOR:'Definir a Curva K inteira em 1,0'};
      if (!labels[action]) return;
      dialog.innerHTML = '<h2>' + labels[action] + '?</h2><p>Esta ação altera a central. Para corrigir apenas uma região, volte e abra Pontos e zonas.</p><footer><button class="secondary">Cancelar</button><button class="danger-primary">Confirmar alteração</button></footer>';
      dialog.querySelector('.secondary').onclick = () => dialog.close();
      dialog.querySelector('.danger-primary').onclick = () => {
        dialog.close();
        const c = context();
        if (button.disabled || !c.valid || !c.comparable || c.session !== start.session || app.operationalPending || app.clearer?.view().pending) {
          app.store.patch({alert:{level:'warning',message:'Aguarde a leitura atual da central e revise a ação.'}});
          return;
        }
        app.prepare(action);
      };
      dialog.showModal();
    }
    return { update, review, confirmReset, reset() { focus = null; if (dialog.open) dialog.close(); } };
  }
  ui.CoverageGuide = { mount };
})(window.OmegasUi);
