import time,os,subprocess,sys,shutil
SP='/private/tmp/claude-501/s/397471973644/scratchpad'; sys.path.insert(0,SP+'/bcap')
from locales import L
A=f'{SP}/dd-biteshots/sym/Debug-maccatalyst/BiteCurve.app'; D=open(SP+'/bite-container').read().strip()
def q(v): return '"'+v+'"'
for l in sys.argv[1:] or L:
    ui,loc,m,f,s=L[l]
    p={"ru":s[0],"ur-PK":s[-1]}.get(l) or next((x for x in s if x[3]=="s"),s[0])
    os.makedirs(f'{SP}/raw/bcloc/{l}',exist_ok=True); shutil.copy(f'{SP}/bcap/seed/{l}.json',D+'/tmp/seed.json')
    base=['-BCSkipWelcome','YES','-BCPro','YES','-AppleLanguages',f'({ui})','-AppleLocale',loc]
    if ui in ('ar','he','ur'): base+=['-AppleTextDirection','YES','-NSForceRightToLeftWritingDirection','YES']
    seed=['-BCFreshStore','YES','-BCSeedSpots','YES','-BCSeedJSON',D+'/tmp/seed.json']
    for n,w,x in (('planner','9',seed+['-BCTab','1','-BCBestDay','YES']),
                  ('map','32',['-BCTab','0','-BCWater',q(m),'-BCWaterBest','YES','-BCWaterPart','0.25']),
                  ('fish','24',['-BCTab','0','-BCWater',q(f'{p[1]},{p[2]},1.1'),'-BCWaterPick',q(f'{p[1]},{p[2]}'),'-BCWaterBest','YES','-BCWaterPart','0.25'])):
        o=f'{SP}/raw/bcloc/{l}/{n}.png'
        if os.path.exists(o): continue
        while os.path.exists(SP+'/PAUSE'): time.sleep(5)
        r=subprocess.run(['bash',SP+'/pic2.sh',A,D,o,w]+base+x,capture_output=True,text=True).stdout.strip()
        if not r.startswith('ok'): print(l,n,r,flush=True)
print('done')
