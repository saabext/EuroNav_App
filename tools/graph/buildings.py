"""Buildings.json.gz -> épület-alaprajzok (téglalapok) listája."""
import json,gzip,re,math,collections
d=json.load(gzip.open('Buildings.json.gz','rt')); M=d['models']
YES=re.compile(r'/(building|village|house|flats?|mid_city|city_build|warehouse|factory|hall|farm|church|castle|hotel|landmark|panorama|office|logistic|admin|market|shop|store|depot|industry|airport|port_|station|gas_station|service|garage|barn|terminal|silo|dock|england|mine|sawmill|stadium|school|hospital|power_plant|powerplant|refiner|rafiner|skyscraper|tower|car_dealer|supermarket|quarry_building|restaurant)',re.I)
NO=re.compile(r'(?<![a-z])(prop|rock|hay|heap|pile|cluster|log(s|_)\b|logs|wood_|plank|container|crane|ship|boat|parked|trailer|train|wagon|wall|fence|railing|bridge|pillar|tunnel|viaduct|dam_|_dam|lock_|pavement|asphalt|ground|plaza|terrain|hill|mountain|forest|tree|wire|power_line|pylon|transmitter|transmiter|radiotower|trafo|transformer|chimney|pipe|solar|wind_|windbreak|windmill_far|light|lamp|sign|billboard|flag|crate|box|barrel|tank_small|stairs|steps|hookup|rail|fountain|statue|monument_small|road|street|garden|field|vineyard|cliff|clif|canal|river|water_|quay|pier|jetty|gate\b|cargo_prop|pallet|scaff|const_parts|sem_|crop|skylight|shadow|roof_light|smoke|collision|limiter)',re.I)
def is_building(path):
    p=path.lower()
    return bool(YES.search(p)) and not NO.search(p)
def rect(cx,cy,q,box,s,shift=(0,0)):
    w,x,y,z=q
    a,b=1-2*(y*y+z*z),2*(x*z+w*y); c,e=2*(x*z-w*y),1-2*(x*x+y*y)
    x0,z0,x1,z1=box[4]*s[0],box[6]*s[2],box[7]*s[0],box[9]*s[2]
    return [(cx+a*u+b*v,cy+c*u+e*v) for u,v in ((x0,z0),(x1,z0),(x1,z1),(x0,z1))]
def single():
    seen=set(); out=[]
    for p in d['placed']:
        m=M[p[0]]
        if not is_building(m['path']): continue
        k=(p[0],round(p[1]),round(p[3]))
        if k in seen: continue
        seen.add(k); b=m['box']; s=p[8:11]
        w,h=(b[7]-b[4])*abs(s[0]),(b[9]-b[6])*abs(s[2])
        tall=(b[8]-b[5])*abs(s[1])
        if tall<2.5 or min(w,h)<4: continue
        far=re.search(r'far|panorama',m['path'])
        if max(w,h)>(45 if far else 260): continue   # távoli háztömb-kulissza, egyetlen dobozban több ház
        out.append((rect(p[1],p[3],p[4:8],b,s),tall,m['path']))
    return out

if __name__=='__main__':
    # buildings.bin (gzip, big-endian): 'ENRB', verzió, darab; soronként közép x,z (int32, 0,1 m), oldalak (uint16, 0,1 m),
    # irány (uint16, a teljes kör 65536-od része), magasság (uint8, m)
    import struct,os
    B=single(); out=bytearray(b'ENRB'+struct.pack('>ii',1,len(B)))
    for q,h,_ in B:
        cx,cz=(q[0][0]+q[2][0])/2,(q[0][1]+q[2][1])/2
        w,l=math.dist(q[0],q[1]),math.dist(q[1],q[2]); a=math.atan2(q[1][1]-q[0][1],q[1][0]-q[0][0])
        out+=struct.pack('>iiHHHB',round(cx*10),round(cz*10),round(w*10),round(l*10),int(a/(2*math.pi)*65536)%65536,min(255,round(h)))
    with gzip.open('buildings.bin','wb') as f: f.write(out)
    print('épület',len(B),'KB',os.path.getsize('buildings.bin')//1024)
    if 'v' in os.environ:
        no=collections.Counter(re.sub(r'\d+','#',M[p[0]]['path']) for p in d['placed'] if not is_building(M[p[0]]['path']) and YES.search(M[p[0]]['path'].lower())); print('kihagyva',no.most_common(45))
        yes=collections.Counter(re.sub(r'\d+','#',p) for _,_,p in B); print('bent, ritkák',[k for k,n in yes.most_common()][60:400:6])
