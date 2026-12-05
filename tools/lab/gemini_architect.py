#!/data/data/com.termux/files/usr/bin/python
"""Arquiteto Gemini do laboratório OMEGAS: lê o que já foi MEDIDO (relatório vivo, tabela de auditoria, últimos commits, pendências)
e devolve propostas ranqueadas: a MENOR mudança com o MAIOR ganho, cada uma com medida de sucesso e arquivos a tocar.
Sugestão não é prova: nada vira regra sem passar pelos scripts de validação (tools/lab/*.py, leave-block-out)."""
import json,os,subprocess,sys,time,urllib.request
H=os.path.expanduser('~/omegas-lab/');R=H+'omegas/'
def rd(p,n):
    try: return open(p).read()[:n]
    except OSError: return ''
log=subprocess.run(['git','-C',R,'log','--oneline','-12'],capture_output=True,text=True).stdout
pend=rd(R+'docs/handoff/PENDENTE.md',3500)
prompt=f"""Você é um arquiteto de software sênior e engenheiro de calibração de GNV. Pense amplo, mas proponha só o que dá o maior ganho com a menor alteração.
Contexto: app Android OMEGAS (Kotlin + WebView JS) que lê a central MP48 (GNV) pela USB e o OBD do carro por Bluetooth, no mesmo relógio.
Objetivo do dono: regular o GNV rápido (poucas voltas, sem horas de gasolina), app didático para leigo, SEM suposições (só evidência medida), e o app NUNCA grava sozinho na central.
Regras: português simples; cada proposta deve ter: (1) o que mudar, (2) arquivos prováveis, (3) ganho esperado, (4) COMO medir que funcionou, (5) risco. No máximo 6 propostas, ordenadas por ganho/esforço. Marque o que é fato medido e o que é aposta.

=== RELATORIO VIVO (gas x gasolina em situações parecidas) ===
{rd(H+'report.md',4500)}

=== AUDITORIA DO QUADRO CRU MP48 x OBD ===
{rd(R+'docs/lab/auditoria-quadro-mp48-2026-11-29.md',5200)}

=== FATOS MEDIDOS HOJE ===
- bytes 30-31 = variação de rpm por ciclo (2 voltas), 1,05x, provado contra OBD.
- retomadas (432): no gás há tropeço 27 rpm/ciclo pior (IC95 14..40) e pico 39 maior (13..64) que na gasolina; tempo até o pico e ganho de rpm sem diferença.
- OBD isolado identifica o combustível só em 75% das janelas novas de 10 s (acaso=65%): NÃO confiável. Proxies de consumo via carga: AUC~0,5.
- Tabela (MAP x rpm) prevê tempo de injeção com erro mediano 2-4% (p90 ~10%) em quadros estáveis.
- Correção rápida GNV-gasolina em 100 situações em comum: -4,1 pontos (era -10,6 com 33; cuidado com amostra pequena).

=== ÚLTIMOS COMMITS ===
{log}
=== PENDENTE (trecho) ===
{pend}
"""
key=open(os.path.expanduser('~/.config/omegas/gemini.key')).read().strip()
for model in ("gemini-3.6-flash","gemini-3.8-flash","gemini-3.1-flash-lite"):
    body=json.dumps({"contents":[{"parts":[{"text":prompt}]}],"generationConfig":{"temperature":0.3,"maxOutputTokens":6000}}).encode()
    req=urllib.request.Request("https://generativelanguage.googleapis.com/v1beta/models/%s:generateContent"%model,data=body,headers={"Content-Type":"application/json","x-goog-api-key":key})
    try:
        r=json.load(urllib.request.urlopen(req,timeout=150))
        t=''.join(p.get('text','') for p in r['candidates'][0]['content']['parts'])
        open(H+'architect_notes.md','a').write('\n\n## %s · %s\n%s\n'%(time.strftime('%d/%m %H:%M'),model,t));print('ok',model,len(t));sys.exit(0)
    except Exception as e: print('falhou',model,str(e)[:100])
sys.exit(1)
