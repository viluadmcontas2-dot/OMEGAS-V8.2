#!/usr/bin/env python3
"""Conferência somente leitura de NDJSON já gravado; não abre USB ou OBD."""
import argparse
import bisect
import collections
import json
import statistics
from pathlib import Path

def summarize(lines):
    kinds=collections.Counter()
    voltage=collections.Counter()
    mp={}
    obd={}
    invalid=0
    for s in lines:
        if not s.strip(): continue
        try:
            x=json.loads(s);k=x['k'];d=x['d'];mi=int(d['monoNs'])
            if mi<=0: raise ValueError('clock')
            if k=='mp48':
                p=bytes.fromhex(d['hex'])
                if len(p)!=34: raise ValueError('payload')
                mp[mi]=p[19]
            elif k=='obd':
                pid=str(d.get('pid','')).lower().replace(' ','')
                if pid in ('0142','42','0x42','0x0142'):
                    v=d.get('value')
                    if not isinstance(v,(float,int)) or isinstance(v,bool) or not 0<v<100: raise ValueError('pid42')
                    obd[mi]=v
            kinds[k]+=1
        except (ValueError,TypeError,KeyError,OverflowError): invalid+=1
    voltage.update(mp.values()); keys=sorted(mp)
    deltas=[]; differences=[]
    for t,y in sorted(obd.items()):
        j=bisect.bisect_left(keys,t)
        sample=[keys[i] for i in (j-1,j) if 0<=i<len(keys)]
        if not sample:continue
        best=min(sample,key=lambda q:abs(t-q));gap=abs(t-best)
        if gap>100_000_000:continue
        deltas.append(gap/1e6)
        if 0<mp[best]<255: differences.append(abs(mp[best]/16-y))
    out={'quadros_mp48_validos_distintos':len(mp),'eventos_obd':kinds['obd'],'pid42_validos_distintos':len(obd),
         'linhas_nao_parseadas':invalid,'mp48_bruto_min':min(voltage,default=None),'mp48_bruto_max':max(voltage,default=None),
         'mp48_no_limite_255':voltage[255],'mp48_ultimo_mono_ns':keys[-1] if keys else None,'mp48_ultimo_estimado_v':mp[keys[-1]]/16 if keys else None,
         'pares_ate_100ms':len(deltas),'pares_sem_limite_comparaveis':len(differences),'mediana_defasagem_ms': round(statistics.median(deltas),3) if deltas else None,
         'mediana_diferenca_absoluta_v': round(statistics.median(differences),4) if differences else None}
    out['comparacao_tensao']='observada_no_recorte' if differences else ('pares_sem_medida_comparavel' if deltas else 'sem_par_ate_100ms')
    return out

def self_test():
    def row(k,d):return json.dumps({'k':k,'d':d})
    def frame(t,b):
        p=bytearray(34);p[19]=b;return row('mp48',{'monoNs':t,'hex':p.hex()})
    def o(t,v):return row('obd',{'monoNs':t,'pid':'0142','value':v})
    a=summarize([frame(1_000_000_000,252),o(1_009_000_000,15.65),frame(2_000_000_000,255),o(2_007_000_000,14.0),o(3_000_000_000,14.2),'broken'])
    assert a['quadros_mp48_validos_distintos']==2 and a['mp48_no_limite_255']==1 and a['pares_ate_100ms']==2
    assert a['pares_sem_limite_comparaveis']==1 and a['mediana_diferenca_absoluta_v']==0.1 and a['linhas_nao_parseadas']==1
    a=summarize([frame(1_000_000_000,250),o(1_200_000_000,15.1)])
    assert a['mediana_diferenca_absoluta_v'] is None and a['comparacao_tensao']=='sem_par_ate_100ms'
    assert summarize([])['mp48_ultimo_estimado_v'] is None
    print('AUTOTESTE 3 cenários PASS')

def main():
    ap=argparse.ArgumentParser(description=__doc__)
    ap.add_argument('--arquivo', type=Path, help='arquivo NDJSON de uma única sessão')
    ap.add_argument('--limite', type=int, default=1000)
    ap.add_argument('--autoteste', action='store_true')
    a=ap.parse_args()
    if a.autoteste:
        self_test()
        return
    if a.arquivo is None or not 1 <= a.limite <= 10000:
        ap.error('informe um arquivo e um limite de 1 a 10000 linhas')
    if not a.arquivo.is_file():
        ap.error('o caminho deve apontar a um arquivo regular')
    with a.arquivo.open(encoding='utf-8', errors='replace') as fd:
        print(json.dumps(summarize(collections.deque(fd, maxlen=a.limite)), ensure_ascii=False))

if __name__=='__main__':
    main()
