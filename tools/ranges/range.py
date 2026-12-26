"""Where each fish lives, in half-degree cells, sea and fresh water apart, and which seas have
almost no tide. One data file for the Swift and Kotlin engines, one table for the web engine.

  range.py <dir with all.npz from gbif.py> <ne_10m_geography_marine_polys.shp>

Sightings: GBIF.org, CC0 and CC BY 4.0 records since 1980. Sea areas: Natural Earth.
review.tsv holds limits set by hand, known.tsv fish of seas with almost no sightings; places.tsv holds places that must come out right, or
nothing is written.

fish-ranges.bin: "FRG2", three little-endian UInt32 (header bytes, unpacked bytes, records),
header text (species joined by ",", newline, seas joined by "|"), then raw deflate of the
records followed by 360 x 720 little-endian UInt16 record numbers (north to south, west to east).
Record: sea species bits, fresh species bits, flags (1/2 = few sightings, sea/fresh), sea number.
"""
import sys,json,zlib,numpy as np,shapefile
from shapely.geometry import shape
from rasterio.features import rasterize
from rasterio.transform import from_origin
from scipy import ndimage as nd
import pathlib
HERE=pathlib.Path(__file__).parent; ROOT=HERE.parent.parent
gb,marine=sys.argv[1:3]; cat=HERE.parent/"fishguide/catalog.tsv"
# Seas whose tide is a few centimetres to a few decimetres: wind moves the water there, not the moon.
TIDELESS=["Black Sea","Sea of Marmara","Baltic Sea","Western Baltic","Caspian Sea"]
z=np.load(gb+"/all.npz",allow_pickle=False); g=z["g"].astype(float); ids=list(z["ids"])
hab={l.split("\t")[0]:l.split("\t")[3] for l in open(cat) if l.strip() and not l.startswith("#")}
GR={}
def grp(name,*ns): 
    for n in ns: GR[n]=name
grp("Black Sea","Black Sea","Sea of Azov","Bosporus")
grp("Sea of Marmara","Sea of Marmara","Dardanelles")
grp("Baltic Sea","Baltic Sea","Gulf of Bothnia","Gulf of Finland","Gulf of Riga","Stettiner Haff","Kaliningrad")
grp("Western Baltic","Mecklenburger Bucht","Kattegat","Øresund")
grp("Mediterranean Sea","Mediterranean Sea","Adriatic Sea","Aegean Sea","Sea of Crete","Ionian Sea","Tyrrhenian Sea","Ligurian Sea","Golfe du Lion","Balearic Sea","Alboran Sea","Gulf of Gabès","Gulf of Sidra")
grp("Caspian Sea","Caspian Sea","Garabogaz Bay"); grp("Persian Gulf","Persian Gulf","Gulf of Oman"); grp("Red Sea","Red Sea","Gulf of Suez","Gulf of Aqaba")
sf=shapefile.Reader(marine); recs=[(r.record["name"] or "",shape(r.shape.__geo_interface__).buffer(0)) for r in sf.shapeRecords()]
SKIP={"Amazon River","Columbia River","Saint Lawrence River","Yangtze River"}
recs=[(n,p) for n,p in recs if n not in SKIP]
names=sorted({GR.get(n,"Open ocean") for n,_ in recs}); gid={n:i+1 for i,n in enumerate(names)}
# 0.1° sea-group raster (any touch), small enclosed groups painted last
order=sorted(recs,key=lambda t:(GR.get(t[0],"Open ocean")!="Open ocean"))
F=rasterize([(p,gid[GR.get(n,"Open ocean")]) for n,p in order],out_shape=(1800,3600),transform=from_origin(-180,90,.1,.1),dtype="uint8")
# Kiel Bight and the Danish belts belong to no named sea in the source.
box=F[int((90-56.5)*10):int((90-53.8)*10),int((180+9.4)*10):int((180+13)*10)]; box[box==gid["Open ocean"]]=gid["Western Baltic"]
H,Wd=256,512; st=90/128
lat=90-(np.arange(H)+.5)*st; lon=-180+(np.arange(Wd)+.5)*st
yy,xx=np.nonzero(g.sum(0)>0)
eff=g.sum(0)
# groups present in each sighting cell
cg=np.zeros((H,Wd,len(names)+1),bool)
for i,j in zip(yy,xx):
    a=F[max(0,int((90-lat[i]-st/2)*10)):int((90-lat[i]+st/2)*10)+1, max(0,int((lon[j]-st/2+180)*10)):int((lon[j]+st/2+180)*10)+1]
    for v in np.unique(a): cg[i,j,v]=True
# Land masses: freshwater fish of the mainland do not count for an island, nor the other way round.
L,nl=nd.label(F==0,structure=np.ones((3,3))); cl=np.zeros((len(yy),nl+1),bool)
for q,(i,j) in enumerate(zip(yy,xx)):
    cl[q,np.unique(L[max(0,int((90-lat[i]-st/2)*10)):int((90-lat[i]+st/2)*10)+1, max(0,int((lon[j]-st/2+180)*10)):int((lon[j]+st/2+180)*10)+1])]=True
R,C=360,720; la=90-(np.arange(R)+.5)*.5; lo=-180+(np.arange(C)+.5)*.5
def km(a,b,A,B):
    a,b,A,B=map(np.radians,(a,b,A,B)); return 6371*2*np.arcsin(np.sqrt(np.clip(np.sin((A-a)/2)**2+np.cos(a)*np.cos(A)*np.sin((B-b)/2)**2,0,1)))
cy,cx=lat[yy],lon[xx]; cnt=g[:,yy,xx].T   # cells × species
eftot=cnt.sum(1)
isbig={gid["Open ocean"]}
sal=np.zeros((R,C,len(ids)),bool); fr=np.zeros_like(sal); conf=np.zeros((R,C),np.uint8); seag=np.zeros((R,C),np.uint8)
H_=np.array([hab[i] for i in ids]); S_=(H_!="fresh"); Fm=(H_!="salt")
group_tot={}
for n,k in gid.items():
    m=cg[yy,xx,k]; group_tot[k]=(cnt[m].sum(0),(cnt[m]>0).sum(0))
def near(i,j,r):
    d=km(la[i],lo[j],cy,cx); return d<r,d
from concurrent.futures import ProcessPoolExecutor
import multiprocessing as mp
SH=0.04   # share of surveyed cells a species needs
def dec(c):
    if not len(c): return np.zeros(len(ids)),np.zeros(len(ids)),0
    return c.sum(0),(c>0).sum(0),len(c)
def row(i):
    sr=np.zeros((C,len(ids)),bool); frr=np.zeros_like(sr); cf=np.zeros(C,np.uint8); sg=np.zeros(C,np.uint8)
    if not -60<la[i]<80: return i,sr,frr,cf,sg
    for j in range(C):
        blk=F[i*5:i*5+5,j*5:j*5+5]; gs=[v for v in np.unique(blk) if v]; land=(blk==0).any()
        d=km(la[i],lo[j],cy,cx); close=d<450
        if not close.any(): continue
        if gs:
            small=[v for v in gs if v not in isbig]
            k=max(small or gs,key=lambda v:(blk==v).sum()); sg[j]=k
            m=cg[yy,xx,k]&(cnt[:,S_].sum(1)>0)
            if k in isbig: m=m&close
            t,cells,n=dec(cnt[m]); tot=t[S_].sum()
            sr[j]=S_&(t>=5)&(cells>=2)&(cells>=n*SH)
            t2,cells2,n2=dec(cnt[m&(d<220)]); sr[j]|=S_&(t2>=5)&(cells2>=2)&(cells2>=n2*2*SH)   # common right here
            if tot<100: cf[j]|=1
        if land:
            own=np.unique(L[i*5:i*5+5,j*5:j*5+5]); base=(cnt[:,Fm].sum(1)>0)&cl[:,own[own>0]].any(1)
            for r,need in ((130,3000),(220,150),(450,0)):
                t,cells,n=dec(cnt[(d<r)&base]); tot=t[Fm].sum()
                if tot>=need: break
            if r==450: cf[j]|=2
            frr[j]=Fm&(t>=4)&(cells>=2)&(cells>=n*(3*SH if r==450 else SH))   # far away only counts when widespread
            if r<220: frr[j]|=Fm&(t>=10)&((cnt[(d<220)&base]>0).sum(0)>=2)   # many sightings on one lake
    return i,sr,frr,cf,sg
with ProcessPoolExecutor(12,mp_context=mp.get_context("fork")) as ex:
    for i,a_,b_,c_,d_ in ex.map(row,range(R),chunksize=4): sal[i],fr[i],conf[i],seag[i]=a_,b_,c_,d_
import struct
# Bays and fjords the 0.1 degree sea areas miss take the fish of the closest sea cell (two cells away at most).
near,(ni,nj)=nd.distance_transform_edt(seag==0,return_indices=True)
fill=(seag==0)&(near<=2.3); sal[fill]=sal[ni[fill],nj[fill]]; conf[fill]|=conf[ni[fill],nj[fill]]&1; seag[fill]=seag[ni[fill],nj[fill]]
idx={k:n for n,k in enumerate(ids)}
# Holes: a fish found in most of the land around (3.5 degrees; not salmon, which run up single rivers) is there too, however few people reported it.
land=(F==0).reshape(R,5,C,5).any((1,3)); den=nd.uniform_filter(land.astype(float),7,mode=("nearest","wrap"))
for n in np.flatnonzero(H_=="fresh"): fr[:,:,n]|=land&(nd.uniform_filter((fr[:,:,n]&land).astype(float),7,mode=("nearest","wrap"))>=.6*den-1e-9)&(den>0)
ALL=[""]+names
# The inner fjords of Flensburg and Aabenraa share their cells with no other sea.
for a,o in ((54.75,9.25),(55.25,9.25)):
    i,j=int((90-a)*2),int((o+180)*2); assert ALL[seag[i,j+1]]=="Western Baltic"
    sal[i,j],conf[i,j],seag[i,j]=sal[i,j+1],conf[i,j]&2|conf[i,j+1]&1,seag[i,j+1]
def box(b):
    s0,n0,w0,e0=map(float,b.split(",")); return (la[:,None]>=s0)&(la[:,None]<=n0)&(lo[None]>=w0)&(lo[None]<=e0)
for l in open(HERE/"review.tsv"):
    if l[0]=="#" or not l.strip(): continue
    k,bx,deny=(l.rstrip("\n").split("\t")+["",""])[:3]; ok=np.zeros((R,C),bool)
    for b in bx.split(";"):
        if b[0]=="!": ok&=~box(b[1:])
        else: ok|=box(b)
    for d in filter(None,deny.split(",")): ok&=seag!=ALL.index(d) if d in ALL else True
    if k.startswith("fresh "): fr[:,:,idx[k[6:]]]&=ok
    else: sal[:,:,idx[k]]&=ok
# Freshwater fish only on the continents the catalog names; the same boxes as the engines' FishRegion had.
reg={l.split("\t")[0]:l.split("\t")[4] for l in open(cat) if l.strip() and l[0]!="#"}
for code,(s0,n0,w0,e0) in {"na":(7,84,-170,-50),"eu":(34,72,-25,45),"au":(-45,-9,112,155)}.items():
    b=(la[:,None]>=s0)&(la[:,None]<=n0)&(lo[None]>=w0)&(lo[None]<=e0)
    for k in ids:
        if code+":" not in reg[k]: fr[:,:,idx[k]]&=~b
# Seas with too few sightings to count: fish known there, set by hand.
for l in open(HERE/"known.tsv"):
    if l[0]=="#" or not l.strip(): continue
    n,ks=l.rstrip("\n").split("\t")
    if n.startswith("fresh "): on=box(n[6:])&land
    elif n.startswith("sea "): on=box(n[4:])&(seag>0)
    else: on=seag==ALL.index(n)
    for k in ks.split(","): (fr if n.startswith("fresh ") else sal)[:,:,idx[k]]|=on
bad=0; asked=set()
for l in open(HERE/"places.tsv"):
    if l[0]=="#": continue
    n,a,o,k,must,no,tide=(l.rstrip("\n").split("\t")+["",""])[:7]; i,j=int((90-float(a))*2),int((float(o)+180)*2)
    asked|=set(must.split(","))
    v=set(np.array(ids)[(sal if k=="s" else fr)[i,j]]); miss=set(filter(None,must.split(",")))-v; wrong=v&set(filter(None,no.split(",")))
    if tide and (tide=="none")!=(ALL[seag[i,j]] in TIDELESS): wrong=wrong|{"TIDE"}
    print("FAIL" if miss or wrong else "ok  ",n,f"[{ALL[seag[i,j]]}]",len(v),"missing",sorted(miss),"wrong",sorted(wrong),"|",", ".join(sorted(v))); bad+=bool(miss or wrong)
if set(ids)-asked: sys.exit(f"no place asks for {sorted(set(ids)-asked)}, nothing written")
if bad: sys.exit(f"{bad} places wrong, nothing written")
recs=np.concatenate([np.packbits(sal,axis=2,bitorder="little").reshape(R*C,-1),np.packbits(fr,axis=2,bitorder="little").reshape(R*C,-1),conf.reshape(-1,1),seag.reshape(-1,1)],1)
pal,num=np.unique(recs,axis=0,return_inverse=True); assert len(pal)<65536
hd=(",".join(ids)+"\n"+"|".join(ALL)).encode(); raw=pal.tobytes()+num.reshape(-1).astype("<u2").tobytes()
z=zlib.compressobj(9,zlib.DEFLATED,-15); body=z.compress(raw)+z.flush()
data=b"FRG2"+struct.pack("<III",len(hd),len(raw),len(pal))+hd+body
for f in ("Sources/BiteCore/Resources/fish-ranges.bin","android/core/src/main/resources/fish-ranges.bin"):
    (ROOT/f).parent.mkdir(parents=True,exist_ok=True); (ROOT/f).write_bytes(data)
still=np.isin(seag,[ALL.index(n) for n in TIDELESS]); runs=[]
for i in range(R):
    e=np.flatnonzero(np.diff(np.r_[0,still[i].astype(int),0]))
    runs+=[f"[{i}, {a}, {b}]" for a,b in zip(e[::2],e[1::2])]
(ROOT/"web/src/engine/tideless.ts").write_text("// Generated by tools/ranges/range.py. Do not edit.\n\n/** Half-degree cells of seas with almost no tide: row from the north, first column from the west, column after the last. */\nexport const TIDELESS: ReadonlyArray<readonly [number, number, number]> = [\n"+"".join("  "+", ".join(runs[k:k+6])+",\n" for k in range(0,len(runs),6))+"];\n")
print(len(data)/1e3,"KB,",len(pal),"records,",len(raw)/1e3,"KB unpacked")
