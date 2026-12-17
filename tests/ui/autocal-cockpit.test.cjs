const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.resolve(__dirname, '../..');
const cockpit = fs.readFileSync(path.join(root, 'app/src/main/assets/ui/screens/autocal-cockpit.js'), 'utf8');
const cockpitCss = fs.readFileSync(path.join(root, 'app/src/main/assets/ui/styles-autocal-cockpit.css'), 'utf8');
const api = fs.readFileSync(path.join(root, 'app/src/main/assets/ui/core/autocal-api.js'), 'utf8');
const activity = fs.readFileSync(path.join(root, 'app/src/main/java/com/omegas/prohub/MainActivity.kt'), 'utf8');
const manager = fs.readFileSync(path.join(root, 'app/src/main/java/com/omegas/prohub/autocal/AutoCalNativeActionManager.kt'), 'utf8');

assert.equal(cockpit.includes('autocal-chart-workspace'), true);
assert.equal(cockpit.includes('autocal-focus-toolbar'), true);
assert.equal(cockpit.includes('data-autocal-read'), false);
assert.equal(cockpit.includes('data-autocal-chart-action="zoom-in"'), false);
assert.equal(cockpit.includes('data-autocal-chart-action="zoom-out"'), false);
assert.equal(cockpit.includes('data-autocal-chart-action="fit"'), false);
assert.equal(cockpit.includes('chartTransform()'), false);
assert.equal(cockpit.includes('bindChartGestures('), false);
assert.equal(cockpit.includes('Petrol Inj. (ms)'), true);
assert.equal(cockpit.includes('id="autocalLiveFuel" class="autocal-fuel-chip"'), true);
assert.equal(cockpit.includes("fuelChip.dataset.fuelState = fuelState.kind"), true);
assert.equal(cockpitCss.includes('.autocal-fuel-chip[data-fuel-state="gas"]'), true);
assert.equal(cockpit.includes('MAP (bar)'), true);
assert.equal(cockpit.includes('const readerReady ='), false);
assert.equal(cockpit.includes('this.api.readerSnapshot()'), false);
assert.equal(cockpit.includes('this.api.acquisitionSnapshot()'), false);
assert.equal(cockpit.includes('AUTOCAL_PROJECTION_UNAVAILABLE'), true);
assert.equal(cockpitCss.includes('touch-action: pan-y'), true);
assert.equal(cockpit.includes('autocal-now-card'), false);
assert.equal(cockpit.includes('autocal-read-card'), false);
assert.equal(cockpitCss.includes('.autocal-chart-workspace'), true);
assert.equal(cockpitCss.includes('.autocal-secondary-stack'), true);
assert.equal(cockpit.indexOf('autocal-chart-workspace') < cockpit.indexOf('autocalReferenceChart'), true);
assert.equal(cockpit.indexOf('autocalReferenceChart') < cockpit.indexOf('autocalChartInspector'), true);
assert.equal(cockpit.includes("addHook('status'"), true);
assert.equal(cockpit.includes("addHook('context'"), false);
assert.equal(cockpit.includes('setInterval'), false);
assert.equal(cockpit.includes('NUM_BUF_UPD_GAS'), true);
assert.equal(cockpit.includes('correlationReason'), true);
assert.equal(cockpit.includes('correlationConfidence'), true);
assert.equal(cockpit.includes("data-autocal-toggle"), true);
assert.equal(cockpit.includes("data-autocal-action=\"ENABLE_AUTO_CAL\""), false);
assert.equal(cockpit.includes("data-autocal-action=\"DISABLE_AUTO_CAL\""), false);
assert.equal(cockpit.includes("data-autocal-action=\"RESET_PETROL\""), true);
assert.equal(cockpit.includes("data-autocal-action=\"RESET_GAS\""), true);
assert.equal(cockpit.includes("data-autocal-action=\"RESET_K_FACTOR\""), true);
assert.equal(cockpit.includes("Definir Curva K em 1,0"), true);
assert.equal(cockpit.includes("data-autocal-action=\"NEUTRALIZE_LIVE_K\""), false);
assert.equal(cockpit.includes("data-autocal-action=\"RESET_ALL\""), true);
// Dono (2026-10-17, revoga a de 2026-10-13): o AutoMatch manual VOLTA. É o jeito de aplicar as médias (quadradinhos) depois
// que a ECU fez os AutoMatches dela: nasce escondido e só aparece com a cota automática atingida e o aprendizado ligado.
assert.equal(cockpit.includes("data-autocal-action=\"MANUAL_AUTOMATCH\""), true);
assert.match(cockpit, /id="autocalManualAutoMatch"[^>]*\bhidden\b/, 'nasce escondido');
assert.match(cockpit, /manualAutoMatch\.hidden = !\(human\.autoMatchQuotaReached && human\.enabled !== 0\)/, 'só com a cota atingida e o aprendizado ligado');
assert.equal(cockpit.includes("data-autocal-action=\"FINISH_AUTOCAL\""), false,
  'Finish AutoCal original é compatibilidade técnica e não pode virar CTA normal');
assert.equal(cockpit.includes("class=\"autocal-finish-action\""), false);
assert.equal(cockpit.includes("data-autocal-action=\"FINISH_AUTOMATCH\""), false);
assert.equal(cockpitCss.includes('.autocal-finish-action'), false);
assert.equal(cockpit.includes('AutoCal ativo · Ajustes automáticos '), true); // Contrato de cópia vigente: ajuste automático continua explícito
assert.equal(cockpit.includes('Nada aqui roda automaticamente.'), false);
assert.equal(cockpit.includes('autoMatchQuotaReached'), true);
assert.equal(cockpit.includes('AutoMatch automático '), true);
assert.equal(cockpit.includes('· limite atingido'), true);
assert.equal(cockpit.includes('A aquisição continua habilitada e pode preencher novas zonas'), true);
assert.equal(cockpit.includes('<summary>Corrigir aquisição</summary>'), false);
assert.equal(cockpit.includes('<summary>Ações avançadas</summary>'), false);
assert.equal(cockpit.includes('data-pref-operations'), true);
assert.equal(cockpit.includes('autocal-reacquire-action'), true); // reservado ao AutoMatch manual, não às ações de reaprendizado
assert.equal(cockpit.indexOf('data-autocal-toggle') < cockpit.indexOf('data-autocal-action="RESET_GAS"'), true);
assert.equal(cockpit.indexOf('P.mount(menu)') < cockpit.indexOf('data-pref-operations'), true);
const bindingStart = cockpit.indexOf('    bind() {');
assert.equal(cockpit.indexOf("try { this.bindPreferences();", bindingStart) < cockpit.indexOf("querySelectorAll('[data-autocal-action]')", bindingStart), true);
assert.equal(cockpit.indexOf('data-autocal-action="RESET_PETROL"') < cockpit.indexOf('<h3>Ações avançadas</h3>'), true);
assert.equal(cockpitCss.includes('.autocal-reacquire-action'), false);
assert.equal(cockpitCss.includes('.autocal-reset-advanced'), false);
assert.equal(cockpit.includes('MANUAL_AUTOMATCH'), true); // dono, 2026-10-17: o AutoMatch manual voltou (escondido até a cota)
assert.equal(cockpit.includes('NATIVE_AUTOMATCH'), false);
assert.equal(cockpit.includes('runOperational(action)'), true);
assert.equal(cockpit.includes('setAcquisitionEnabled'), true);
assert.equal(cockpit.includes('prepare('), true);
assert.equal(cockpit.includes('execute(prepared.preparationId)'), true);
assert.equal(cockpit.includes('Continuar para confirmação Android'), false);
assert.equal(cockpit.includes('Confirmação Android aberta'), false);
assert.equal(cockpit.includes('Executar agora'), false); // um toque (dono, 2026-10-11): sem botão de segunda confirmação
assert.match(cockpit, /prepare\(action\)[\s\S]*this\.confirmPrepared\(\)/);
// (dono, 2026-10-11: texto para leigo): o aviso não diz mais "ACK e readback"; "Concluído" e o aviso final só saem com o estado CONFIRMED,
// que o Kotlin só dá depois da leitura de volta (readback) da ECU.
assert.equal(cockpit.includes("name === 'CONFIRMED' ? 'Concluído · '"), true);
assert.equal(cockpit.includes("this.awaitingActionResult && (failed || name === 'CONFIRMED')"), true);
assert.equal(cockpit.includes('VERIFYING_FINISH'), true);
assert.equal(cockpit.includes('RESETTING_K'), true);
assert.equal(cockpit.includes("querySelectorAll('[data-autocal-action]')"), true);
assert.equal(cockpit.includes('autocal-secondary-stack'), true);
assert.equal(cockpit.includes('id="autocalAutoMatchEvidence"'), true);
assert.equal(cockpit.includes('FACTOR_CHANGE_CONFIRMED'), true);
assert.equal(cockpit.includes('NO_FACTOR_CHANGE_OBSERVED'), true);
assert.equal(cockpit.includes('bracket incompleto'), true);
assert.equal(cockpit.includes('recovery?.nextAction'), true);
assert.equal(cockpit.includes('Próximo: '), true);
assert.equal(cockpit.includes('dataset.reasonCode'), true);
assert.equal(cockpit.includes('K mudou '), true);
assert.equal(cockpitCss.includes('.autocal-automatch-evidence[data-state="FACTOR_CHANGE_CONFIRMED"]'), true);
assert.equal(cockpit.includes('Consultar ECU'), false);
assert.equal(cockpit.includes('autocal-secondary-details'), true);
assert.equal(cockpit.includes('autocal-secondary-rail'), false);
assert.equal(cockpitCss.includes('.autocal-secondary-details'), true);
assert.equal(api.includes('prepareNativeAction'), true);
assert.equal(api.includes('executeNativeAction'), true);
assert.equal(api.includes('preparePointDelete'), true);
assert.equal(api.includes('preparePointDeleteBatch'), true);
assert.equal(cockpit.includes('selectedAcquiredPoints = new Set()'), true);
assert.equal(cockpit.includes('this.selectedAcquiredPoints.clear();'), true);
assert.equal(cockpit.includes('data-autocal-toggle-point-selection'), true);
assert.equal(cockpit.includes('data-autocal-reacquire-selected'), true);
assert.equal(cockpit.includes('requestSelectedPointReacquisition()'), true);
assert.equal(cockpitCss.includes('.autocal-acquired-hit.batch-selected'), true);
assert.equal(cockpitCss.includes('.autocal-point-batch'), true);
assert.equal(cockpit.includes('data-autocal-acquired-index'), true);
assert.equal(cockpit.includes('data-autocal-reacquire-point'), true);
assert.equal(cockpit.includes("PETR_INJ_TBUF_GAS"), true);
assert.equal(cockpit.includes("MNFLD_PRESS_BUF_GAS"), true);
assert.equal(cockpit.includes("PETR_INJ_TBUF"), true);
assert.equal(cockpit.includes("MNFLD_PRESS_BUF"), true);
assert.equal(cockpit.includes('Reaprender este ponto'), true); // (dono, 2026-10-11: texto para leigo)
assert.equal(cockpit.includes("acquisitionState: acquired ? 'ACQUIRED' : 'COLLECTING'"), true);
assert.equal(cockpit.includes("data-acquisition-state"), true);
assert.equal(cockpit.includes("coletando · "), true);
assert.equal(cockpitCss.includes('.autocal-acquired-point.collecting'), true);
assert.equal(cockpitCss.includes('.autocal-acquired-point.acquired'), true);
assert.equal(manager.includes('manualAutoMatchExposed'), false);
assert.equal(manager.includes('NATIVE_AUTOMATCH'), false);
const autoCalInterface = activity.indexOf('webView.addJavascriptInterface(autoCalBridge!!, "OmegasAutoCal")');
const webViewLoad = activity.indexOf('webView.loadUrl("file:///android_asset/ui/index.html")');
assert.ok(autoCalInterface >= 0 && webViewLoad > autoCalInterface);
const destroyActivity = activity.match(/override fun onDestroy\(\) \{([\s\S]*?)\n    \}/)?.[1] ?? '';
assert.match(destroyActivity, /autoCalBridge\?\.destroy\(\)\s*\n\s*autoCalBridge = null/,
  'MainActivity precisa encerrar a ponte AutoCal antes de limpar a referência');
assert.equal((activity.match(/addJavascriptInterface\([^\n]*\"OmegasAutoCal\"/g) ?? []).length, 1);
console.log('AUTOCAL_COCKPIT_CONTRACT=PASS');

// Leituras incompletas não viram zonas vazias.
{
  const { test } = require('node:test');
  const sandbox = {};
  require('node:vm').runInNewContext(cockpit, sandbox, { filename: 'autocal-cockpit.js' });
  const model = sandbox.OmegasUi.AutoCalUxModel;
  const active = { autoCalEnabled: 1 };
  const gas = rawValues => ({ fields: [{key: 'ACQUIRED_ZONES_GAS', status: 'VALID', rawValues}] });
  const projection = flags => ({ok: true, acquisitionZones: {gas: flags}});
  const missing = h => Array.from(h.gasMissingZones);
  function waiting(h) {
    assert.equal(h.gasZones, null);
    assert.deepEqual(missing(h), []);
    assert.match(h.nextAction, /aguardando/);
    assert.doesNotMatch(h.progress, /Faltam GNV/);
  }
  test('a central ainda não respondeu: não orientar coleta em zonas arbitrárias', () => waiting(model.humanState({}, active)));
  test('vetores incompletos nativo e projetado continuam desconhecidos', () => {
    waiting(model.humanState(gas([1]), active));
    waiting(model.humanState(gas([0, null, 0, 0]), active));
    waiting(model.humanState({}, active, projection([])));
    waiting(model.humanState({}, active, projection([false, false, null, false])));
  });
  test('quatro zeros confirmados são quatro zonas faltantes', () => {
    const z = model.humanState(gas([0, 0, 0, 0]), active);
    assert.equal(z.gasZones, 0);
    assert.deepEqual(missing(z), [1,2,3,4]);
    assert.match(z.nextAction, /Faltam no GNV/);
  });
  test('projeção parcial não substitui leitura nativa completa e válida', () => {
    const z = model.humanState(gas([1, 0, 1, 0]), active, projection([true]));
    assert.equal(z.gasZones, 2);
    assert.deepEqual(missing(z), [2,4]);
  });
  test('projeção completa usa as quatro zonas confirmadas', () => {
    const z = model.humanState({}, active, projection([true, true, true, true]));
    assert.equal(z.gasZones, 4);
    assert.deepEqual(missing(z), []);
  });
}
