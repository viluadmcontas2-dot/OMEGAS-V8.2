exec(open('align2.py').read().split("for key,mv in")[0])
SH=-2.55
# OBD canais
ch={}
for l in open(D+'oppo_obd.log'):
    try:j=json.loads(l)
    except:continue
    d=j.get('d',{})
    if j.get('k')=='obd' and d.get('name') in('rpm','mapKpa','tpsPct','iatC','speedKmh','loadPct'):
        ts=d['wall']/1000-(d['monoNs']-d['midNs'])/1e9
        ch.setdefault(d['name'],{})[d['midNs']]=(ts,d['value'])
def hold(t,tt,vv):
    i=bisect.bisect(tt,t)
    return vv[i-1] if 0<i<len(tt) and t-tt[i-1]<=6 else None
ch={k:sorted(v.values()) for k,v in ch.items()}
pl={}  # pulso petrol/gas bytes 8-9,6-7 e estado
raw={}
for l in open(D+'s20_mp48.log'):
    w,_,r=l.partition(' ')
    try:j=json.loads(r);h=bytes.fromhex(j['d']['hex'])
    except:continue
    if j.get('k')=='mp48' and len(h)>=34:raw[j['d']['monoNs']]=h
rows=[]
for k in ks:
    h=raw.get(k)
    if not h:continue
    t=k/1e9+c-SH   # tempo MP48 na escala OBD
    row={'t':t,'rpm48':h[1]<<8|h[0],'map48':struct.unpack_from('<h',h,17)[0],'pet':(h[9]<<8|h[8])*0.00256,'gas':(h[7]<<8|h[6])*0.00256,'est':h[11]}
    ok=True
    for n,L in ch.items():
        tt=[p[0] for p in L];vv=[p[1] for p in L]
        v=interp(t,tt,vv) if n in('rpm','mapKpa') else hold(t,tt,vv)
        if v is None:ok=False;break
        row[n]=v
    if ok:rows.append(row)
print('quadros cruzados com OBD:',len(rows))
import csv
with open('alinhado.csv','w',newline='') as f:
    w=csv.DictWriter(f,fieldnames=list(rows[0]));w.writeheader();w.writerows(rows)
def fit(X,y):
    # minimos quadrados via equacoes normais (stdlib)
    n=len(X[0]);A=[[sum(r[i]*r[j] for r in X) for j in range(n)] for i in range(n)];b=[sum(r[i]*yy for r,yy in zip(X,y)) for i in range(n)]
    for i in range(n):
        p=max(range(i,n),key=lambda r:abs(A[r][i]));A[i],A[p]=A[p],A[i];b[i],b[p]=b[p],b[i]
        for r in range(i+1,n):
            f_=A[r][i]/A[i][i];A[r]=[a-f_*x for a,x in zip(A[r],A[i])];b[r]-=f_*b[i]
    x=[0]*n
    for i in range(n-1,-1,-1):x[i]=(b[i]-sum(A[i][j]*x[j] for j in range(i+1,n)))/A[i][i]
    return x
for modo,cond in (('GASOLINA(est 0x00-0x07)',lambda r:r['est']&0x10==0 and r['pet']>0.3),('GAS(est bit 0x10)',lambda r:r['est']&0x10 and r['gas']>0.3)):
    R=[r for r in rows if cond(r) and r['rpm48']>600]
    if len(R)<50:print(modo,'poucos n=',len(R));continue
    y=[r['pet' if 'GASOL' in modo else 'gas'] for r in R]
    for nome,feat in(('so MAP_OBD',lambda r:[1,r['mapKpa']]),('MAP_OBD+rpm',lambda r:[1,r['mapKpa'],r['rpm48']]),('MAP+rpm+TPS+carga',lambda r:[1,r['mapKpa'],r['rpm48'],r['tpsPct'],r['loadPct']])):
        X=[feat(r) for r in R];b=fit(X,y);pred=[sum(a*x for a,x in zip(b,xr)) for xr in X]
        ym=S.mean(y);ss=sum((a-ym)**2 for a in y);sr=sum((a-p)**2 for a,p in zip(y,pred))
        err=sorted(abs(a-p)/a*100 for a,p in zip(y,pred))
        print('%-24s %-20s n=%d R2=%.3f erro_med=%.1f%% p90=%.1f%%'%(modo,nome,len(R),1-sr/ss,err[len(err)//2],err[int(len(err)*.9)]))
print('--- pedido de gasolina da ECU (bytes 8-9) durante o gas ---')
R=[r for r in rows if r['est']&0x10 and r['gas']>0.3 and r['pet']>0.3 and r['rpm48']>600]
for nome,yk,feat in(('pedido ECU ~ MAP_OBD','pet',lambda r:[1,r['mapKpa']]),('pedido ECU ~ MAP+rpm+TPS+carga','pet',lambda r:[1,r['mapKpa'],r['rpm48'],r['tpsPct'],r['loadPct']]),('gas ~ pedido ECU','gas',lambda r:[1,r['pet']]),('gas ~ pedido ECU + MAP','gas',lambda r:[1,r['pet'],r['mapKpa']])):
    y=[r[yk] for r in R];X=[feat(r) for r in R];b=fit(X,y);pred=[sum(a*x for a,x in zip(b,xr)) for xr in X]
    ym=S.mean(y);ss=sum((a-ym)**2 for a in y);sr=sum((a-p)**2 for a,p in zip(y,pred));err=sorted(abs(a-p)/a*100 for a,p in zip(y,pred))
    print('%-34s n=%d R2=%.3f erro_med=%.1f%% p90=%.1f%% coef=%s'%(nome,len(R),1-sr/ss,err[len(err)//2],err[int(len(err)*.9)],[round(x,4) for x in b]))
print('faixas: rpm %d..%d MAP %d..%d kPa gas %.2f..%.2f ms pedido %.2f..%.2f ms'%(min(r['rpm48'] for r in R),max(r['rpm48'] for r in R),min(r['mapKpa'] for r in R),max(r['mapKpa'] for r in R),min(r['gas'] for r in R),max(r['gas'] for r in R),min(r['pet'] for r in R),max(r['pet'] for r in R)))
