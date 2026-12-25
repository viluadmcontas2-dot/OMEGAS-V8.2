(function (root) {
  'use strict';
  const ns = root.OmegasUi = root.OmegasUi || {};
  const TRACO = '—';

  function escapeHtml(value) {
    return String(value ?? '').replace(/[&<>"]/g, char => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[char]));
  }

  function item(rotulo, valor, unidade, status, detalhe) {
    const v = valor === null || valor === undefined || valor === '' ? TRACO : String(valor);
    const st = status || 'ABERTO';
    return `<article class="derivado" data-status="${escapeHtml(st)}">
      <header><b>${escapeHtml(rotulo)}</b><i class="derivado-status">${escapeHtml(st === 'INDICIO' ? 'INDÍCIO' : st)}</i></header>
      <p class="derivado-valor"><strong>${escapeHtml(v)}</strong> <span>${escapeHtml(unidade || '')}</span></p>
      ${detalhe ? `<p class="derivado-detalhe">${escapeHtml(detalhe)}</p>` : ''}
    </article>`;
  }

  // Sem o argumento, usa o que a ponte já tem (advanced.js chama só com a telemetria). Nunca pede leitura.
  function lidos() {
    try { return JSON.parse(root.OmegasAutoCal.getAdvancedParams()).params || {}; } catch (_) { return {}; }
  }

  // A tela se redesenha sozinha: lembra se a pessoa abriu a seção para não fechar na cara dela.
  let aberta = false;
  root.document?.addEventListener('toggle', ev => {
    if (ev.target.classList?.contains('derivado-nomes')) aberta = ev.target.open;
  }, true);

  function informa(params) {
    const nomes = Object.keys(params);
    if (!nomes.length) return '';
    const linhas = nomes.map(nome => {
      const p = params[nome];
      const valor = p && p.state === 'OK' && Array.isArray(p.values) && p.values.length ? p.values.join(', ') : TRACO;
      return `<li><b>${escapeHtml(nome)}</b> <span>${escapeHtml(valor)}</span></li>`;
    }).join('');
    return `<details class="derivado-nomes"${aberta ? ' open' : ''}><summary>Tudo que a central informa</summary><ul>${linhas}</ul></details>`;
  }

  function html(live, params) {
    const painel = live && live.painel;
    const itens = painel && Array.isArray(painel.itens) ? painel.itens : [];
    const linhas = itens.length
      ? itens.map(it => item(it.rotulo, it.valor, it.unidade, it.status, it.detalhe)).join('')
      : [
          item('Temperatura do gás', TRACO, '°C', 'INDICIO', 'Tabela da central. Cru menos 20 não é usado.'),
          item('Temperatura do redutor', TRACO, '°C', 'ABERTO', 'Tabela como principal. 109 menos o cru fica como alternativa.'),
          item('Gás no cilindro', TRACO, 'm³', 'INDICIO', 'Faixa por unidade. No fim da escala, aviso de reserva.'),
          item('Injeção', TRACO, '', 'INDICIO', 'Estado, não um número.'),
          item('Sugestão de ajuste', TRACO, '', 'ABERTO', 'Só aparece na tela. Nada é gravado.'),
          item('Leitura 0x0164', TRACO, '', 'ABERTO', 'A central recusa esta leitura.'),
        ].join('');
    return `<section class="painel-derivado" aria-label="Contas da viagem">
      <h4>Contas da viagem</h4>
      <p class="derivado-aviso">Só leitura. Desconhecido fica ${TRACO}.</p>
      <div class="derivado-grade">${linhas}</div>
      ${informa(params || lidos())}
    </section>`;
  }

  ns.PainelDerivado = { html };
})(typeof window !== 'undefined' ? window : globalThis);
