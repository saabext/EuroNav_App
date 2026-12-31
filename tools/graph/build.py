from geo import *
import pickle,time,heapq
import turns
def side_dir(r_look): pass
def vehicle(l): return 'road.' in l or 'slow_road' in l or 'no_vehicles' in l  # no_vehicles: csak gépi forgalom nincs rajta
def key_grid(p): return (int(p[0]//2),int(p[1]//2))
# 0. a játékos elől elzárt részek kihagyása
# A térképen rejtett utak díszletek (AI-forgalom, lezárt ágak), a DLC-hez kötöttek a DLC nélkül le vannak zárva.
_c=json.load(open('Cities.json')); _land={c['Country'].lower() for c in _c}; _city={c['Name'] for c in _c}
has={'blke':bool(_land&{'romania','bulgaria','turkey'}), 'blkw':bool(_land&{'croatia','slovenia','serbia'}),
     'iberia':bool(_land&{'spain','portugal'}), 'greece':'greece' in _land, 'polar':bool(_city&{'Tromsø','Rovaniemi','Alta','Kiruna'}),
     'iceland':'iceland' in _land, 'russia':False, 'it':'italy' in _land, 'fr':'Paris' in _city, 'balt':'estonia' in _land,
     'east':'poland' in _land, 'north':'norway' in _land}
GUARDS={1:'east',2:'north',3:'fr',4:'it',5:'fr it',6:'balt',7:'balt east',8:'balt north',9:'blke',10:'blke east',11:'iberia',
        12:'iberia fr',13:'russia',14:'balt russia',16:'blkw',17:'blkw east',18:'blkw blke',20:'greece',21:'greece blke',
        22:'greece blkw',23:'polar',24:'polar balt',25:'polar north',26:'iceland',27:'iceland polar'}
owned=lambda x: all(has[g] for g in GUARDS.get(x.get('dlc',0),'').split())
print('hiányzó DLC-k:',[k for k,v in has.items() if not v])
before=(len(d['roads']),len(d['prefabs']))
d['roads']=[r for r in d['roads'] if not r.get('hidden') and owned(r)]
_vis={u for r in d['roads'] for u in (r['s'],r['e'])}
d['prefabs']=[p for p in d['prefabs'] if owned(p) and (not p.get('hidden') or sum(u in _vis for u in p['n'])>=2)]
print('szűrés',before,'->',(len(d['roads']),len(d['prefabs'])))
# 1. prefab ívek világkoordinátában + csomóponti portok
prefs=[]; ends=collections.defaultdict(list)
for it in d['prefabs']:
    df,pt,vec=prefab_xf(it); K=len(df['nodes'])
    if len(it['n'])!=K or not df['curves']: continue
    pts=[curve_pts(df,pt,vec,c) for c in df['curves']]
    ports=[]  # (curve, 0=eleje|1=vége, node uid)
    for k,u in enumerate(it['n']):
        pn=df['nodes'][(it['o']+k)%K]
        for key,side in (('in',0),('out',1)):
            for ci in pn[key]:
                if ci>=0:
                    ports.append((ci,side,u)); ends[u].append((pts[ci][0 if side==0 else -1],'start' if side==0 else 'end'))
    prefs.append((df,pts,ports,it))
# 2. útkinézetenként a tényleges sávpozíciók a kereszteződés-ívekből
samples=collections.defaultdict(collections.Counter)
centers=[]
for r in d['roads']:
    c=road_center(r); centers.append(c)
    for idx,u,at in ((0,r['s'],'s'),(-1,r['e'],'e')):
        p,t=c[idx]
        for q,kind in ends.get(u,()):
            lat=-(q[0]-p[0])*t[1]+(q[1]-p[1])*t[0]; lon=(q[0]-p[0])*t[0]+(q[1]-p[1])*t[1]
            if abs(lon)<1 and abs(lat)<60:
                fw=(at=='s')==(kind=='end')
                samples[r['l']][(round(lat*4)/4,fw)]+=1
# oldaltávolságok útkinézetenként (irányfüggetlenül: az Egyesült Királyságban tükrözött a forgalom)
lanes={}; hand_needed={}; learned=fallback=0
for l,lk in LOOKS.items():
    nr=sum(map(vehicle,lk['right'])); nl=sum(map(vehicle,lk['left']))
    if not nl+nr: lanes[l]=[]; continue
    abscnt=collections.Counter(); signed=collections.Counter()
    for (lat,fw),c in samples[l].items(): abscnt[abs(lat)]+=c; signed[lat]+=c
    if nl and nr:
        top=[x for x,c in abscnt.most_common(max(nl,nr)) if c>=max(1,abscnt.most_common(1)[0][1]*0.1)]
        if len(top)==max(nl,nr): top.sort(); learned+=1
        else: top=[lk['offset']/2+LANE/2+LANE*i for i in range(max(nl,nr))]; fallback+=1
        lanes[l]=[(x,True) for x in top[:nr]]+[(-x,False) for x in top[:nl]]; hand_needed[l]=True
    else:
        n=nl+nr
        top=[x for x,c in signed.most_common(n) if c>=max(1,signed.most_common(1)[0][1]*0.1)]
        if len(top)!=n: top=[-LANE*math.ceil(n/2)+LANE/2+LANE*i for i in range(n)]; fallback+=1
        else: learned+=1
        lanes[l]=[(x,True) for x in top]
print('sávkiosztás: mért',learned,'képlet',fallback)
# menetoldal útszakaszonként (+1 jobbra tartás, -1 balra): a csatlakozó kereszteződés-ívek döntik el
hand=[0]*len(d['roads']); atnode=collections.defaultdict(list)
for ri,(r,c) in enumerate(zip(d['roads'],centers)):
    atnode[r['s']].append(ri); atnode[r['e']].append(ri)
    if not hand_needed.get(r['l']): continue
    vote=0
    for idx,u,at in ((0,r['s'],'s'),(-1,r['e'],'e')):
        p,t=c[idx]
        for q,kind in ends.get(u,()):
            lat=-(q[0]-p[0])*t[1]+(q[1]-p[1])*t[0]; lon=(q[0]-p[0])*t[0]+(q[1]-p[1])*t[1]
            if abs(lon)<1 and any(abs(abs(lat)-abs(x))<.6 for x,_ in lanes[r['l']]):
                vote+=(1 if lat>0 else -1)*(1 if (at=='s')==(kind=='end') else -1)
    if vote: hand[ri]=1 if vote>0 else -1
# továbbterjesztés a szomszédos szakaszokra (azonos csomóponton végződik-kezdődik: ugyanaz az oldal)
todo=collections.deque(i for i,h in enumerate(hand) if h)
while todo:
    i=todo.popleft(); r=d['roads'][i]
    for u in (r['s'],r['e']):
        for j in atnode[u]:
            if not hand[j] and hand_needed.get(d['roads'][j]['l']): hand[j]=hand[i]; todo.append(j)
print('menetoldal:',collections.Counter(hand))
# 3. gráf
V=[]; E=[]; APP=[]; RING={}; _shared=collections.Counter(u for p in d['prefabs'] if DEFS[p['p']]['curves'] or not p.get('hidden') for u in p['n'])  # E: (a,b,pontok,fajta)  0=útsáv 1=kereszteződés
portgrid=collections.defaultdict(list)
def vert(p):
    V.append(p); return len(V)-1
def port(uid,p,tol=1.5):
    best=None
    for v in portgrid[uid]:
        dd=math.dist(V[v],p)
        if dd<tol and (best is None or dd<best[0]): best=(dd,v)
    if best: return best[1]
    v=vert(p); portgrid[uid].append(v); return v
for df,pts,ports,it in prefs:
    n=len(df['curves']); par=list(range(2*n))
    def find(a):
        while par[a]!=a: par[a]=par[par[a]]; a=par[a]
        return a
    for i,c in enumerate(df['curves']):
        for j in c['next']:
            if 0<=j<n: par[find(2*i+1)]=find(2*j)
    vid={}
    for ci,side,u in ports:
        g=find(2*ci+side)
        if g not in vid: vid[g]=port(u,pts[ci][0 if side==0 else -1])
    for i in range(n):
        vs=[]
        for side in (0,1):
            g=find(2*i+side)
            if g not in vid: vid[g]=vert(pts[i][0 if side==0 else -1])
            vs.append(vid[g])
        E.append((vs[0],vs[1],pts[i],1))
    # megközelítések: honnan, melyik sávból, merre
    nodes=df['nodes']; K=len(nodes); uid=[None]*K
    for k,u in enumerate(it['n']): uid[(it['o']+k)%K]=u
    outnode={ci:k for k,pn in enumerate(nodes) for ci in pn['out'] if ci>=0}
    if it['p'] not in RING: RING[it['p']]='round' in df['file'] and turns.has_ring(df['curves'])
    for k,pn in enumerate(nodes):
        ent=[ci for ci in pn['in'] if ci>=0]
        if not ent: continue
        r=turns.approach(df['curves'],pts,[(vid[find(2*ci)],ci) for ci in ent],outnode,
                         lambda x: uid[x] in _vis or _shared[uid[x]]>1, RING[it['p']])
        if not r: continue
        lanes_,exits_=r
        # sávok balról jobbra
        p0,p1=pts[ent[0]][0],pts[ent[0]][1]; t=(p1[0]-p0[0],p1[1]-p0[1])
        merged={}
        for v,ci,m in lanes_: merged[v]=merged.get(v,0)|m
        ls=sorted(merged.items(),key=lambda q:-(V[q[0]][0]-p0[0])*t[1]+(V[q[0]][1]-p0[1])*t[0])
        ex=[(a,no,ang,off,sorted({vid[find(2*ci+1)] for ci in nodes[kk]['out'] if ci>=0})) for kk,a,no,ang,off in exits_]
        APP.append((ls,ex))
for ri,(r,c) in enumerate(zip(d['roads'],centers)):
    h=hand[ri] or 1
    private=all('no_vehicles' in x for x in LOOKS[r['l']]['left']+LOOKS[r['l']]['right'])
    ln=[(x*h if hand_needed.get(r['l']) else x,f) for x,f in lanes[r['l']]]
    for fw in (True,False):
        lats=sorted(x for x,f in ln if f==fw)
        if not lats: continue
        u0,u1=(r['s'],r['e']) if fw else (r['e'],r['s'])
        cc=c if fw else c[::-1]
        def lane_pts(a,b):  # a: kezdő, b: vég oldalirányú pozíció; sávváltás a középső szakaszon
            out=[]; m=len(cc)-1
            for k,(p,t) in enumerate(cc):
                u=k/m; w=min(1,max(0,(u-.25)/.5)); o=a+(b-a)*w*w*(3-2*w)
                if not fw: t=(t[0],t[1])
                out.append((p[0]-t[1]*o,p[1]+t[0]*o))
            return out
        for i,a in enumerate(lats):
            for j,b in enumerate(lats):
                if abs(i-j)>1: continue
                pts=lane_pts(a,b)
                E.append((port(u0,pts[0]),port(u1,pts[-1]),pts,5 if private else 0 if i==j else 2))
# 4. egy sávnyi elcsúszások áthidalása ugyanazon a csomóponton, menetirány szerint
out=collections.defaultdict(list); inn=collections.defaultdict(list)
def hdg(a,b):
    h=math.dist(a,b) or 1; return ((b[0]-a[0])/h,(b[1]-a[1])/h)
for a,b,p,k in E:
    out[a].append(hdg(p[0],p[1])); inn[b].append(hdg(p[-2],p[-1]))
added=0
for uid,vs in portgrid.items():
    for v in vs:
        for mine,other,isend in ((inn,out,True),(out,inn,False)):
            if v in mine and v not in other:   # zsákutca (isend) vagy forrás nélküli kezdet
                best=None
                for w in vs:
                    if w!=v and w in other and math.dist(V[v],V[w])<11 and any(x[0]*y[0]+x[1]*y[1]>.7 for x in mine[v] for y in other[w]):
                        dd=math.dist(V[v],V[w])
                        if best is None or dd<best[0]: best=(dd,w)
                if best:
                    a,b=(v,best[1]) if isend else (best[1],v)
                    E.append((a,b,[V[a],V[b]],2)); added+=1
print('áthidalás',added,'csúcs',len(V),'él',len(E))
# 5. megfordulás a valódi zsákutcák végén (telephely, kikötő); lezárt kereszteződés-ágban és autópályán nem
motorway=lambda r: any('motorway' in x for x in LOOKS[r['l']]['left']+LOOKS[r['l']]['right'])
slow_end={u for r in d['roads'] if not motorway(r) for u in (r['s'],r['e'])}
hasout={e[0] for e in E}; hasin={e[1] for e in E}
road_in={e[1] for e in E if e[3]!=1}; road_out={e[0] for e in E if e[3]!=1}
turns=0
for uid,vs in portgrid.items():
    if uid not in slow_end: continue
    ends_=[v for v in vs if v in road_in and v not in hasout]
    starts_=[v for v in vs if v in road_out and v not in hasin]
    if ends_ and starts_:
        a,b=min(((a,b) for a in ends_ for b in starts_),key=lambda q:math.dist(V[q[0]],V[q[1]]))
        E.append((a,b,[V[a],V[b]],4)); turns+=1
print('megfordulók',turns)
pickle.dump((dict(portgrid),lanes),open("ports.pkl","wb"),4)
print('megközelítések',len(APP),'körforgalom-minták',sum(RING.values()))
pickle.dump(APP,open('app.pkl','wb'),4)
pickle.dump((V,E),open('graph.pkl','wb'),4)
