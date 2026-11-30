#!/usr/bin/env python3
"""Check bundle hashes and recalculate selected statistics from raw records."""
import hashlib,json,statistics,sys
from pathlib import Path

def load(path): return [json.loads(x) for x in Path(path).read_text(encoding='utf-8').splitlines() if x]
def summary(xs): return {'min':min(xs) if xs else None,'median':statistics.median(xs) if xs else None,'max':max(xs) if xs else None}
def replay(bundle):
    b=Path(bundle); manifest={}
    for line in (b/'MANIFESTO.sha256').read_text(encoding='ascii').splitlines():
        h,n=line.split('  ',1); manifest[n]=h
    for n,h in manifest.items():
        if hashlib.sha256((b/n).read_bytes()).hexdigest()!=h: raise ValueError('checksum invalido: '+n)
    meta=json.loads((b/'meta.json').read_text(encoding='utf-8')); mp=load(b/'raw/mp48.ndjson'); obd=load(b/'raw/obd.ndjson')
    counts={'mp48':len(mp),'obd':len(obd)}
    for k,n in counts.items():
        if meta['counts'].get(k)!=n: raise ValueError('contagem divergente: '+k)
    rpm=[]; maps=[]
    for x in obd:
        d=x['d']
        try:
            if d.get('name')=='rpm' or d.get('pid')=='010C': rpm.append(float(d['value']))
            if d.get('name')=='mapKpa' or d.get('pid')=='010B': maps.append(float(d['value']))
        except (KeyError,TypeError,ValueError): pass
    pulse=[]; request=[]
    for x in mp:
        raw=bytes.fromhex(x['d']['hex'])
        if len(raw)!=34: raise ValueError('MP48 hex nao tem 34 bytes')
        pulse.append(int.from_bytes(raw[6:8],'little')*0.00256); request.append(int.from_bytes(raw[8:10],'little')*0.00256)
    return counts,{'rpm':summary(rpm),'map_kpa':summary(maps),'fuel_pulse_ms':summary(pulse),'fuel_request_ms':summary(request)}
def main(a):
    if len(a)!=2: print('uso: replay.py <bundle>',file=sys.stderr); return 2
    try:
        n,s=replay(a[1]); print('OK n='+json.dumps(n,sort_keys=True))
        for k,v in s.items(): print(k+'='+json.dumps(v,sort_keys=True))
        return 0
    except (OSError,ValueError,KeyError,json.JSONDecodeError) as e: print('FALHA:',e,file=sys.stderr); return 1
if __name__=='__main__': raise SystemExit(main(sys.argv))
