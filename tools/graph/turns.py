"""Kereszteződés-megközelítések: sávok, kijáratok és a hozzájuk tartozó utasítás."""
import math,heapq
STRAIGHT,SLIGHT_L,LEFT,SHARP_L,SLIGHT_R,RIGHT,SHARP_R,KEEP_L,KEEP_R,EXIT_L,EXIT_R,ROUND,UTURN=range(13)
def heading(a,b): return math.degrees(math.atan2(b[0]-a[0],-(b[1]-a[1])))
def norm(a): return (a+180)%360-180
def has_ring(curves):
    """Irányított kör a sávívek között: körforgalom."""
    state=[0]*len(curves)
    for s in range(len(curves)):
        if state[s]: continue
        st=[(s,0)]; state[s]=1
        while st:
            v,i=st.pop(); nx=curves[v]['next']
            if i<len(nx):
                st.append((v,i+1)); w=nx[i]
                if 0<=w<len(curves):
                    if state[w]==1: return True
                    if state[w]==0: state[w]=1; st.append((w,0))
            else: state[v]=2
    return False
def paths(curves,ci,outnode):
    """ci-ből elérhető kijáratok: csomópont -> (hossz, ívek listája)"""
    best={ci:(curves[ci]['len'],None)}; q=[(curves[ci]['len'],ci)]
    while q:
        c,i=heapq.heappop(q)
        if c>best[i][0]: continue
        for j in curves[i]['next']:
            if 0<=j<len(curves):
                n=c+curves[j]['len']
                if j not in best or n<best[j][0]: best[j]=(n,i); heapq.heappush(q,(n,j))
    res={}
    for j,(c,_) in best.items():
        k=outnode.get(j)
        if k is not None and (k not in res or c<res[k][0]):
            p=[];x=j
            while x is not None: p.append(x); x=best[x][1]
            res[k]=(c,p[::-1])
    return res
def resample(p,step=2.0):
    out=[p[0]]; left=step
    for a,b in zip(p,p[1:]):
        L=math.dist(a,b); pos=0
        while L-pos>=left:
            pos+=left; t=pos/L; out.append((a[0]+(b[0]-a[0])*t,a[1]+(b[1]-a[1])*t)); left=step
        left-=L-pos
    return out
def side(path,ref,limit=6.0):
    """(elválás távolsága, +1 jobbra / -1 balra) a ref útvonalhoz képest"""
    a,b=resample(path),resample(ref)
    start=None
    for i in range(min(len(a),len(b))):
        j=min(range(max(0,i-6),min(len(b),i+7)),key=lambda j:math.dist(a[i],b[j]))
        d=math.dist(a[i],b[j])
        if start is None and d>1.5: start=i
        if d<=1.5: start=None
        if d>limit or i==min(len(a),len(b))-1:
            j0,j1=max(0,j-1),min(len(b)-1,j+1); t=(b[j1][0]-b[j0][0],b[j1][1]-b[j0][1])
            lat=-(a[i][0]-b[j][0])*t[1]+(a[i][1]-b[j][1])*t[0]
            return 2.0*(start if start is not None else 0),(1 if lat>0 else -1)
    return 0.0,1
def approach(curves,pts,entries,outnode,open_exit,ring):
    """entries: [(csúcs, ív)] -> (sávok [(csúcs, maszk)], kijáratok [(node, utasítás, kijáratszám, szög, eltolás)]) vagy None"""
    lanes=[]; every={}; original=set(); closed={}
    for v,ci in entries:
        r=paths(curves,ci,outnode); original|=set(r)
        for k,x in r.items():
            if not open_exit(k) and (k not in closed or x[0]<closed[k][0]): closed[k]=x
        r={k:x for k,x in r.items() if open_exit(k)}
        lanes.append((v,ci,r))
        for k,(c,p) in r.items():
            e=every.setdefault(k,{'len':c,'path':p,'lanes':0}); e['lanes']+=1
            if c<e['len']: e['len'],e['path']=c,p
    if not every: return None
    for k,e in every.items():
        g=[q for n,ci in enumerate(e['path']) for q in (pts[ci] if n==0 else pts[ci][1:])]
        e['pts']=g; e['ang']=norm(heading(g[-2],g[-1])-heading(g[0],g[1]))
    order=sorted(every,key=lambda k:every[k]['len'])
    # a "főirány": az egyenesen továbbvezető kijáratok közül a legtöbb sávos
    ahead=[k for k in every if abs(every[k]['ang'])<30]
    main=max(ahead,key=lambda k:(every[k]['lanes'],-abs(every[k]['ang']))) if ahead else None
    exits=[]
    for k in order:
        e=every[k]; a=e['ang']; no=0; off=0.0
        others=[x for x in every if x!=k]
        if ring:
            act=ROUND; no=order.index(k)+1
        elif k==main:
            act=STRAIGHT
            rivals=[x for x in ahead if x!=k and every[x]['lanes']>=e['lanes']]
            if rivals:  # egyenrangú elágazás
                off,s=side(e['pts'],every[rivals[0]]['pts']); act=KEEP_R if s>0 else KEEP_L
        elif main is not None and (k in ahead or e['len']>150):
            off,s=side(e['pts'],every[main]['pts'])
            equal=every[main]['lanes']<=e['lanes']
            act=(KEEP_R if equal else EXIT_R) if s>0 else (KEEP_L if equal else EXIT_L)
        else:
            m=abs(a); act=(STRAIGHT if m<25 else (SLIGHT_R if a>0 else SLIGHT_L) if m<50 else (RIGHT if a>0 else LEFT) if m<135
                           else (SHARP_R if a>0 else SHARP_L) if m<165 else UTURN)
            if others and act!=STRAIGHT:
                off,_=side(e['pts'],every[min(others,key=lambda x:abs(every[x]['ang']-a))]['pts'])
        exits.append((k,act,min(no,255),round(a),min(off,e['len'])))
    if len(exits)==1 and exits[0][1]==STRAIGHT and closed and any(not r for _,_,r in lanes):
        # a többi sáv lezárt ágba vezet: szólni kell, merre kell tartani
        k=exits[0][0]; path=min(closed.values())[1]
        ref=[q for n,ci in enumerate(path) for q in (pts[ci] if n==0 else pts[ci][1:])]
        if abs(norm(heading(ref[-2],ref[-1])-heading(ref[0],ref[1])))<60:
            off,sd=side(every[k]['pts'],ref); exits[0]=(k,KEEP_R if sd>0 else KEEP_L,0,exits[0][3],off)
    index={x[0]:i for i,x in enumerate(exits[:16])}
    out=[]
    for v,ci,r in lanes: out.append((v,ci,sum(1<<index[k] for k in r if k in index)))
    if len(exits)<2 and all(m for _,_,m in out) and not (len(original)>1 and abs(exits[0][3])>40): return None
    return out,exits[:16]
