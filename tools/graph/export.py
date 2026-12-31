"""A graph.pkl-ből tömör route2.bin készül az alkalmazásnak (gzip, big-endian).
Fejléc: 'ENRG', verzió, csúcsszám, élszám, belső pontok száma.
Csúcs x,z (int32, 0,1 egység), csúcsjelző (1 = fő hálózat), élek: honnan, hova (int32), költség (float32),
jelző (1 = komp, 2 = megfordulás), belső pontok száma (uint16); a belső pontok (int32 párok);
végül a kereszteződés-megközelítések: sávok (csúcs, elérhető kijáratok bitjei) és kijáratok (turns.py szerinti utasítás,
körforgalmi kijáratszám, szög, elágazás távolsága, csúcsok)."""
import pickle,math,collections,json,gzip,struct,sys
from array import array
V,E=pickle.load(open('graph.pkl','rb')); APP=pickle.load(open('app.pkl','rb'))
keep_v={v for ls,ex in APP for v,_ in ls}|{v for ls,ex in APP for e in ex for v in e[4]}
d=json.load(gzip.open('RoadData.json.gz','rt'))
def plen(p): return sum(math.dist(a,b) for a,b in zip(p,p[1:]))
# él: [honnan, hova, pontok, költség, komp]
E=[[a,b,p,plen(p)+{2:8,4:600}.get(k,0),1 if k==3 else 2 if k==4 else 0] for a,b,p,k in E if a!=b or plen(p)>2]
def scc(n,adj):
    idx=[0]*n;low=[0]*n;on=bytearray(n);st=[];comp=[-1]*n;c=0;t=1
    for s in range(n):
        if idx[s]: continue
        work=[(s,0)]
        while work:
            v,i=work.pop()
            if i==0: idx[v]=low[v]=t;t+=1;st.append(v);on[v]=1
            rec=False
            av=adj[v]
            for j in range(i,len(av)):
                w=av[j]
                if not idx[w]: work.append((v,j+1));work.append((w,0));rec=True;break
                elif on[w] and low[v]>low[w]: low[v]=low[w]
            if rec: continue
            if low[v]==idx[v]:
                while True:
                    w=st.pop();on[w]=0;comp[w]=c
                    if w==v: break
                c+=1
            if work:
                u=work[-1][0]
                if low[v]<low[u]: low[u]=low[v]
    return comp
def adjacency():
    out=[[] for _ in V]; inn=[[] for _ in V]
    for a,b,*_ in E: out[a].append(b); inn[b].append(a)
    return out,inn
out,inn=adjacency()
comp=scc(len(V),out); size=collections.Counter(comp)
# kompok: mindkét kikötőnél a közeli, jelentős úthálózat-részek legközelebbi pontja
grid=collections.defaultdict(list)
for v,p in enumerate(V):
    if size[comp[v]]>1000: grid[(int(p[0]//500),int(p[1]//500))].append(v)
def port_vertices(p):
    """A legközelebbi jelentős hálózatrész csúcsai a kikötőnél: minden irányú sáv, hogy ne kelljen visszafordulni."""
    near=[]
    x,z=int(p[0]//500),int(p[1]//500)
    for dx in (-2,-1,0,1,2):
        for dz in (-2,-1,0,1,2):
            near+=[(math.dist(V[v],p),v) for v in grid.get((x+dx,z+dz),()) if math.dist(V[v],p)<900]
    near.sort()
    return [(q,v) for q,v in near if comp[v]==comp[near[0][1]] and q<near[0][0]+60][:12]
seen=set(); ferries=0
for f in d['ferries']:
    a,b=port_vertices(f['a']),port_vertices(f['b'])
    if not a or not b: print('bekötetlen komp',f); continue
    for A,B in ((a,b),(b,a)):
        for qu,u in A:
            for qw,w in B:
                if (u,w) in seen: continue
                seen.add((u,w)); E.append([u,w,[V[u],V[w]],math.dist(V[u],V[w])+150,1]); ferries+=1
print('komp élek',ferries)
# csak a fő hálózat és ami abból elérhető / abba vezet
out,inn=adjacency()
comp=scc(len(V),out); main=collections.Counter(comp).most_common(1)[0][0]
def reach(adj):
    s=[v for v in range(len(V)) if comp[v]==main]; got=bytearray(len(V))
    for v in s: got[v]=1
    while s:
        v=s.pop()
        for w in adj[v]:
            if not got[w]: got[w]=1; s.append(w)
    return got
fw,bw=reach(out),reach(inn)
E=[e for e in E if (fw[e[0]] or bw[e[0]]) and (fw[e[1]] or bw[e[1]])]
# láncok összevonása (egy be, egy ki)
ine=collections.defaultdict(set); oute=collections.defaultdict(set)
for i,e in enumerate(E): oute[e[0]].add(i); ine[e[1]].add(i)
for v in range(len(V)):
    if v in keep_v: continue
    if len(ine.get(v,()))==1 and len(oute.get(v,()))==1:
        i=next(iter(ine[v])); j=next(iter(oute[v]))
        if i==j or E[i][4] or E[j][4] or E[i][0]==E[j][1]: continue
        a,b=E[i],E[j]
        a[2]=a[2]+b[2][1:]; a[3]+=b[3]
        ine[b[1]].discard(j); ine[b[1]].add(i); a[1]=b[1]
        E[j]=None; del ine[v]; del oute[v]
E=[e for e in E if e]
def simplify(p,tol=0.35):
    keep=bytearray(len(p)); keep[0]=keep[-1]=1; st=[(0,len(p)-1)]
    while st:
        a,b=st.pop(); ax,az=p[a]; bx,bz=p[b]; dx,dz=bx-ax,bz-az; L=dx*dx+dz*dz
        best,bi=tol,None
        for i in range(a+1,b):
            x,z=p[i]
            t=max(0,min(1,((x-ax)*dx+(z-az)*dz)/L)) if L else 0
            dd=math.hypot(x-ax-t*dx,z-az-t*dz)
            if dd>best: best,bi=dd,i
        if bi is not None: keep[bi]=1; st+=[(a,bi),(bi,b)]
    return [q for q,k in zip(p,keep) if k]
used={}
def vid(v):
    if v not in used: used[v]=len(used)
    return used[v]
rows=[(vid(a),vid(b),simplify(p),c,f) for a,b,p,c,f in E]
order=sorted(used,key=used.get)
def be(a):
    if sys.byteorder=='little': a.byteswap()
    return a.tobytes()
inner=array('i'); edges=bytearray()
for a,b,p,c,f in rows:
    mid=p[1:-1][:65535]
    for x,z in mid: inner.append(round(x*10)); inner.append(round(z*10))
    edges+=struct.pack('>iifBH',a,b,c,f,len(mid))
vx=array('i')
for v in order: vx.append(round(V[v][0]*10)); vx.append(round(V[v][1]*10))
flags=bytes(1 if comp[v]==main else 0 for v in order)
npts=len(inner)//2
def app_bytes():
    out=bytearray(); n=0
    for ls,ex in APP:
        if not any(v in used for v,_ in ls): continue
        n+=1; out+=struct.pack('>BB',len(ls),len(ex))
        for v,m in ls: out+=struct.pack('>iH',used.get(v,-1),m)
        for a,no,ang,off,vs in ex:
            vs=[used[v] for v in vs if v in used]
            out+=struct.pack('>BBhfB',a,no,ang,off,len(vs))+b''.join(struct.pack('>i',v) for v in vs)
    print('megközelítés',n)
    return struct.pack('>i',n)+bytes(out)
raw=b'ENRG'+struct.pack('>iiii',2,len(order),len(rows),npts)+be(vx)+flags+bytes(edges)+be(inner)+app_bytes()
with gzip.open('route2.bin','wb',6) as f: f.write(raw)
import os
print('csúcs',len(order),'él',len(rows),'pont',npts,'nyers MB',len(raw)/1e6,'tömörítve MB',os.path.getsize('route2.bin')/1e6,'fő hálózat',sum(flags)/len(flags))
