#!/data/data/com.termux/files/usr/bin/python
"""Sugestão de correção da curva K por equivalência (SÓ tempo de injeção e MAP, como o AutoCal nativo).
Ideia: com o MESMO ar (mesmo MAP e mesma faixa de rotação), a central pede um tempo de injeção da gasolina; se no gás ela pede MENOS,
o gás está mais rico do que ela espera. q = tempo_gás / tempo_gasolina nas mesmas condições. K_novo = K_atual × q.
Só PROPÕE (o app nunca grava sozinho). Uso: k_sugerido.py <events.jsonl> <pasta live>"""
import json,glob,collections,statistics as S,sys,random
ev,live=sys.argv[1],sys.argv[2];HALF=int(sys.argv[3]) if len(sys.argv)>3 else -1
snap=None
for l in open(ev):
    try:j=json.loads(l)
    except Exception: continue
    if j.get('type')=='autocal_native_snapshot': snap=j['data']
F={f['key']:f for f in snap['fields']}
ax=F['PETR_INJ_TBP']['physicalValues'];mul=F['MUL_ACT']['physicalValues']
def s16(b,i): return ((b[i]|b[i+1]<<8)^0x8000)-0x8000
cells=collections.defaultdict(lambda:{'GNV':[],'gasolina':[]})
for f in sorted(glob.glob(live+'/live-*.ndjson')):
    blk=0
    for l in open(f):
        try:j=json.loads(l)
        except Exception: continue
        if j['k']!='mp48': continue
        try:b=bytes.fromhex(j['d']['hex'])
        except Exception: continue
        if len(b)!=34: continue
        r=b[0]|b[1]<<8
        if r<700 or b[11]&4 or b[11]&8 or abs(s16(b,30))>12: continue
        pm=(b[8]|b[9]<<8)*.00256
        if pm<=0.3: continue
        mapb=s16(b,17)/1000
        if HALF>=0 and int(j['d']['monoNs']//1e9//120)%2!=HALF: continue
        cells[(int(mapb*100//5),int(r//500))]['GNV' if b[11]&0x10 else 'gasolina'].append(pm)
# q por faixa de MAP (média ponderada das células MAP×rpm que têm os dois combustíveis)
perMap=collections.defaultdict(list)
for (mb,rb),d in cells.items():
    if len(d['GNV'])>=25 and len(d['gasolina'])>=25:
        perMap[mb].append((S.median(d['GNV'])/S.median(d['gasolina']),min(len(d['GNV']),len(d['gasolina'])),S.median(d['gasolina']),d))
random.seed(5)
rows=[]
for mb,L in sorted(perMap.items()):
    w=sum(n for _,n,_,_ in L);q=sum(qv*n for qv,n,_,_ in L)/w;t=sum(tp*n for _,n,tp,_ in L)/w
    bs=[]
    for _ in range(400):
        num=den=0
        for qv,n,tp,d in L:
            g=random.choices(d['GNV'],k=len(d['GNV']));p=random.choices(d['gasolina'],k=len(d['gasolina']))
            num+=min(len(g),len(p))*S.median(g)/S.median(p);den+=min(len(g),len(p))
        bs.append(num/den)
    bs.sort();rows.append((mb*0.05,t,q,bs[10],bs[389],w,len(L)))
def interp(x,xs,ys):
    if x<=xs[0]: return ys[0]
    for i in range(1,len(xs)):
        if x<=xs[i]: return ys[i-1]+(ys[i]-ys[i-1])*(x-xs[i-1])/(xs[i]-xs[i-1])
    return ys[-1]
print('MAP(bar) | tempo gasolina(ms) | q = gás/gasolina (IC95) | amostras (células) | K atual na curva | K sugerido | variação')
for m,t,q,lo,hi,w,nc in rows:
    k0=interp(t,ax,mul);sure='' if (lo>1 or hi<1) else '  (dentro do ruído: não mexer)'
    print(' %.2f | %5.2f | %.3f [%.3f–%.3f] | %6d (%d) | %.3f | %.3f | %+.1f%%%s'%(m,t,q,lo,hi,w,nc,k0,k0*q,(q-1)*100,sure))
