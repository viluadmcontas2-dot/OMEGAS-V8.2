#!/usr/bin/env python3
"""Potencia/torque na roda por fisica (independe do combustivel) comparando GAS x GASOLINA, por faixa de MAP.
Entrada: ndjson do Oppo (mp48+obd no mesmo relogio monoNs). Uso: torque_gas_gasolina.py arquivo.ndjson [massa_kg]
P_roda = m*a*v + 0,5*rho*CdA*v^3 + Crr*m*g*v  (parametros EXPLICITOS; INDICIO, nao MEDIDO). Combustivel: byte 11 bit 0x10 = gas."""
import json,sys,bisect,statistics as S
M=float(sys.argv[2]) if len(sys.argv)>2 else 1150.0; RHO=1.18; CDA=0.61; CRR=0.012; G=9.81
def load(path):
    mp=[];sp=[];seen=set()
    for l in open(path,errors='ignore'):
        try:j=json.loads(l)
        except ValueError:continue
        d=j.get('d',{})
        if j.get('k')=='mp48':
            try:h=bytes.fromhex(d['hex'])
            except ValueError:continue
            if len(h)<34 or d['monoNs'] in seen:continue
            seen.add(d['monoNs']);mp.append((d['monoNs']/1e9,h[1]<<8|h[0],int.from_bytes(h[17:19],'little',signed=True),h[11],(h[7]<<8|h[6])*0.00256,(h[9]<<8|h[8])*0.00256))
        elif j.get('k')=='obd' and d.get('name')=='speedKmh' and ('s',d['midNs']) not in seen:
            seen.add(('s',d['midNs']));sp.append((d['midNs']/1e9,d['value']/3.6))
    mp.sort();sp.sort();return mp,sp
def main():
    mp,sp=load(sys.argv[1])
    print('MP48 n=%d  velocidade n=%d'%(len(mp),len(sp)))
    # a mesma base de tempo: so vale quando mp48 e obd estao no mesmo relogio (arquivo do Oppo apos a troca)
    if not mp or not sp:print('SEM DADOS');return
    t0=max(mp[0][0],sp[0][0]);t1=min(mp[-1][0],sp[-1][0])
    if t1<=t0:print('SEM SOBREPOSICAO de relogio');return
    st=[t for t,_ in sp];sv=[v for _,v in sp];mt=[r[0] for r in mp]
    rows={'gas':[],'gasolina':[]}
    for i in range(1,len(sp)-1):
        t,v=sp[i]
        if not(t0<=t<=t1):continue
        a=(sp[i+1][1]-sp[i-1][1])/(sp[i+1][0]-sp[i-1][0])
        j=bisect.bisect(mt,t)-1
        if j<0 or abs(mt[j]-t)>0.3:continue
        _,rpm,mapm,est,pg,pp=mp[j]
        if rpm<1200 or v<3 or a<0.4:continue
        P=M*a*v+0.5*RHO*CDA*v**3+CRR*M*G*v   # W
        if P<=0:continue
        T=P/(rpm*2*3.14159265/60)           # N.m no eixo do motor se 1:1 (equivalente; nao e torque do motor)
        rows['gas' if est&0x10 else 'gasolina'].append((mapm,rpm,P/1000,T))
    for k,R in rows.items():print(k,'aceleracoes n=%d'%len(R))
    print('faixa MAP(mbar) | combustivel | n | potencia roda kW (med) | MAP*rpm/1e6 (med)')
    for lo in range(300,1000,100):
        for k,R in rows.items():
            x=[r for r in R if lo<=r[0]<lo+100]
            if len(x)>=5:print('%d-%d | %s | %d | %.1f | %.2f'%(lo,lo+99,k,len(x),S.median(r[2] for r in x),S.median(r[0]*r[1] for r in x)/1e6))
            else:print('%d-%d | %s | %d | sem dados suficientes'%(lo,lo+99,k,len(x)))
main()
