import gzip,json,math,collections
d=json.load(gzip.open('RoadData.json.gz','rt'))
N=d['nodes']; DEFS=d['prefabDefs']; LOOKS=d['roadLooks']
LANE=4.5
def prefab_xf(item):
    df=DEFS[item['p']]; o=df['nodes'][item['o']]; on=N[item['n'][0]]
    rot=on[2]-math.pi-math.atan2(o['dir'][2],o['dir'][0])+math.pi/2
    c,s=math.cos(rot),math.sin(rot); ox,oz=o['pos'][0],o['pos'][2]
    def pt(x,z):
        dx,dz=x-ox,z-oz
        return (on[0]+dx*c-dz*s, on[1]+dx*s+dz*c)
    def vec(x,z): return (x*c-z*s, x*s+z*c)
    return df,pt,vec
def fwd(q):
    w,x,y,z=q
    return (-2*(x*z+w*y), -(1-2*(x*x+y*y)))
def herm(p0,p1,t0,t1,s):
    s2,s3=s*s,s*s*s
    a,b,c,e=2*s3-3*s2+1,-2*s3+3*s2,s3-2*s2+s,s3-s2
    return (a*p0[0]+b*p1[0]+c*t0[0]+e*t1[0], a*p0[1]+b*p1[1]+c*t0[1]+e*t1[1])
def curve_pts(df,pt,vec,c,step=4.0):
    a=(c['a'][0],c['a'][2]); b=(c['b'][0],c['b'][2])
    L=math.dist(a,b); fa,fb=fwd(c['qa']),fwd(c['qb'])
    n=max(2,int(c['len']/step)+1)
    return [pt(*herm(a,b,(fa[0]*L,fa[1]*L),(fb[0]*L,fb[1]*L),i/n)) for i in range(n+1)]
def road_center(r,step=8.0):
    s,e=N[r['s']],N[r['e']]
    L=math.dist(s[:2],e[:2])
    t0=(math.cos(s[2]-math.pi/2)*L, math.sin(s[2]-math.pi/2)*L)
    t1=(math.cos(e[2]-math.pi/2)*L, math.sin(e[2]-math.pi/2)*L)
    n=max(2,int(L/step)+1)
    out=[]
    for i in range(n+1):
        u=i/n
        p=herm(s,e,t0,t1,u)
        q=herm(s,e,t0,t1,min(1,u+1e-3)); q0=herm(s,e,t0,t1,max(0,u-1e-3))
        dx,dz=q[0]-q0[0],q[1]-q0[1]; h=math.hypot(dx,dz) or 1
        out.append((p,(dx/h,dz/h)))
    return out
def offset(center,o):
    return [(p[0]-t[1]*o, p[1]+t[0]*o) for p,t in center]
