"""places.bin: választható célpontok. Gzip, big-endian: 'ENPL', verzió, darab; fajta (uint8), x, z (int32, 0,1 m).
Fajták: 1 szerviz, 2 garázs, 3 üzemanyagkút, 4 kamionkereskedés, 5 munkaközvetítő."""
exec(open('geo.py').read())
import pickle,struct
b=open('build.py').read(); exec(b[b.index('# 0. a játékos'):b.index("before=(len")])
V,E=pickle.load(open('graph.pkl','rb')); near=collections.defaultdict(list)
for a,b_,p,k in E:
    if k in (3,4): continue
    for u,v in zip(p,p[1:]):
        n=max(1,int(math.dist(u,v)/8))
        for i in range(n+1):
            q=(u[0]+(v[0]-u[0])*i/n,u[1]+(v[1]-u[1])*i/n); near[(int(q[0]//50),int(q[1]//50))].append(q)
def gap(p): return min((math.dist(p,q) for a in range(-3,4) for c in range(-3,4) for q in near.get((int(p[0]//50)+a,int(p[1]//50)+c),())),default=999)
def group(points,r):
    left=list(points); res=[]
    while left:
        g=[left.pop()]; grow=True
        while grow:
            grow=[p for p in left if any(math.dist(p,q)<r for q in g) and math.dist(p,g[0])<2*r]
            g+=grow; left=[p for p in left if p not in grow]
        c=(sum(p[0] for p in g)/len(g),sum(p[1] for p in g)/len(g)); res.append(min(g,key=lambda p:math.dist(p,c)))
    return res
O=[o for o in json.load(open('Overlays.json',encoding='utf-8-sig')) if owned({'dlc':o['DlcGuard']}) and not o['IsSecret']]
out=[]
for k,t in enumerate(('Service','Garage','Fuel','TruckDealer','Recruitment'),1):
    at=dict.fromkeys((o['X'],o['Y']) for o in O if o['Type']==t)
    if t=='Fuel':  # a garázsok saját töltője nem nyilvános kút, de ugyanaz az ikonja
        own=[p for p in at if any(math.dist(p,(o['X'],o['Y']))<45 for o in O if o['Type']=='Garage')]
        print('garázs saját töltője, kihagyva',len(own)); at=[p for p in at if p not in own]
    if t=='Service': print('szerviz garázsnál',sum(any(math.dist(p,(o['X'],o['Y']))<45 for o in O if o['Type']=='Garage') for p in at))
    pts=group(at,60 if t=='Fuel' else 30)
    g=[(gap(p),p) for p in pts]; ok=[p for q,p in g if q<120]; s=sorted(q for q,_ in g)
    print(t,len(pts),'úttal',len(ok),'távolság medián',round(s[len(s)//2]),'p90',round(s[int(len(s)*.9)])); out+=[(k,p) for p in sorted(ok)]
with gzip.GzipFile('places.bin','wb',mtime=0) as f:
    f.write(b'ENPL'+struct.pack('>ii',1,len(out))+b''.join(struct.pack('>Bii',k,round(x*10),round(z*10)) for k,(x,z) in out))
