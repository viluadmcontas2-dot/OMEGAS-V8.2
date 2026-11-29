#!/data/data/com.termux/files/usr/bin/python
"""Reconstrói, só com o fluxo ao vivo (MP48 cru), as curvas de equivalência que a própria central grava no AutoCal nativo
(PETR_MNFLD_PRESS_RV / GAS_MNFLD_PRESS_RV: pressão do coletor em função do tempo de injeção da gasolina, por combustível) e compara.
Uso: equivalencia_nativa.py <events.jsonl com autocal_native_snapshot> <pasta com live-*.ndjson>"""
import json,glob,collections,statistics as S,sys
ev,live=sys.argv[1],sys.argv[2]
snap=None
for l in open(ev):
    try:j=json.loads(l)
    except Exception: continue
    if j.get('type')=='autocal_native_snapshot': snap=j['data']
F={f['key']:f for f in snap['fields']}
ax=F['PETR_INJ_TBP']['physicalValues'];pr=F['PETR_MNFLD_PRESS_RV']['physicalValues'];gr=F['GAS_MNFLD_PRESS_RV']['physicalValues'];mul=F['MUL_ACT']['physicalValues']
def s16(b,i): return ((b[i]|b[i+1]<<8)^0x8000)-0x8000
bins={'gasolina':collections.defaultdict(list),'GNV':collections.defaultdict(list)}
for f in sorted(glob.glob(live+'/live-*.ndjson')):
    for l in open(f):
        try:j=json.loads(l)
        except Exception: continue
        if j['k']!='mp48': continue
        try:b=bytes.fromhex(j['d']['hex'])
        except Exception: continue
        if len(b)!=34: continue
        r=b[0]|b[1]<<8
        if r<700 or b[11]&4 or b[11]&8 or abs(s16(b,30))>12: continue   # sem corte, sem transição, sem queda/subida brusca de rotação
        pm=(b[8]|b[9]<<8)*.00256
        if pm<=0.3: continue
        k=min(range(len(ax)),key=lambda i:abs(ax[i]-pm))
        bins['GNV' if b[11]&0x10 else 'gasolina'][k].append(s16(b,17)/1000)
ep=[];eg=[]
for k,t in enumerate(ax):
    p,g=bins['gasolina'].get(k,[]),bins['GNV'].get(k,[])
    if len(p)>=15 and len(g)>=15:
        mp,mg=S.median(p),S.median(g);ep.append(abs(mp-pr[k]));eg.append(abs(mg-gr[k]))
        print('%5.1f ms | gasolina central %.3f ao vivo %.3f (%d) | gás central %.3f ao vivo %.3f (%d) | MUL_ACT %.3f'%(t,pr[k],mp,len(p),gr[k],mg,len(g),mul[k]))
print('erro médio: gasolina %.3f bar, gás %.3f bar, %d pontos'%(S.mean(ep),S.mean(eg),len(ep)))
