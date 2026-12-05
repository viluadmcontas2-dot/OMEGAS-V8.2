import json,bisect,statistics as S,struct
D='/data/data/com.termux/files/home/omegas-lab/cross/vivo/'
m={};cs=[]
import collections
bat=collections.OrderedDict()
for l in open(D+'s20_mp48.log'):
    w,_,r=l.partition(' ')
    try:j=json.loads(r)
    except:continue
    if j.get('k')!='mp48':continue
    k=j['d']['monoNs']
    try:h=bytes.fromhex(j['d']['hex'])
    except ValueError:continue
    if len(h)<34:continue
    m[k]=(h[1]<<8|h[0],struct.unpack_from('<h',h,17)[0]);bat.setdefault(int(w),[]).append(k)
for w,L in bat.items():
    if len(L)>=20 and (L[-1]-L[0])/1e9<=14: cs.append(w/1000-L[-1]/1e9)
c=S.median(cs);ks=sorted(m);mt=[k/1e9+c for k in ks]
rp=[m[k][0] for k in ks];mp=[m[k][1] for k in ks]
print('mp48 n=%d, %.0f min | lotes inc=%d'%(len(ks),(mt[-1]-mt[0])/60,len(cs)))
o={'rpm':{}, 'map':{}}
for l in open(D+'oppo_obd.log'):
    try:j=json.loads(l)
    except:continue
    d=j.get('d',{})
    if j.get('k')!='obd':continue
    n=d.get('name')
    key='rpm' if n=='rpm' else ('map' if n in('mapKpa','map','manifoldKpa') else None)
    if key is None:continue
    ts=d['wall']/1000-(d['monoNs']-d['midNs'])/1e9
    o[key][d['midNs']]=(ts,d['value'])
print({k:len(v) for k,v in o.items()}, 'nomes map vistos:',set())
def interp(t,tt,vv):
    i=bisect.bisect(tt,t)
    if i<=0 or i>=len(tt):return None
    a,b=tt[i-1],tt[i]
    if b-a>0.5:return None
    return vv[i-1]+(vv[i]-vv[i-1])*(t-a)/(b-a)
def corr(a,b):
    ma,mb=S.mean(a),S.mean(b);sa,sb=S.pstdev(a),S.pstdev(b)
    return sum((x-ma)*(y-mb) for x,y in zip(a,b))/len(a)/sa/sb if sa and sb else 0
for key,mv in(('rpm',rp),('map',mp)):
    pts=sorted(o[key].values())
    if len(pts)<30:print(key,'poucos pontos',len(pts));continue
    pts=[p for p in pts if mt[0]+30<=p[0]<=mt[-1]]
    res=[]
    for sh in [x/20 for x in range(-100,101)]:
        a=[];b=[]
        for t,v in pts:
            r=interp(t+sh,mt,rp if key=='rpm' else mp)
            if r is not None:a.append(r);b.append(v)
        if len(a)>30:res.append((corr(a,b),sh,len(a)))
    res.sort(reverse=True);print(key,'n=%d'%len(pts),[(round(x,3),s,n) for x,s,n in res[:3]])
print('--- validacao por trechos (rpm, deslocamento fixo varrido) ---')
pts=sorted(o['rpm'].values());pts=[p for p in pts if mt[0]<=p[0]<=mt[-1]]
good=[(t,v) for t,v in pts if interp(t-2.55,mt,rp) is not None]
print('pontos com par:',len(good),'faixa rpm OBD',min(v for _,v in good),max(v for _,v in good),'desvio',round(S.pstdev(v for _,v in good)))
good.sort();n=len(good);k=4
for i in range(k):
    seg=good[i*n//k:(i+1)*n//k]
    best=None
    for sh in [x/20 for x in range(-100,101)]:
        a=[];b=[]
        for t,v in seg:
            r=interp(t+sh,mt,rp)
            if r is not None:a.append(r);b.append(v)
        if len(a)>20:
            c_=corr(a,b)
            if best is None or c_>best[0]:best=(round(c_,3),sh,len(a))
    print('trecho',i+1,'t=%.0f..%.0f'%(seg[0][0]%100000,seg[-1][0]%100000),best)
# erro apos alinhar
a=[];b=[]
for t,v in good:
    r=interp(t-2.55,mt,rp)
    if r is not None:a.append(r);b.append(v)
e=[abs(x-y) for x,y in zip(a,b)];e.sort()
print('erro rpm MP48 x OBD apos alinhar: n=%d mediana=%.1f p90=%.1f rpm'%(len(e),e[len(e)//2],e[int(len(e)*.9)]))
print('janela mp48 util (s):',round(sum(1 for _ in range(1)),0), 'mono span seg:',round(mt[-1]-mt[0]))
