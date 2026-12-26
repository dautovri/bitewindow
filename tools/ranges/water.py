"""1° water tiles from ESA WorldCover 2021 (class 80), every 16th pixel (750/deg)."""
import os,sys,zlib,struct,time
from concurrent.futures import ThreadPoolExecutor
import numpy as np, rasterio, shapefile
from rasterio.features import rasterize
from rasterio.transform import from_origin
from shapely.geometry import shape
from shapely import STRtree, box
from scipy import ndimage as nd
marine,out=sys.argv[1:3]
R=750
sf=shapefile.Reader(marine)
polys=[(shape(s.shape.__geo_interface__).buffer(0)) for s in sf.shapeRecords() if (s.record["featurecla"] or "")!="river" and s.record["name"] not in("Amazon River","Columbia River","Saint Lawrence River","Yangtze River")]
tree=STRtree(polys)
boxes=[(-57,84,-180,180)]
want=set()
for s,n,w,e in boxes:
    for la in range(s//3*3,n,3):
        for lo in range(w//3*3,e,3): want.add((la,lo))
def do(k):
    la,lo=k; done=f"{out}/{la}_{lo}.done"
    if os.path.exists(done): return
    b=box(lo,la,lo+3,la+3); ps=[polys[i].intersection(b) for i in tree.query(b)]; ps=[p for p in ps if not p.is_empty and p.area>0]
    T=from_origin(lo,la+3,1/R,1/R); n=3*R
    sea=rasterize([(p,1) for p in ps],out_shape=(n,n),transform=T,dtype="uint8") if ps else np.zeros((n,n),"uint8")
    name=f"{'N' if la>=0 else 'S'}{abs(la):02d}{'E' if lo>=0 else 'W'}{abs(lo):03d}"
    u=f"/vsicurl/https://esa-worldcover.s3.eu-central-1.amazonaws.com/v200/2021/map/ESA_WorldCover_10m_2021_v200_{name}_Map.tif"
    a=None
    for t in range(4):
        try:
            with rasterio.open(u) as d: a=d.read(1,out_shape=(n,n)); break
        except rasterio.errors.RasterioIOError as e:
            if "404" in str(e) or "does not exist" in str(e): break
            time.sleep(2)
    water=(sea>0) if a is None else ((a==80)|((a==0)&(sea>0)))
    # salt = joined to the sea area and within ~4 km of it; a river further up is fresh
    seed=water&(sea>0)
    if seed.any():
        # Through wide water (bays, fjords, limans) the sea reaches ~20 km further in.
        wide=nd.binary_opening(water,iterations=3)
        salt=seed|nd.binary_dilation(seed&wide,iterations=130,mask=wide)
        salt=nd.binary_dilation(salt,iterations=18,mask=water)
    else: salt=seed
    lab,c=nd.label(water&~salt)
    if c:
        sz=np.bincount(lab.ravel()); small=sz<4; small[0]=False; water&=~small[lab]
    v=np.where(water,np.where(salt,2,1),0).astype("uint8")[::-1]  # south first
    for i in range(3):
        for j in range(3):
            t=v[i*R:(i+1)*R,j*R:(j+1)*R]
            if not t.any(): continue
            p=np.pad(t.ravel(),(0,-t.size%4)).reshape(-1,4); packed=(p[:,0]|p[:,1]<<2|p[:,2]<<4|p[:,3]<<6).astype("uint8").tobytes()
            z=zlib.compressobj(9,zlib.DEFLATED,-15); open(f"{out}/{la+i}_{lo+j}.bin","wb").write(z.compress(packed)+z.flush())
    open(done,"w").close(); print(name,a is not None,round(water.mean(),3),flush=True)
with rasterio.Env(GDAL_DISABLE_READDIR_ON_OPEN="EMPTY_DIR",GDAL_HTTP_MAX_RETRY="4",GDAL_HTTP_RETRY_DELAY="2"):
    with ThreadPoolExecutor(10) as ex: list(ex.map(do,sorted(want)))
fs=[f for f in os.listdir(out) if f.endswith(".bin")]; print(len(fs),sum(os.path.getsize(out+"/"+f) for f in fs)/1e6,"MB")
