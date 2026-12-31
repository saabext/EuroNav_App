"""signs.bin: jelzőlámpás kereszteződések (1) és vasúti átjárók (2). Gzip, big-endian: 'ENRS', verzió, darab; fajta (uint8), x, z (int32, 0,1 m)."""
exec(open('geo.py').read())
import os,re,struct,pickle,sys
RAIL=re.compile(r'level_cross|_x_rail|rail\d?_x_r|_rail(_\d.*|_mirrored|_\dm_offset)?\.ppd$')
def is_crossing(f): f=f.split('/')[-2]+'/'+f.split('/')[-1]; return bool(RAIL.search(f)) and 'fork' not in f
V,E=pickle.load(open('graph.pkl','rb'))
near=collections.defaultdict(list)
for a,b,p,k in E:
    if k in (3,4): continue
    for u,v in zip(p,p[1:]):
        n=max(1,int(math.dist(u,v)/8))
        for i in range(n+1):
            q=(u[0]+(v[0]-u[0])*i/n,u[1]+(v[1]-u[1])*i/n); near[(int(q[0]//20),int(q[1]//20))].append(q)
def on_road(p,r): return any(math.dist(p,q)<r for a in(-1,0,1) for b in(-1,0,1) for q in near.get((int(p[0]//20)+a,int(p[1]//20)+b),()))
def middle(it):
    df,pt,_=prefab_xf(it); s=[x['pos'] for x in df['semaphores']] or [x['pos'] for x in df['nodes']]
    xs=[p[0] for p in s]; zs=[p[2] for p in s]
    return pt((min(xs)+max(xs))/2,(min(zs)+max(zs))/2)
out=[]
def add(kind,p,gap):
    if not any(k==kind and math.dist(p,q)<gap for k,q in out): out.append((kind,p))
names=collections.Counter(); off=0
for it in d['prefabs']:
    f=DEFS[it['p']]['file']
    if it.get('hidden') or not is_crossing(f): continue
    p=middle(it)
    if not on_road(p,16): off+=1; continue
    names[f.split('/')[-1]]+=1; add(2,p,25)
print('átjáró',len(out),'út nélkül',off,'mintafajta',len(names))
if '-v' in sys.argv: print(names)
if os.path.exists('Signals.json.gz'):
    S=json.load(gzip.open('Signals.json.gz','rt'))
    LAMP=re.compile(os.environ.get('LAMP','.'))
    for it in d['prefabs']:
        x=DEFS[it['p']]; prof=S['signals'].get(it['n'][0])
        if it.get('hidden') or not prof or not x['semaphores'] or is_crossing(x['file']): continue
        if re.search(r'tollgate|border_crossing|gas_|/gate/|service|depot|port',x['file']) or not LAMP.search(prof): continue
        p=middle(it)
        if on_road(p,40): add(1,p,30)
c=collections.Counter(k for k,_ in out); print(dict(c))
raw=b'ENRS'+struct.pack('>ii',1,len(out))+b''.join(struct.pack('>Bii',k,round(p[0]*10),round(p[1]*10)) for k,p in out)
with gzip.open('signs.bin','wb') as f: f.write(raw)
