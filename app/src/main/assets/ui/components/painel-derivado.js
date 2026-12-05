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

  function html(live) {
    const painel = live && live.painel;
    const itens = painel && Array.isArray(painel.itens) ? painel.itens : [];
    const catalogo = ns.CatalogoLeitura || [];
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
    const nomes = catalogo.slice(0, 40).map(g => `<li><b>${escapeHtml(g.nome)}</b> <span>${escapeHtml(g.addr)}</span></li>`).join('');
    const resto = catalogo.length > 40 ? `<p class="derivado-detalhe">E mais ${catalogo.length - 40} nomes. O valor fica ${TRACO} até a leitura.</p>` : '';
    return `<section class="painel-derivado" aria-label="Contas da viagem">
      <h4>Contas da viagem</h4>
      <p class="derivado-aviso">Só leitura. Desconhecido fica ${TRACO}.</p>
      <div class="derivado-grade">${linhas}</div>
      <details class="derivado-nomes"><summary>${catalogo.length || 182} leituras com nome</summary><ul>${nomes}</ul>${resto}</details>
    </section>`;
  }

  ns.PainelDerivado = { html };
})(typeof window !== 'undefined' ? window : globalThis);
