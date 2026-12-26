"""Packs the 1° water tiles at two sizes: 750 and 75 pixels per degree. Usage: pack.py TILES OUT_DIR
The coarse size holds the whole world, the fine one only FINE, to keep the download small."""
import sys,os,zlib,struct,numpy as np
d,o=sys.argv[1:3]; R=750
def enc(t):
    p=np.pad(t.ravel(),(0,-t.size%4)).reshape(-1,4); z=zlib.compressobj(9,zlib.DEFLATED,-15)
    return z.compress((p[:,0]|p[:,1]<<2|p[:,2]<<4|p[:,3]<<6).astype("uint8").tobytes())+z.flush()
def write(path,res,items):
    h=b"WTR1"+struct.pack("<II",res,len(items)); off=len(h)+12*len(items); body=[]
    for a,b,z in items: h+=struct.pack("<hhII",a,b,off,len(z)); off+=len(z); body.append(z)
    open(path,"wb").write(h+b"".join(body)); print(path,off/1e6,"MB",len(items))
FINE=[(33,72,-12,45),(42,49,-98,-84),(24,31,-90,-79),(39,43,-75,-69),(46,50,-126,-121),(-36,-32,149,153)]
big=[];small=[]
for f in sorted(os.listdir(d)):
    if not f.endswith(".bin"): continue
    a,b=map(int,f[:-4].split("_")); z=open(f"{d}/{f}","rb").read()
    if any(s//3*3<=a<n+2 and w//3*3<=b<e+2 for s,n,w,e in FINE): big.append((a,b,z))
    p=np.frombuffer(zlib.decompress(z,-15),"uint8"); t=np.stack([p&3,p>>2&3,p>>4&3,p>>6&3],1).ravel()[:R*R].reshape(R,R)
    q=t.reshape(75,10,75,10); s=(q==2).mean((1,3)); w=(q>0).mean((1,3))
    small.append((a,b,enc(np.where(w>=.12,np.where(s*2>=w,2,1),0).astype("uint8"))))
write(o+"/water750.pack",750,big); write(o+"/water75.pack",75,small)
