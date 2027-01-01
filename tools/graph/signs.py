"""signs3.bin: jelzőlámpás kereszteződések (1), vasúti átjárók (2), parkolók (3) és pihenőhelyek tankolással (4), sebességmérő kamerák (5). Gzip, big-endian: 'ENRS', verzió, darab; fajta (uint8), x, z (int32, 0,1 m), irány (int16, fok, -1: mindkettő)."""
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
# a kereszteződések jelzői: a 19. bit szerint látszanak-e, és melyik lámpakészlettel
S=json.load(gzip.open('Signals.json.gz','rt'))
CH='\x000123456789abcdefghijklmnopqrstuvwxyz_'
def name(h):
    v=int(h,16)&(2**63-1); t=''
    while v: t+=CH[v%38]; v//=38
    return t
kinds=collections.defaultdict(set)
for text in S['definitions'].values():
    for m in re.finditer(r'tr_sem_prof\.(\w+)[\w.]*\s*\{(.*?)\n\}',text,re.S): kinds[m[1]]|=set(re.findall(r'type\[\d*\]:\s*(\w+)',m[2]))
def profiles(it):
    """A ténylegesen megjelenő jelzőkészletek; üres, ha a jelzők ki vannak kapcsolva."""
    j=S['junctions'].get(it['n'][0])
    if not j or not int(j[2],16)>>19&1 or not DEFS[it['p']]['semaphores']: return set()
    if int(j[3],16): return {name(j[3])}
    return {name(q['profile']) for q in S['lamps'].get(it['p'],{}).get('semaphores',[])}
def is_light(it,prof):
    if any('traffic_light' in t for p in prof for t in kinds[p]): return True
    # a cr_ és cross_tram készletek kereszteződések lámpái akkor is, ha a fajtát nem írják ki
    if any(re.match(r'cr_|cross_tram',p) for p in prof): return True
    # a készlet csak az ütemezést adja, a lámpafajtát a kereszteződés mintája
    return bool(prof) and any(q['type'] in (2,3,4,7) for q in DEFS[it['p']]['semaphores'])
out=[]; lit=[]
def add(kind,p,gap):
    if not any(k==kind and math.dist(p,q)<gap for k,q in out): out.append((kind,p))
names=collections.Counter(); used=collections.Counter(); other=collections.Counter(); off=collections.Counter()
for it in d['prefabs']:
    if it.get('hidden'): continue
    f=DEFS[it['p']]['file']; prof=profiles(it)
    crossing=is_crossing(f) or any(p.startswith('crossing') for p in prof)
    light=not crossing and is_light(it,prof)
    if not crossing and not light:
        if prof: other.update((p,f.split('/')[1]) for p in prof)
        continue
    p=middle(it)
    if not on_road(p,16 if crossing else 40): off[crossing]+=1; continue
    if crossing: names[f.split('/')[-1]]+=1; add(2,p,25)
    else: used.update(prof); lit.append(p); add(1,p,40)
print('átjáró/lámpa út nélkül',dict(off))
if '-v' in sys.argv: print(names); print('lámpakészletek',used.most_common(80)); print('nem lámpa',other.most_common(60))
# parkolók: a játék parkolóhelyei a térképikonok listájából; ahol üzemanyag is van, az pihenőhely
b=open('build.py').read(); exec(b[b.index('# 0. a játékos'):b.index("before=(len")])   # hiányzó DLC-k (owned)
O=[o for o in json.load(open('Overlays.json',encoding='utf-8-sig')) if owned({'dlc':o['DlcGuard']})]
garage=[N[it['n'][0]][:2] for it in d['prefabs'] if 'garage_player' in DEFS[it['p']]['file']]
def road_within(p,r):
    k=int(r//20)+1; a,b=int(p[0]//20),int(p[1]//20)
    return any(math.dist(p,q)<r for x in range(-k,k+1) for y in range(-k,k+1) for q in near.get((a+x,b+y),()))
def group(points,r):
    """Egymáshoz közeli helyek egy jelöléssé; az út két oldala külön marad."""
    left=list(points); res=[]
    while left:
        g=[left.pop()]
        grow=True
        while grow:
            grow=[p for p in left if any(math.dist(p,q)<r for q in g) and math.dist(p,g[0])<2*r]
            g+=grow; left=[p for p in left if p not in grow]
        res.append((sum(p[0] for p in g)/len(g),sum(p[1] for p in g)/len(g)))
    return res
pos=lambda t:[(o['X'],o['Y']) for o in O if o['Type']==t]
park=[p for p in dict.fromkeys(pos('Parking')) if not any(math.dist(p,g)<70 for g in garage) and road_within(p,150)]
fuel=[p for p in pos('Fuel') if not any(math.dist(p,g)<45 for g in pos('Garage'))]; rest=0
for p in group(park,60):
    f=any(math.dist(p,q)<170 for q in fuel); rest+=f; out.append((4 if f else 3,p))
print('parkolóhely',len(pos('Parking')),'elérhető',len(park),'pihenőhely',rest)
c=collections.Counter(k for k,_ in out); print(dict(c))
# sebességmérő kamerák: a játék táblaként helyezi le őket; a figyelmeztető táblák és a díszkamerák kimaradnak
CS=json.load(gzip.open('Cameras.json.gz','rt')); models={}
for f,v in CS['definitions'].items():
    if not f.startswith('sign.'): continue
    for m in re.finditer(r'sign_model\s*:\s*([\w.]+)\s*\{(.*?)\n\}',v,re.S):
        x=re.search(r'model_desc:\s*"([^"]+)"',m[2]); models[m[1].split('.')[-1]]=(x[1] if x else '','dynamic: true' in m[2])
def device(k):
    path,moving=models.get(k,('',True)); n=path.rpartition('/')[2]
    if not re.search(r'speed_?(and_traffic_)?camera',n) or 'sign' in n: return False
    if '/speedcamera/' in path: return '/sign/' not in path
    return not moving and re.search(r'/sign/traffic/(ch|gr|blkw)/',path) is not None
lanes=collections.defaultdict(list)
for a,b,p,k in E:
    if k in (3,4): continue
    for u,v in zip(p,p[1:]):
        L=math.dist(u,v)
        if L<.05: continue
        n=max(1,int(L/3))
        for i in range(n):
            q=(u[0]+(v[0]-u[0])*(i+.5)/n,u[1]+(v[1]-u[1])*(i+.5)/n); lanes[(int(q[0]//30),int(q[1]//30))].append((q,(v[0]-u[0])/L,(v[1]-u[1])/L))
found=[]; lost=0
for t in CS['things']:
    if t[0]!='sign' or not t[4] or not device(t[1][0]): continue
    q=t[4][0]; p=(q[0],q[2]); c=(int(p[0]//30),int(p[1]//30))
    near_=min(((math.dist(p,l[0]),l) for a in(-1,0,1) for b in(-1,0,1) for l in lanes.get((c[0]+a,c[1]+b),())),key=lambda x:x[0],default=(99,None))
    if near_[0]>30: lost+=1; continue
    _,(at,dx,dz)=near_; fx,fz=fwd(q[3:7])
    found.append((t[1][0],p,near_[0],at,dx,dz,math.atan2(fx*dz-fz*dx,fx*dx+fz*dz)))
# a típus szokásos elfordulása a sávhoz képest; aki ettől eltér, annál nem tudjuk biztosan az irányt
usual={}
for k in {c[0] for c in found}:
    r=[c[6] for c in found if c[0]==k]
    usual[k]=max(r,key=lambda a:sum(math.cos(a-b)>.5 for b in r))
CAM=[]; both=0
for k,p,far,at,dx,dz,rel in sorted(found):
    h=round(math.degrees(math.atan2(dx,-dz)))%360 if math.cos(rel-usual[k])>.5 else -1
    if far>9: p=at          # az alkalmazás 14 m-en belül keresi az utat
    if any(math.dist(p,o)<40 and (h==g or -1 not in (h,g) and math.cos(math.radians(h-g))>.7) for _,o,g in CAM): continue
    both+=h<0; CAM.append((5,p,h))
print('kamera',len(found),'jelölés',len(CAM),'bizonytalan irány',both,'út nélkül',lost)
raw=b'ENRS'+struct.pack('>ii',2,len(out)+len(CAM))+b''.join(struct.pack('>Biih',k,round(p[0]*10),round(p[1]*10),h) for k,p,h in [(k,p,-1) for k,p in out]+CAM)
with gzip.open('signs3.bin','wb') as f: f.write(raw)
