'use strict';
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.resolve(__dirname, '../..');
const cockpit = fs.readFileSync(path.join(root, 'app/src/main/assets/ui/screens/autocal-cockpit.js'), 'utf8');

assert.doesNotMatch(cockpit, /<summary>Corrigir aquisição<\/summary>/,
  'as ações de AutoCal ficam acessíveis sem esconder o fluxo de reaprendizado');
assert.match(cockpit, /id="autocalPrefMenu"/);
assert.match(cockpit, /data-pref-operations/);
assert.match(cockpit, /data-autocal-action="RESET_GAS">Reaprender GNV<\/button>/,
  'o reaprendizado de GNV fica dentro de Preferências');
assert.match(cockpit, /data-autocal-action="RESET_PETROL">Reaprender gasolina<\/button>/,
  'o reaprendizado de gasolina fica dentro de Preferências');
assert.match(cockpit, /<h3>Ações avançadas<\/h3>/,
  'ações avançadas ficam no mesmo painel sob demanda');
assert.doesNotMatch(cockpit, /<summary>Ações avançadas<\/summary>/);
assert.match(cockpit, /id="autocalManualAutoMatch" class="autocal-reacquire-action"/); // estilo exclusivo do AutoMatch manual
assert.match(cockpit, /data-autocal-action="RESET_K_FACTOR">Definir Curva K em 1,0<\/button>/);
assert.match(cockpit, /A central faz os ajustes automáticos/,
  'a UX explica que os ajustes automáticos ficam com a central');
assert.match(cockpit, /data-autocal-action="RESET_ALL"[^>]*>Recomeçar tudo<\/button>/);
assert.ok(cockpit.indexOf('P.mount(menu)') < cockpit.indexOf('data-pref-operations'));
assert.match(cockpit, /MANUAL_AUTOMATCH/); // dono, 2026-10-17: o AutoMatch manual voltou (escondido até a cota automática da central)
assert.doesNotMatch(cockpit, /data-autocal-action="FINISH_AUTOCAL"/,
  'Finish AutoCal original nasce desabilitado e não deve virar etapa diária');
assert.doesNotMatch(cockpit, /data-autocal-action="FINISH_AUTOMATCH"/,
  'Finish AutoMatch pertence ao PanelDbg oculto do ProgBase e não deve aparecer na superfície diária');
// (dono, 2026-10-11: texto para leigo)
assert.match(cockpit, /data-autocal-action="RESET_ALL"[^>]*>Recomeçar tudo<\/button>/);
assert.doesNotMatch(cockpit, /AUTO_CAL_ENABLE=0/, 'o texto do menu não mostra código cru');
assert.match(cockpit, /prepare\(action\) \{[^}]*this\.api\.prepare\(action\)[\s\S]{0,420}this\.confirmPrepared\(\);/,
  'backup nunca é gate do reset: um toque prepara e executa (dono, 2026-10-11)');
assert.doesNotMatch(cockpit.slice(cockpit.indexOf('    prepare(action) {'), cockpit.indexOf('    confirmPrepared() {')), /backup/i,
  'o caminho do toque não pede nem espera backup');
assert.ok(
  cockpit.indexOf('data-autocal-action="RESET_GAS"') < cockpit.indexOf('<h3>Ações avançadas</h3>') &&
  cockpit.indexOf('data-autocal-action="RESET_PETROL"') < cockpit.indexOf('<h3>Ações avançadas</h3>'),
  'ações de reaprendizado aparecem antes das ações avançadas no mesmo painel'
);
assert.doesNotMatch(cockpit, />Reset GNV<\/button>/);
assert.doesNotMatch(cockpit, />Reset gasolina<\/button>/);
assert.doesNotMatch(cockpit, /renderReview/, 'reaquisição em um toque, sem tela de revisão (dono, 2026-10-11)');
assert.doesNotMatch(cockpit, /PERSISTING_BACKUP/,
  'reaquisição não pode depender de persistência de backup; READING_BEFORE pode existir como estado de leitura para ações que alteram K');
assert.doesNotMatch(cockpit, /CONFIRMED_WITH_SCOPE_WARNING/);

console.log('AUTOCAL_REACQUISITION_UX=PASS');