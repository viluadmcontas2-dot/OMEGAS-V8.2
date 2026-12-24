(function (root) {
  'use strict';
  const ns = root.OmegasUi = root.OmegasUi || {};

  // Os 5 números do anti-apagão (ANTI_STALLO, SerialCode 307 = 0x0133, 5 × u16), editáveis pelo dono (2026-10-18).
  // Espelha o Kotlin (AntiStalloParamsCore): mesma faixa, mesmo quadro. Marcas: OBS-COD = faixa MÁXIMA e valor de fábrica do DFM do
  // ProgBase (TFormConfig.EditAntiStallo0..4, TSTREAMDATI.ANTI_STALLO); DERIVADO = piso 0 (u16 sem sinal; o DFM não traz MinValue);
  // INFERIDO (forte) = qual edit é qual posição (DataIndex 0..4). Quadros do ORIGINAL (docs/progbase/protocolo/anti-apagao-quadros-original.md):
  // leitura `29 33 01 5D` e UM `14 33 01 <índice> <u16 LE> <soma>` por campo ALTERADO, em ordem 0..4, cada um com ACK; depois a leitura de volta.
  // Sem relógio: esperar a central = esperar a resposta (gancho de dados da ponte).
  const ADDRESS = 307;
  // Textos para quem nunca mexeu: o que o número faz, para que lado mexer em cada sintoma e o passo dos botões − / +.
  // 2026-12-14 (dono): nenhum campo pode dizer que o efeito é desconhecido. Os 5 textos saem dos rótulos do ORIGINAL (i18n 963-970) e dos logs do carro.
  // Rótulos do ORIGINAL e hipóteses de unidades (i18n 963-970): "Max RPM to enable un-stalling" (rpm), "Delta RPM to enable" (rpm/ciclo),
  // "Delay to exit gas mode" (ms), "Hysteresis for enabling threshold" (rpm/ciclo), "Delta RPM to disenable" (rpm/ciclo).
  // Evidência de uso (OBS-FIO, log novo): com a função ligada a rotação pós-corte nunca caiu de 600 rpm (desligada: 26 vezes, mín. 447).
  // Copy em 3 linhas (dono, 2026-10-20): `what` = o que é; `effect` = efeito de aumentar/diminuir SÓ quando a evidência sustenta
  // (null = "não comprovado": docs/progbase/protocolo/anti-apagao-quadros-original.md §4 diz efeito DESCONHECIDO nos 4 extras); a faixa sai de range().
  // Rotação máxima: rótulo do original "Max RPM to enable" (OBS-COD) + logs (docs/progbase/bins/limiares-em-movimento.md: subir de 1600 a
  // 1800 vê 20 de 20 apagões em vez de 19, e passa de 187 a 222 acionamentos à toa por hora).
  const SLOTS = [
    { index: 0, tab: 'Rotação máx.', short: 'Só age com o motor abaixo destes giros.', what: 'Só age com o motor abaixo destes giros.',
      effect: 'Se aumentar: protege em mais quedas, mas age mais vezes à toa. Se diminuir: age menos e pode deixar apagar.',
      hintUp: 'Ainda apaga? Aumente.', hintDown: 'Age à toa? Diminua.', label: 'Rotação máxima para agir', unit: 'rpm', min: 0, max: 6000, factory: 1600, step: 50,
      help: 'O anti-apagão só age com o motor ABAIXO destes giros (parando, marcha lenta, manobra). Acima disso, acelerando normal, ele não interfere. Nos seus logs, 1.800 pegaria todos os 20 apagões em movimento; 1.600 pega 19.',
      tipUp: 'Ainda apaga ao pisar na embreagem? Aumente de 50 em 50 e teste. Ele vai agir mais vezes.',
      tipDown: 'Segura a gasolina sem precisar? Diminua de 50 em 50. Ele vai agir menos.' },
    { index: 1, tab: 'Queda p/ agir', short: 'Quão rápido a rotação tem que despencar para ele agir.', what: 'Quão rápido a rotação tem que despencar para ele agir (rpm por ciclo = a cada 2 voltas do motor).',
      effect: 'Se aumentar: só age em quedas bruscas (age menos). Se diminuir: age também em quedas suaves (age mais, pega antes).',
      hintUp: 'Age à toa em reduções normais? Aumente.', hintDown: 'Quase apaga e ele não entra? Diminua.', label: 'Queda de rotação para agir', unit: 'rpm/ciclo', min: 0, max: 1000, factory: 100, step: 5,
      help: 'Rótulo do software original Landi: "Delta RPM to enable" (rpm/ciclo). A cada ciclo do motor (2 voltas) a central mede quanto a rotação caiu. Se caiu MAIS que este número, e o motor está abaixo da Rotação máxima, ela joga gasolina para segurar. Fábrica: 100.',
      tipUp: 'Ele entra em reduções normais e gasta gasolina à toa? Aumente de 5 em 5.',
      tipDown: 'O carro quase morre na saída e ele não entra? Diminua de 5 em 5: ele passa a pegar quedas mais suaves.' },
    { index: 2, tab: 'Tempo na gasolina', short: 'Quanto tempo fica na gasolina quando age.', what: 'Quanto tempo o motor fica na gasolina cada vez que a proteção age (milissegundos: 1.500 = 1,5 s).',
      effect: 'Se aumentar: segura mais tempo na gasolina (mais proteção, mais gasolina gasta). Se diminuir: volta ao gás mais cedo (pode quase apagar de novo).',
      hintUp: 'Volta ao gás e quase apaga logo depois? Aumente.', hintDown: 'Fica na gasolina tempo demais? Diminua.', label: 'Tempo fora do gás', unit: 'ms', min: 0, max: 10000, factory: 1500, step: 100,
      help: 'Rótulo do original Landi: "Delay to exit gas mode" (ms). Nos logs do seu carro, cada ação do anti-apagão zera o gás por cerca de 1,2 a 1,5 s, o que bate com este número. Fábrica: 1.500 ms.',
      tipUp: 'Depois que ele age, o carro volta ao gás e falha de novo? Aumente de 100 em 100.',
      tipDown: 'Ele segura a gasolina tempo demais depois de já ter estabilizado? Diminua de 100 em 100.' },
    { index: 3, tab: 'Folga', short: 'Margem para não ficar liga-desliga.', what: 'Margem perto do limite para ele não ficar liga-desliga (rpm por ciclo).',
      effect: 'Se aumentar: liga e desliga menos vezes seguidas (mais estável). Se diminuir: reage a cada pequena variação (mais nervoso).',
      hintUp: 'Fica trocando gás/gasolina várias vezes seguidas? Aumente.', hintDown: 'Demora a reagir perto do limite? Diminua.', label: 'Folga (histerese)', unit: 'rpm/ciclo', min: 0, max: 1000, factory: 2, step: 1,
      help: 'Rótulo do original Landi: "Hysteresis for enabling threshold" (rpm/ciclo). Histerese = uma folga entre o ponto de ligar e o de desligar, para a proteção não ficar oscilando. Fábrica: 2. Raramente precisa mexer.',
      tipUp: 'Ele entra e sai várias vezes em sequência na mesma parada? Aumente de 1 em 1.',
      tipDown: 'Normalmente fica na fábrica (2).' },
    { index: 4, tab: 'Queda p/ sair', short: 'Quando a queda fica mais lenta que isto, ele para de agir.', what: 'Quando a rotação para de cair (queda menor que este número por ciclo), a proteção pode encerrar.',
      effect: 'Se aumentar: encerra mais cedo, ainda com a rotação caindo um pouco. Se diminuir: só encerra quando a rotação estiver bem firme.',
      hintUp: 'Fica na gasolina mesmo com o motor já firme? Aumente.', hintDown: 'Sai cedo e o motor volta a cair? Diminua.', label: 'Queda para parar de agir', unit: 'rpm/ciclo', min: 0, max: 1000, factory: 20, step: 5,
      help: 'Rótulo do original Landi: "Delta RPM to disenable" (rpm/ciclo). Enquanto a rotação ainda cai mais que este número por ciclo, a proteção continua; quando a queda fica menor (motor firmando), ela pode sair. Fábrica: 20.',
      tipUp: 'Ele demora a sair mesmo com o motor estável? Aumente de 5 em 5.',
      tipDown: 'Ele sai, o motor volta a cair e quase apaga? Diminua de 5 em 5.' },
  ];
  // Só o que tem efeito provado é mostrado (dono, 2026-10-20). Os 5 números continuam sendo lidos e gravados juntos (SLOTS).
  // 2026-11-29 (dono): os 5 números aparecem; os 4 sem efeito provado ficam marcados como experimentais nos textos.
  const FIELDS = SLOTS;
  const COUNT = SLOTS.length;
  const FACTORY = SLOTS.map(f => f.factory);
  // <SUGESTAO:INICIO> gerado de docs/progbase/bins/sugestao-antiapagao-carro-do-dono.json (tools/sessoes/gerar_sugestao_js.py); um teste confere os dois.
  const SUGESTAO = {"valores": [1600, 100, 1500, 2, 20], "ligadoPior": 680, "desligadoPior": 447, "marcha": 870, "maiorInicioQueda": 1967, "faixaMax": 2000, "gasLigadoPct": 0.8, "gasDesligadoPct": 5.4, "ativMin": 165.1, "ativMax": 198.8, "quase1200": 25, "quase1600": 15, "quase2000": 6, "tabela": [{"m": 1200, "porHora": 170.2, "quase": 25}, {"m": 1400, "porHora": 198.8, "quase": 20}, {"m": 1600, "porHora": 192.3, "quase": 15}, {"m": 1800, "porHora": 179.4, "quase": 11}, {"m": 2000, "porHora": 165.1, "quase": 6}], "horas": 12.3, "gasLigado": {"leituras": 14258, "fora": 118}};
  // <SUGESTAO:FIM>
  const DASH = '—';

  function isU16(v) { return typeof v === 'number' && Number.isInteger(v) && v >= 0 && v <= 0xFFFF; }
  function valuesOf(entry) {
    return entry && entry.state === 'OK' && Array.isArray(entry.values) && entry.values.length === COUNT && entry.values.every(isU16)
      ? entry.values.slice() : null;
  }
  function num(v) { return v === null || v === undefined || Number.isNaN(v) ? DASH : String(v).replace(/\B(?=(\d{3})+(?!\d))/g, '.'); }
  function hexBytes(bytes) { return bytes.map(b => b.toString(16).toUpperCase().padStart(2, '0')).join(' '); }
  function range(field) { return `De ${num(field.min)} a ${num(field.max)}`; }

  /** Texto digitado → inteiro. Aceita "1600" e "1.600"; recusa vazio, decimal, letra e sinal. */
  function parseInput(text) {
    const raw = String(text === null || text === undefined ? '' : text).trim().replace(/\s+/g, '');
    if (raw === '') return { ok: false, error: 'Digite um número.' };
    if (/^\d{1,3}(\.\d{3})+$/.test(raw)) return { ok: true, value: Number(raw.replace(/\./g, '')) };
    if (!/^\d+$/.test(raw)) return { ok: false, error: 'Digite só números inteiros, sem vírgula.' };
    return { ok: true, value: Number(raw) };
  }

  /** `changes` = { índice: valor }. Nunca aceita fora da faixa. */
  function validate(changes) {
    const keys = Object.keys(changes || {});
    if (!keys.length) return { ok: false, error: 'Nenhum número foi informado.' };
    for (const key of keys) {
      const field = /^\d+$/.test(key) ? SLOTS[Number(key)] : null;
      if (!field) return { ok: false, error: 'Esse campo não existe.' };
      const value = changes[key];
      if (typeof value !== 'number' || !Number.isInteger(value)) return { ok: false, error: 'O valor tem que ser um número inteiro.' };
      if (value < field.min || value > field.max) return { ok: false, error: `${field.label}: use um valor ${range(field).toLowerCase()}.` };
    }
    return { ok: true };
  }

  /** Um campo: `14 33 01 <índice> <lo> <hi> <soma>` (espelha AutoCalProtocol.writeIndexedU16 do Kotlin). */
  function frameFor(index, value) {
    if (!(Number.isInteger(index) && index >= 0 && index < COUNT) || !isU16(value)) throw new Error('quadro inválido');
    const body = [0x14, ADDRESS & 0xFF, (ADDRESS >>> 8) & 0xFF, index, value & 0xFF, (value >>> 8) & 0xFF];
    return [...body, body.reduce((a, b) => a + b, 0) & 0xFF];
  }

  /** Lê-modifica-escreve: só os campos de `changes` mudam; o resto é o valor lido. */
  function plan(before, changes) {
    if (!Array.isArray(before) || before.length !== COUNT || !before.every(isU16)) return { ok: false, error: 'Valores atuais desconhecidos: espere a leitura da central.' };
    const check = validate(changes);
    if (!check.ok) return check;
    const after = before.slice();
    for (const key of Object.keys(changes)) after[Number(key)] = changes[key];
    const changed = after.map((v, i) => (v !== before[i] ? i : -1)).filter(i => i >= 0);
    // Só os campos alterados saem, um quadro cada; `frameHex` = os quadros unidos por " · " (igual ao status do Kotlin).
    const frames = changed.map(i => frameFor(i, after[i]));
    return { ok: true, before: before.slice(), after, changed, noop: changed.length === 0, frames, frameHex: frames.map(hexBytes).join(' · ') };
  }
  function verifyReadback(p, values) {
    if (!p || !p.ok) return { ok: false, message: 'Sem plano.' };
    if (!Array.isArray(values) || values.length !== COUNT || !values.every(isU16)) return { ok: false, message: 'A leitura de volta não veio completa.' };
    const ok = values.every((v, i) => v === p.after[i]);
    return { ok, message: ok ? 'ok' : `esperado ${p.after.join(' ')}, veio ${values.join(' ')}` };
  }
  /** O que mudar para ficar igual à sugestão para o carro do dono (vazio = já está igual). */
  function suggestionChanges(current, analysis) {
    // Observação sem prova causal não autoriza voltar aos valores fixos do corpus.
    // O núcleo nativo ainda não recomenda números; desconhecido permanece sem ação.
    return {};
  }
  function factoryChanges(current) {
    const out = {};
    SLOTS.forEach(f => { if (!current || current[f.index] !== f.factory) out[f.index] = f.factory; });
    return out;
  }
  /** "1.500 ms" → "1,5 s" (só o campo de tempo). */
  function secondsText(ms) {
    if (!isU16(ms)) return DASH;
    return `${(ms / 1000).toLocaleString('pt-BR', { maximumFractionDigits: 2 })} s`;
  }
  /** Fora de ±50% do valor de fábrica (INFERIDO, conservador): só avisa, a faixa dura é a do DFM. */
  function farFromFactory(index, value) {
    const f = SLOTS[index];
    if (!f || !isU16(value)) return false;
    return Math.abs(value - f.factory) > f.factory * 0.5;
  }

  const TEXT = {
    CONFIRMED: 'Pronto. A central aceitou e os números conferem.',
    NOT_ACKED: 'A central não aceitou. Os números continuam como estavam. Tente de novo.',
    UNSURE: 'Não consegui conferir se gravou. Espere a leitura voltar e olhe os valores.',
    CHANGED: 'Os números mudaram na central. Nada foi gravado. Toque em Gravar para conferir de novo.',
    NO_LINK: 'Não consegui falar com a central. Nada foi gravado. Confira o cabo e tente de novo.',
    USB_DROP: 'O cabo soltou durante a gravação. Não consegui conferir se gravou. Reconecte e olhe os valores.',
    SAME: 'Esses números já estão assim na central. Nada a gravar.',
    PREVIEW_MISMATCH: 'A conferência do app não bate com a da central. Nada foi gravado.',
  };
  /** Parte dos quadros teve ACK e um seguinte não (PARTIAL): diz quanto foi e o que fazer. */
  /** Recusa da ponte antes de qualquer envio: o texto cru do nativo ("USB desconectado") vira frase de leigo com o que fazer. */
  const refusal = error => (!error || /\bUSB\b/i.test(error) ? TEXT.NO_LINK : error);
  const partialText = (done, total) => `Gravei só uma parte (${done} de ${total}). Toque em Desfazer para voltar ao que era antes.`;

  function parse(text) { try { return typeof text === 'string' ? JSON.parse(text) : (text || {}); } catch (_) { return {}; } }

  /**
   * Fluxo de toque dos 5 números: UM toque = a ordem → o nativo lê, manda um quadro por campo (cada um com ACK), relê → Desfazer.
   * Desfechos: feito (conferido), parcial (Desfazer volta o que já foi), incerto (nem "gravado" nem "não gravado") ou erro.
   * Gravar, Restaurar fábrica e Desfazer usam o MESMO caminho (`request`).
   */
  function createValuesFlow({ bridge, addHook, onChange }) {
    const NAMES = ['prepareAntiStalloValues', 'confirmAntiStalloValues', 'cancelAntiStalloValues', 'getAntiStalloValuesStatus'];
    const has = n => typeof bridge[n] === 'function';
    const haveBridge = () => !!bridge && has('getAntiStalloValuesStatus') && (has('applyAntiStalloValues') || NAMES.every(has));
    const s = { phase: 'idle', kind: null, changes: null, plan: null, token: null, message: '', level: '', undo: null, release: null, uncertain: false };
    const changed = () => { if (typeof onChange === 'function') onChange(); };
    const unhook = () => { if (s.release) { s.release(); s.release = null; } };
    const hook = () => { if (!s.release && typeof addHook === 'function') s.release = addHook('fast', poll); };
    const set = (phase, message, level) => { s.phase = phase; if (message !== undefined) s.message = message; if (level !== undefined) s.level = level; changed(); };
    const fail = (message, uncertain) => { unhook(); s.plan = null; s.token = null; s.uncertain = uncertain === true; set('error', message, 'warning'); };

    function request(kind, changes) {
      const check = validate(changes);
      if (!check.ok) { set('error', check.error, 'warning'); return false; }
      // Caminho normal: UMA chamada nativa (ler -> gravar -> reler numa só etapa); o resultado chega no status.
      if (typeof bridge.applyAntiStalloValues === 'function') {
        const sent = parse(bridge.applyAntiStalloValues(JSON.stringify(changes)));
        if (sent.ok === false) { fail(refusal(sent.error)); return false; }
        s.kind = kind; s.changes = changes; s.message = ''; s.uncertain = false; s.plan = null; s.token = null;
        set('writing', '', '');
        hook();
        return true;
      }
      const reply = parse(bridge.prepareAntiStalloValues(JSON.stringify(changes)));
      if (reply.ok === false) { fail(refusal(reply.error)); return false; }
      s.kind = kind; s.changes = changes; s.message = ''; s.uncertain = false;
      set('preparing', '', '');
      hook();
      return true;
    }
    function confirm() {
      const reply = parse(bridge.confirmAntiStalloValues(s.token));
      if (reply.ok === false) { fail(refusal(reply.error)); return; }
      set('writing', '', '');
      hook();
    }
    function onReady(status) {
      const mine = plan(status.before, s.changes);
      if (!mine.ok || mine.frameHex !== status.frameHex || !Array.isArray(status.after) || mine.after.some((v, i) => v !== status.after[i])) {
        bridge.cancelAntiStalloValues();
        fail(TEXT.PREVIEW_MISMATCH);
        return;
      }
      unhook();
      if (mine.noop) { bridge.cancelAntiStalloValues(); s.plan = null; set('idle', TEXT.SAME, 'info'); return; }
      // Sem atrito (dono): o toque em Gravar já é a ordem; o plano acima foi conferido contra o quadro calculado aqui.
      s.plan = mine; s.token = status.token;
      confirm();
    }
    function onDone(status) {
      unhook();
      // Na chamada única não houve prévia no JS: o plano vem do que a central leu (before) mais o pedido do toque.
      const mine = s.plan || plan(status.before, s.changes);
      if (status.outcome === 'NOTHING_TO_DO') { s.plan = null; s.token = null; set('idle', TEXT.SAME, 'info'); return; }
      // O Desfazer segue o nativo: ele só o oferece quando sabe o que havia antes (CONFIRMED/PARTIAL) e o retira sobre valor incerto.
      if (status.undo && typeof status.undo === 'object') s.undo = status.undo.available && Array.isArray(status.undo.values) ? { values: status.undo.values.slice() } : null;
      if (status.outcome === 'PARTIAL') {
        s.plan = null; s.token = null; s.uncertain = false;
        const total = Array.isArray(status.changed) ? status.changed.length : (mine.ok ? mine.changed.length : 0);
        const done = Array.isArray(status.written) ? status.written.length : 0;
        set('partial', partialText(done, total), 'warning');
        return;
      }
      if (status.outcome === 'CONFIRMED' || status.outcome === 'READBACK_DIVERGED') {
        const check = verifyReadback(mine, status.readback);
        if (status.outcome === 'CONFIRMED' && check.ok) {
          s.undo = status.undo && status.undo.available && Array.isArray(status.undo.values) ? { values: status.undo.values.slice() } : null;
          s.plan = null; s.token = null;
          set('done', TEXT.CONFIRMED, 'ok');
          return;
        }
        fail(TEXT.UNSURE, true);
        return;
      }
      if (status.outcome === 'READBACK_FAILED' || status.valueChanged === true) { fail(TEXT.UNSURE, true); return; }
      if (status.outcome === 'CHANGED_MEANWHILE') { fail(TEXT.CHANGED); return; }
      if (status.outcome === 'NOT_ACKED') { fail(TEXT.NOT_ACKED); return; }
      fail(TEXT.NO_LINK);
    }
    function poll() {
      let status;
      try { status = parse(bridge.getAntiStalloValuesStatus()); }
      catch (_) { if (s.phase === 'writing') fail(TEXT.UNSURE, true); else if (s.phase === 'preparing') fail(TEXT.NO_LINK); return; }
      if (s.phase === 'preparing') {
        if (status.state === 'READY') onReady(status);
        else if (status.state === 'ERROR' || (status.state === 'DONE' && status.outcome)) fail(TEXT.NO_LINK);
      } else if (s.phase === 'writing') {
        if (status.state === 'DONE') onDone(status);
        else if (status.state === 'ERROR' || status.state === 'IDLE' || status.ok === false) fail(TEXT.UNSURE, true);
      }
    }
    function cancel() {
      if (s.phase !== 'preparing' && s.phase !== 'preview') return;
      unhook();
      bridge.cancelAntiStalloValues();
      s.plan = null; s.token = null;
      set('idle', '', '');
    }

    return {
      view() {
        return { phase: s.phase, kind: s.kind, message: s.message, level: s.level, uncertain: s.uncertain, plan: s.plan,
          undo: s.undo ? { available: true, values: s.undo.values.slice() } : { available: false } };
      },
      canAsk(usbConnected) { return haveBridge() && usbConnected === true && s.phase !== 'preparing' && s.phase !== 'writing'; },
      /** 1º toque de Gravar / Restaurar fábrica / Desfazer. */
      ask(kind, changes, usbConnected) {
        if (!haveBridge() || usbConnected !== true || s.phase === 'preparing' || s.phase === 'writing') return false;
        if (s.phase === 'preview') cancel();
        return request(kind, changes);
      },
      /** 2º toque. */
      confirm() { if (s.phase === 'preview') confirm(); },
      cancel,
      dismiss() {
        const prevPhase = s.phase;
        const prevMsg = s.message;
        const prevUncertain = s.uncertain;
        if (s.phase === 'done' || s.phase === 'error' || s.phase === 'partial') s.phase = 'idle';
        if (s.phase === 'idle') { s.message = ''; s.uncertain = false; }
        if (s.phase !== prevPhase || s.message !== prevMsg || s.uncertain !== prevUncertain) changed();
      },
      otherTouch() { cancel(); },
      observe(state) {
        const away = state.route !== 'tools';
        const noUsb = state.usbConnected === false;
        if (s.phase === 'writing' && noUsb) { fail(TEXT.USB_DROP, true); return; }
        if (away || noUsb) cancel();
      },
      /** Pega o "desfazer" já guardado no nativo (a tela pode ter sido recriada). */
      adopt() {
        if (!haveBridge() || s.undo) return;
        const st = parse(bridge.getAntiStalloValuesStatus());
        if (st.undo && st.undo.available && Array.isArray(st.undo.values)) { s.undo = { values: st.undo.values.slice() }; changed(); }
      },
    };
  }

  ns.AntiApagaoValores = {
    ADDRESS, FIELDS, SLOTS, FACTORY, SUGESTAO, suggestionChanges, COUNT, TEXT, valuesOf, parseInput, validate, plan, verifyReadback, factoryChanges, frameFor, hex: hexBytes, partialText,
    secondsText, farFromFactory, range, num, createValuesFlow,
  };
})(typeof window !== 'undefined' ? window : globalThis);
