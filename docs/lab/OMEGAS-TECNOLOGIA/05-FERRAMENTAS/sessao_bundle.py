#!/usr/bin/env python3
"""Create reproducible read-only bundles from collector NDJSON logs."""
import hashlib, json, re, sys
from pathlib import Path

PREFIX = re.compile(r'^\d+\s+(\{.*\})\s*$')

def records(path):
    with Path(path).open(encoding='utf-8', errors='replace') as f:
        for line in f:
            s=line.strip()
            if not s: continue
            m=PREFIX.match(s)
            if m: s=m.group(1)
            try:
                x=json.loads(s)
                if not isinstance(x,dict): raise ValueError('record not object')
                yield x, None
            except (ValueError, json.JSONDecodeError): yield None, 'invalid'

def canon(x): return json.dumps(x,ensure_ascii=False,sort_keys=True,separators=(',',':'))+'\n'
def classify(x):
    k=x.get('k'); d=x.get('d')
    if not isinstance(d,dict): return None,None
    if k=='mp48':
        t,h=d.get('monoNs'),d.get('hex')
        if not isinstance(t,int) or not isinstance(h,str) or not re.fullmatch(r'[0-9a-fA-F]{68}',h): return None,None
        return k,t
    if k=='obd':
        t=d.get('midNs',d.get('monoNs'))
        if not isinstance(t,int): return None,None
        return k,t
    if k=='obd_state': return k,d.get('monoNs') if isinstance(d.get('monoNs'),int) else canon(x)
    return None,None

def sha(p): return hashlib.sha256(Path(p).read_bytes()).hexdigest()
def build(inputs,out):
    out=Path(out); raw=out/'raw'; raw.mkdir(parents=True,exist_ok=True)
    rows={'mp48':{},'obd':{},'obd_state':{}}; invalid=0; real=False
    for src in inputs:
        for x,err in records(src):
            if err: invalid+=1; continue
            k,t=classify(x)
            if not k: invalid+=1; continue
            if k=='obd' and isinstance(x['d'].get('wall'),int): real=True
            # A batch shares midNs across PIDs; preserve each PID in that batch.
            key=(t,x['d'].get('pid')) if k=='obd' else t
            rows[k].setdefault(key,x)
    for k in ('mp48','obd'):
        vals=sorted(rows[k].values(),key=lambda x:(x['d'].get('midNs',x['d'].get('monoNs',0)),x['d'].get('pid',''),canon(x)))
        (raw/(k+'.ndjson')).write_text(''.join(map(canon,vals)),encoding='utf-8')
    times=sorted(t for t in rows['mp48'] if isinstance(t,int)); gaps=[b-a for a,b in zip(times,times[1:]) if b-a>500_000_000]
    meta={'format_version':1,'input_format':'collector-ndjson-v1','counts':{k:len(v) for k,v in rows.items()}|{'invalid':invalid},'invalid_lines':invalid,
      'start_mono_ns':min(times) if times else None,'end_mono_ns':max(times) if times else None,'mp48_gaps_over_0_5s':len(gaps),
      'mp48_largest_gap_ns':max(gaps) if gaps else 0,'mp48_rate_hz':round((len(times)-1)*1e9/(times[-1]-times[0]),3) if len(times)>1 and times[-1]>times[0] else 0,
      'real_time_available':real,'warning':None if real else 'Hora real indisponivel; apenas relogio monotonico.'}
    (out/'meta.json').write_text(json.dumps(meta,ensure_ascii=False,indent=2,sort_keys=True)+'\n',encoding='utf-8')
    files=[raw/'mp48.ndjson',raw/'obd.ndjson',out/'meta.json']
    (out/'MANIFESTO.sha256').write_text(''.join(f'{sha(p)}  {p.relative_to(out).as_posix()}\n' for p in files),encoding='ascii')
    return meta

def main(a):
    if len(a)<3: print('uso: sessao_bundle.py <entrada...> <saida>',file=sys.stderr); return 2
    try: m=build(a[1:-1],a[-1]); print(f"OK mp48={m['counts']['mp48']} obd={m['counts']['obd']} invalidas={m['invalid_lines']}"); return 0
    except (OSError,ValueError) as e: print('FALHA:',e,file=sys.stderr); return 1
if __name__=='__main__': raise SystemExit(main(sys.argv))
