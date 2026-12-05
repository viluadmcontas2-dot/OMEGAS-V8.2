#!/usr/bin/env python3
"""Queda do nivel do tanque de gasolina (OBD 012F) em trechos continuos >=2 min de cada modo. Uso: tanque_por_modo.py ambos.ndjson (mp48+obd)"""
import json,sys,statistics as S
fl=[];md=[]
for l in open(sys.argv[1],errors='ignore'):
    try:j=json.loads(l)
    except Exception:continue
    d=j.get('d',{})
    if j.get('k')=='obd' and d.get('name')=='fuelLevelPct' and d['value']>0:fl.append((d['midNs']/1e9,d['value']))
    elif j.get('k')=='mp48':
        try:h=bytes.fromhex(d['hex'])
        except Exception:continue
        if len(h)>=34:md.append((d['monoNs']/1e9,h[11]&0x10>0))
fl=sorted(set(fl));md.sort();seg=[];s0=0
for i in range(1,len(md)+1):
    if i==len(md) or md[i][1]!=md[s0][1] or md[i][0]-md[i-1][0]>2:
        if md[i-1][0]-md[s0][0]>=120:seg.append((md[s0][0],md[i-1][0],md[s0][1]))
        s0=i
for a,b,g in seg:
    x=[v for t,v in fl if a<=t<=b]
    if len(x)<10:continue
    k=len(x)//3;d=S.median(x[-k:])-S.median(x[:k]);h=(b-a)/3600
    print('%-8s %5.0f min nivel %.1f->%.1f (%+.2f pontos) %+.1f pontos/h n=%d'%('GAS' if g else 'GASOLINA',(b-a)/60,S.median(x[:k]),S.median(x[-k:]),d,d/h,len(x)))
