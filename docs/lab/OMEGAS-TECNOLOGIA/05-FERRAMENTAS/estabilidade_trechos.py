#!/usr/bin/env python3
"""Compara a relacao gas = a + b*pedido da ECU entre trechos a gas independentes (lacuna > 300 s). Uso: estabilidade_trechos.py mp48.ndjson"""
import json,sys,statistics as S
fr=[]
for l in open(sys.argv[1],errors='ignore'):
    try:j=json.loads(l);h=bytes.fromhex(j['d']['hex'])
    except Exception:continue
    if j.get('k')=='mp48' and len(h)>=34 and h[11]&0x10 and (h[1]<<8|h[0])>600:
        g=(h[7]<<8|h[6])*0.00256;p=(h[9]<<8|h[8])*0.00256
        if g>0.3 and p>0.3:fr.append((j['d']['monoNs']/1e9,p,g))
fr.sort();seg=[[fr[0]]]
for a,b in zip(fr,fr[1:]):
    if b[0]-a[0]>300:seg.append([])
    seg[-1].append(b)
seg=[s for s in seg if len(s)>300]
def fit(P):
    x=[a[1] for a in P];y=[a[2] for a in P];mx,my=S.mean(x),S.mean(y)
    b=sum((u-mx)*(v-my) for u,v in zip(x,y))/sum((u-mx)**2 for u in x);return my-b*mx,b
cf=[fit(s) for s in seg]
for i,(s,(a,b)) in enumerate(zip(seg,cf)):print('trecho %d n=%d gas = %.2f + %.2f x pedido'%(i+1,len(s),a,b))
for i in range(len(seg)):
    for j in range(len(seg)):
        if i!=j:
            e=sorted(abs(g-(cf[i][0]+cf[i][1]*p))/g*100 for _,p,g in seg[j]);print('ajusta no %d, testa no %d: erro mediano %.1f%% p90 %.1f%%'%(i+1,j+1,e[len(e)//2],e[int(len(e)*.9)]))
