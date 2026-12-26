import csv,json,os,sys,time,urllib.request,urllib.parse,urllib.error
from concurrent.futures import ThreadPoolExecutor
import numpy as np, mapbox_vector_tile as mvt
cat,out=sys.argv[1:3]
UA={"User-Agent":"range-builder/1.0"}
def get(u,n=6):
    for i in range(n):
        try: return urllib.request.urlopen(urllib.request.Request(u,headers=UA),timeout=90).read()
        except urllib.error.HTTPError as e:
            if e.code==400 and b"missing the expected layer" in e.read(): return b""
            if i==n-1: raise
            time.sleep(2*(i+1))
        except Exception as e:
            if i==n-1: raise
            time.sleep(2*(i+1))
sp=[l.rstrip("\n").split("\t") for l in open(cat) if l.strip() and not l.startswith("#")]
keys={}
# Names that GBIF files under a synonym or a family.
KEYS={"australasianSnapper":9770885,"australianBass":5209329}
for r in sp:
    d=json.loads(get("https://api.gbif.org/v1/species/match?"+urllib.parse.urlencode({"name":r[1],"kingdom":"Animalia"})))
    if r[0] in KEYS: keys[r[0]]=KEYS[r[0]]
    elif d.get("matchType")!="EXACT" or d.get("rank")!="SPECIES": sys.exit(f"{r[0]}: {r[1]} is no exact species match, set its key by hand")
    else: keys[r[0]]=d.get("acceptedUsageKey") or d["usageKey"]
if os.path.exists(out+"/keys.json") and json.load(open(out+"/keys.json"))!=keys: sys.exit("species keys changed: start in an empty folder")
json.dump(keys,open(out+"/keys.json","w"))
N=128 # cells per 90° tile: 0.703°
def one(a):
    sid,x,y=a; f=f"{out}/{sid}_{x}_{y}.npy"
    if os.path.exists(f): return
    q=[("srs","EPSG:4326"),("bin","square"),("squareSize","32"),("taxonKey",keys[sid]),("license","CC0_1_0"),("license","CC_BY_4_0"),("hasCoordinate","true"),("hasGeospatialIssue","false"),("year","1980,2026")]
    b=get(f"https://api.gbif.org/v2/map/occurrence/adhoc/1/{x}/{y}.mvt?"+urllib.parse.urlencode(q))
    g=np.zeros((N,N),np.int64)
    if b:
        for v in mvt.decode(b,default_options={"y_coord_down":True}).values():
            s=v["extent"]/N
            for ft in v["features"]:
                c=ft["geometry"]["coordinates"]; c=c[0] if ft["geometry"]["type"]=="Polygon" else c[0][0]
                cx=sum(p[0] for p in c[:4])/4/s; cy=sum(p[1] for p in c[:4])/4/s
                i,j=int(cy),int(cx)
                if 0<=i<N and 0<=j<N: g[i,j]+=int(ft["properties"]["total"])
    np.save(f,g)
jobs=[(r[0],x,y) for r in sp for x in range(4) for y in range(2)]
with ThreadPoolExecutor(5) as ex: list(ex.map(one,jobs))
allg=np.stack([np.vstack([np.hstack([np.load(f"{out}/{r[0]}_{x}_{y}.npy") for x in range(4)]) for y in range(2)]) for r in sp])
assert allg.sum((1,2)).min()>500, "a species has almost no sightings"
np.savez_compressed(out+"/all.npz",g=allg,ids=np.array([r[0] for r in sp])); print(allg.shape,allg.sum((1,2)).tolist())
