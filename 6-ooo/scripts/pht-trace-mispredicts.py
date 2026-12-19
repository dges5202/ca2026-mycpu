#!/usr/bin/env python3
"""Per-branch EX mispredicts, RSD vs MyCPU, from the PHT traces (D-098 3c).

RSD: comparison/rsd-patches/experiments/PHTTRACE-dump.patch, log lines `PHTU ...` gzipped to
comparison/raw/pht-trace/$RSDLOG. MyCPU: comparison/mycpu-patches/PHTTRACE-printf.patch,
`MPHTU ...` lines with the leading M removed, comparison/raw/pht-trace/$MYLOG. Branches are matched by
function name + offset. MYELF / MYLOG pick the MyCPU ELF (in build/bench-sw/.../rv32im_zicsr, or a path) and log;
RSDELF / RSDLOG the RSD ones (default: CoreMark pad 0).
"""
import re,gzip,collections,subprocess,bisect,os
R=os.path.dirname(os.path.dirname(os.path.abspath(__file__)))+'/'
def syms(elf):
    out=subprocess.check_output(['riscv64-unknown-elf-nm','-n',elf],text=True)
    return [(int(a,16),n) for a,t,n in (l.split() for l in out.splitlines() if len(l.split())==3) if t in 'tTwW']
def name(L,pc):
    i=bisect.bisect_right([a for a,_ in L],pc)-1; return (L[i][1],pc-L[i][0])
myelf=os.environ.get('MYELF','coremark.elf')
Lr=syms(os.path.join(R,os.environ.get('RSDELF','comparison/raw/rsd-coremark-mycpu-src/coremark-pad0/code.elf')))
Lm=syms(myelf if os.path.isabs(myelf) else R+'build/bench-sw/sw/mycpu/rv32im_zicsr/'+myelf)
def load(f,L,mycpu):
    c=collections.Counter(); u=collections.Counter(); ty={}
    for l in gzip.open(f,'rt'):
        if not l.startswith('PHTU'): continue
        if mycpu and 'killed=1' in l: continue
        m=re.search(r'pc=\s*(\w+).*taken=\s*(\d) cond=\s*(\d) mispred=\s*(\d)',l)
        k=name(L,int(m[1],16)); u[k]+=1; ty[k]=m[3]
        if m[4]=='1': c[k]+=1
    return c,u,ty
cr,ur,tr=load(R+'comparison/raw/pht-trace/'+os.environ.get('RSDLOG','rsd-coremark-pad0.log.gz'),Lr,False)
cm,um,tm=load(R+'comparison/raw/pht-trace/'+os.environ.get('MYLOG','mycpu-coremark.log.gz'),Lm,True)
print('total mispred RSD',sum(cr.values()),'MyCPU',sum(cm.values()))
d=collections.Counter({k:cr[k]-cm.get(k,0) for k in set(cr)|set(cm)})
print('%-34s %5s %6s %6s %6s %6s'%('site','cond','RSDm','MYm','RSDex','MYex'))
for k,v in d.most_common(25): print('%-34s %5s %6d %6d %6d %6d'%(f'{k[0]}+{k[1]}',tr.get(k,tm.get(k)),cr[k],cm.get(k,0),ur[k],um.get(k,0)))
bf=collections.Counter()
for k,v in d.items(): bf[k[0]]+=v
print(bf.most_common(10))
