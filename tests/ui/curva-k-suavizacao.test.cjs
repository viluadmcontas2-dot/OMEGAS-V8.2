'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const zlib = require('node:zlib');
const { smooth, roughness } = require('../../app/src/main/assets/ui/core/curve-smoothing.js');
const root = path.resolve(__dirname, '../..');
const events = zlib.gunzipSync(fs.readFileSync(path.join(root, 'tests/fixtures/sessoes-uteis/eventos-calibracao.jsonl.gz'))).toString().trim().split('\n').map(JSON.parse);
function real(prefix) {
  const e = events.find(e => e.sessao.startsWith(prefix) && e.type === 'autocal_native_snapshot');
  assert.ok(e, prefix);
  const raw = Buffer.from(e.data.fields.find(f => f.key === 'MUL_ACT').rawPayloadHex, 'hex');
  assert.equal(raw.length, 60);
  return Array.from({ length: 30 }, (_, i) => raw.readUInt16LE(i * 2) / 16384);
}
test('métrica é segunda diferença; curvas constantes/lineares/suaves ficam intactas e idempotentes', () => {
  for (const a of [Array(30).fill(1), Array.from({length:30}, (_,i)=>0.9+i*.02), Array.from({length:30},(_,i)=>1+.05*Math.sin(i/5))]) {
    const r = smooth(a);
    assert.deepEqual(r.after,a); assert.deepEqual(r.changed,[]);
    assert.deepEqual(smooth(r.after).after,a);
  }
  const a=Array(30).fill(1); a[10]=1.2;
  assert.ok(Math.abs(roughness(a).max-.4)<1e-12);
});
for (const prefix of ['076_MEDIA_2026-10-10','036_RICA_2026-10-02']) test('corpus real Q14: '+prefix, () => {
  const a=real(prefix), original=a.slice(), r=smooth(a);
  assert.ok(r.changed.length>0);
  assert.ok(r.roughnessAfter.rms<r.roughnessBefore.rms);
  assert.deepEqual(a,original);
  assert.deepEqual(r.before,a);
  assert.deepEqual(r.after.slice(0,5),a.slice(0,5)); assert.equal(r.after[29],a[29]);
  assert.ok(r.after.every(v=>v>=.8&&v<=1.8));
  assert.deepEqual(r.changed,r.after.flatMap((v,i)=>v===a[i]?[]:[{index:i,before:a[i],after:v}]));
  assert.deepEqual(smooth(a),r);
});
test('evidência maior protege o nó; extremos e baixa carga são âncoras',()=>{
  const a=Array(30).fill(1); a[10]=1.6; a[2]=1.4;
  const counts=Array(30).fill(0); counts[10]=100;
  const plain=smooth(a), weighted=smooth(a,{evidenceCounts:counts});
  assert.ok(Math.abs(weighted.after[10]-a[10])<Math.abs(plain.after[10]-a[10]));
  assert.equal(weighted.after[2],a[2]);
});
test('limites e dados inválidos não produzem proposta parcial ou valores inventados',()=>{
  for(const a of [[],Array(30).fill(null),Array(30).fill(NaN),Array(30).fill(.79),Array(30).fill(1.81)]) assert.throws(()=>smooth(a));
  assert.throws(()=>smooth(Array(30).fill(1),{evidenceCounts:[1]}));
  assert.throws(()=>smooth(Array(30).fill(1),{threshold:-1}));
  const a=Array.from({length:30},(_,i)=>i%2?.8:1.8);
  assert.ok(smooth(a).after.every(v=>v>=.8&&v<=1.8));
});

const vm = require('node:vm');
function screenHarness() {
  const listeners = {};
  const nodes = {};
  const context = { console, document: { getElementById: id => (nodes[id] ??= { addEventListener: (event, fn) => { listeners[id] = fn; } }), querySelectorAll: () => [] } };
  vm.createContext(context);
  vm.runInContext(fs.readFileSync(path.join(root,'app/src/main/assets/ui/core/curve-smoothing.js'),'utf8'),context);
  vm.runInContext(fs.readFileSync(path.join(root,'app/src/main/assets/ui/screens/curve.js'),'utf8'),context);
  const screen = Object.create(context.OmegasUi.CurveScreen.prototype);
  const factors = real('076_MEDIA_2026-10-10');
  Object.assign(screen, { proposals:new Map(), activeIndex:null, restoreContext:null,
    bindDrag(){}, points:()=>factors.map((factor,index)=>({factor,index})), renderChart(){},renderProposalList(){},
    alert(message){this.message=message;},
    api:{ previewCurvePoint(index,targetFactor){return {ok:true,changed:true,index,targetFactor,currentFactor:factors[index],currentRaw:Math.round(factors[index]*16384),targetRaw:Math.floor(targetFactor*16384)};},
      writeCurve(){throw Error('Suavizar não pode gravar');} } });
  screen.testNodes = nodes;
  return {screen, listeners};
}
test('Suavizar prepara prévias nativas, conserva edições pendentes e não escreve',()=>{
  const {screen,listeners}=screenHarness();
  screen.bind();
  assert.equal(screen.proposals.size,0, 'ligar a tela não prepara nem grava');
  listeners.curveSmoothButton();
  assert.ok(screen.proposals.size>0);
  assert.match(screen.message,/Confira.*nada foi gravado/);
  const once=[...screen.proposals];
  screen.prepareSmoothing();
  assert.deepEqual([...screen.proposals],once);
});
test('falha de uma prévia é atômica; leitura/escrita em curso bloqueiam preparação',()=>{
  const {screen}=screenHarness();
  const preview=screen.api.previewCurvePoint;
  let calls=0;
  screen.api.previewCurvePoint=(...args)=>++calls===2?{ok:false,error:'Leitura mudou'}:preview(...args);
  screen.prepareSmoothing(); assert.equal(screen.proposals.size,0); assert.match(screen.message,/Leitura mudou/);
  for(const flag of ['reading','writing']) {
    screen[flag]=true;
    screen.api.previewCurvePoint=()=>{throw Error('Não deveria preparar');};
    screen.prepareSmoothing(); screen[flag]=false;
  }
});
test('botão carrega módulo antes da tela e possui texto explícito de prévia',()=>{
  const html=fs.readFileSync(path.join(root,'app/src/main/assets/ui/index.html'),'utf8');
  assert.match(html,/id="curveSmoothButton"[^>]*>Suavizar<\/button>/);
  // Tudo carrega no index.html (sem carregamento por aba), o módulo de suavização antes da tela da Curva K.
  const ordem=[...html.matchAll(/<script src="([^"]+)"/g)].map(m=>m[1]);
  assert.ok(ordem.includes('core/curve-smoothing.js')&&ordem.includes('screens/curve.js'),'módulo e tela no index.html');
  assert.ok(ordem.indexOf('core/curve-smoothing.js')<ordem.indexOf('screens/curve.js'),'módulo antes da tela');
});

test('sem curva, curva suave e restauração pendente não criam proposta',()=>{
  for(const kind of ['missing','smooth','restore']) {
    const {screen}=screenHarness();
    if(kind==='missing') screen.points=()=>[];
    if(kind==='smooth') screen.points=()=>Array.from({length:30},(_,index)=>({index,factor:1}));
    if(kind==='restore') screen.restoreContext={fileName:'backup'};
    screen.api.previewCurvePoint=()=>{throw Error('Não deveria preparar');};
    screen.prepareSmoothing();
    assert.equal(screen.proposals.size,0);
    assert.doesNotMatch(screen.message,/Não deveria preparar/);
  }
});

test('fator fora da faixa de suavização explica o limite, não pede releitura', () => {
  const {screen} = screenHarness();
  const points = screen.points();
  points[10].factor = 0.75;
  screen.points = () => points;
  screen.prepareSmoothing();
  assert.match(screen.message, /Ponto 11.*fora da faixa de suavização/);
  assert.doesNotMatch(screen.message, /relei|leia/i);
  assert.equal(screen.proposals.size, 0);
});

test('prévia nativa sem leitura da conexão tenta uma atualização, sem escrever', () => {
  const {screen} = screenHarness();
  let reads = 0;
  screen.startRead = () => { reads++; screen.reading = true; };
  screen.api.previewCurvePoint = () => ({ok:false,error:'Leia a curva K factor nesta conexão'});
  screen.prepareSmoothing();
  assert.equal(reads, 1);
  assert.match(screen.message, /Atualizando/);
  assert.equal(screen.proposals.size, 0);
  screen.reading = false;
  screen.resumeSmoothing();
  assert.equal(reads, 1);
  assert.match(screen.message, /não confirmou/);
  assert.equal(screen.proposals.size, 0);
});

test('seletor da Curva K escolhe o ponto sem toque no gráfico ou escrita', () => {
  const {screen,listeners} = screenHarness();
  const selected = [];
  screen.selectPoint = index => selected.push(index);
  screen.bind();
  listeners.curvePointPicker({target:{value:'14'}});
  listeners.curvePointPicker({target:{value:''}});
  listeners.curvePointPicker({target:{value:'29'}});
  assert.deepEqual(selected,[14,29]);
  assert.equal(screen.proposals.size,0);
});

test('após releitura, prévia só é retomada se os 30 pontos permanecerem idênticos', () => {
  for (const changes of [false,true]) {
    const {screen} = screenHarness();
    const points = screen.points();
    screen.points = () => points;
    screen.startRead = () => { screen.reading = true; };
    const original = screen.api.previewCurvePoint;
    screen.api.previewCurvePoint = () => ({ok:false,error:'Leia a curva K factor nesta conexão'});
    screen.prepareSmoothing();
    screen.api.previewCurvePoint = original;
    if (changes) points[10].factor += 0.01;
    const operation={ok:true,state:'COMPLETED',busy:false,points};
    screen.api.curveOperation = () => operation;
    screen.selectPoint = () => {};
    screen.store = { get:()=>({curve:{}}),patch(){} };
    screen.poll();
    assert.equal(screen.pendingSmoothSnapshot, null);
    assert.equal(screen.proposals.size>0,!changes);
    assert.match(screen.message,changes ? /curva mudou/ : /nada foi gravado/);
  }
});

test('trocar de ponto e limpar sincroniza campo, prévia e ação de gravar', () => {
  const {screen,listeners}=screenHarness();
  const points = [{index:0,petrolMs:3,factor:1,factorRaw:16384},{index:1,petrolMs:4,factor:1.1,factorRaw:18022}];
  screen.points=()=>points;
  screen.renderProposalList=Object.getPrototypeOf(screen).renderProposalList;
  screen.cancelRestorePreview=()=>{};
  screen.bind();
  screen.selectPoint(0);
  screen.acceptPreview({index:0,petrolMs:3,currentRaw:16384,currentFactor:1,targetFactor:1.2,changed:true});
  screen.selectPoint(1);
  assert.doesNotMatch(screen.testNodes.curveTargetNormalized.textContent,/→/);
  assert.equal(screen.testNodes.curveTargetFactor.value,'1,1');
  screen.selectPoint(0);
  assert.match(screen.testNodes.curveTargetNormalized.textContent,/→/);
  listeners.curveClearProposals();
  assert.equal(screen.testNodes.curveTargetFactor.value,'1');
  assert.doesNotMatch(screen.testNodes.curveTargetNormalized.textContent,/→/);
  assert.equal(screen.testNodes.curveReviewButton.disabled,true);
  assert.equal(screen.proposals.size,0);
});

test('eixo atualizado invalida rascunho mesmo com fator bruto igual', () => {
  const {screen}=screenHarness();
  screen.proposals.set(0,{index:0,petrolMs:3.4,currentRaw:16384});
  screen.dropStaleProposals([{index:0,petrolMs:3.8,factorRaw:16384}]);
  assert.equal(screen.proposals.size,0);
});

test('suavização recusa todas as prévias se o cache nativo divergir da curva exibida', () => {
  const {screen}=screenHarness();
  const points = screen.points().map(p=>({...p,petrolMs:p.index + 3, factorRaw:Math.round(p.factor*16384)}));
  screen.points=()=>points;
  const original=screen.api.previewCurvePoint;
  screen.api.previewCurvePoint=(index,factor)=>({...original(index,factor),currentRaw:points[index].factorRaw,petrolMs:points[index].petrolMs + 0.4});
  screen.prepareSmoothing();
  assert.equal(screen.proposals.size,0);
  assert.match(screen.message,/curva mudou/i);
});

test('edição manual rejeita prévia de outro eixo e aceita a leitura exibida', () => {
  const {screen}=screenHarness();
  const point={index:0,petrolMs:3,factor:1,factorRaw:16384};
  screen.points=()=>[point];
  screen.selectPoint(0);
  screen.testNodes.curveTargetFactor.value='1,25';
  screen.api.previewCurvePoint=()=>({ok:true,index:0,currentRaw:16384,petrolMs:3.4,changed:true});
  screen.prepareActivePoint();
  assert.equal(screen.proposals.size,0);
  assert.match(screen.message,/curva mudou/i);
  screen.api.previewCurvePoint=()=>({ok:true,index:0,currentRaw:16384,petrolMs:3,changed:true});
  screen.prepareActivePoint();
  assert.equal(screen.proposals.size,1);
});

test('sugestão não aceita metade do lote quando a leitura-base diverge', () => {
  const {screen}=screenHarness();
  const points=[0,1].map(index=>({index,petrolMs:3+index,factor:1,factorRaw:16384}));
  screen.data={points};
  screen.points=()=>points;
  screen.renderSuggestionFocus=()=>{};
  const suggestion={id:'s-1',curveChanges:[{index:0,after:1.2},{index:1,after:1.25}]};
  screen.api.previewCurvePoint=(index)=>({ok:true,index,currentRaw:index ? 17000 : 16384,petrolMs:points[index].petrolMs,changed:true});
  assert.equal(screen.prepareSuggestion(suggestion),false);
  assert.equal(screen.proposals.size,0);
  assert.match(screen.message,/curva mudou/i);
  screen.api.previewCurvePoint=(index)=>({ok:true,index,currentRaw:16384,petrolMs:points[index].petrolMs,changed:true});
  assert.equal(screen.prepareSuggestion(suggestion),true);
  assert.equal(screen.proposals.size,2);
});

test('entrada inválida ou prévia recusada mantém o rascunho anterior e não grava', () => {
  const points=[0,1].map(index=>({index,petrolMs:3+index,factor:1,factorRaw:16384}));
  for (const second of [{index:1,after:1.25}, {index:1,after:null}, {index:null,after:1.25}, {index:0,after:1.25}]) {
    const {screen}=screenHarness();
    screen.points=()=>points;
    screen.data={points};
    screen.renderSuggestionFocus=()=>{};
    const previous={ index:0, targetFactor:1.1 };
    const restore={ fileName:'backup.json' };
    screen.proposals.set(0,previous);
    screen.restoreContext=restore;
    screen.cancelRestorePreview=()=>{ screen.restoreContext=null; };
    let calls=0;
    screen.api.previewCurvePoint=(index)=>{
      calls++;
      return index === 1 ? {ok:false,error:'Sem leitura'} :
        {ok:true,index,currentRaw:16384,petrolMs:3,changed:true,targetFactor:1.2};
    };
    const suggestion={curveChanges:[{index:0,after:1.2},second]};
    assert.equal(screen.prepareSuggestion(suggestion),false);
    assert.equal(calls,second.index === 1 && second.after !== null ? 2 : 1);
    assert.deepEqual([...screen.proposals],[[0,previous]]);
    assert.equal(screen.restoreContext,restore);
    assert.match(screen.message,/nenhum ponto.*preparado/i);
  }
});
