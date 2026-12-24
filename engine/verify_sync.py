"""Prove a cut matches its recordings. usage: verify_sync.py cut.mp4 crop|look source.mp4..."""
import sys,av,cv2,numpy as np,random
from fractions import Fraction
cut,mode,srcs=sys.argv[1],sys.argv[2],sys.argv[3:]; N=40
idx={}
for k,s in enumerate(srcs):
    c=av.open(s); a=c.streams.audio[0]
    for p in c.demux(a):
        if p.pts is not None and p.size: idx.setdefault(bytes(p),(k,float(p.pts*p.time_base)))
c=av.open(cut); a=c.streams.audio[0]; pk=[(float(p.pts*p.time_base),bytes(p)) for p in c.demux(a) if p.pts is not None and p.size]
orig=[(t,)+idx[b] for t,b in pk if b in idx]; print(cut.split('/')[-1],'sound packets',len(pk),'identical to original',len(orig),'added silence',len(pk)-len(orig))
c=av.open(cut); v=c.streams.video[0]; ends=(float(v.duration*v.time_base),float(a.duration*a.time_base)); print('  picture ends',round(ends[0],2),'sound ends',round(ends[1],2))
O=[av.open(s) for s in srcs]
def frames(con,t0,t1):
    s=con.streams.video[0]; con.seek(int(max(0,t0-.05)/s.time_base),stream=s); out=[]
    for f in con.decode(s):
        t=float(f.pts*s.time_base)
        if t>t1: break
        if t>=t0: out.append((t,f))
    return out
g=lambda f,crop:f.to_ndarray(format='gray').astype('float32') if not crop else np.rot90(f.to_ndarray(format='gray'),-1)[500:1220].astype('float32')
random.seed(4); T=[orig[int(i)] for i in np.linspace(5,len(orig)-60,N)]; err=[]
for t,k,s in T:
    F=frames(c,t,t+.05)
    if not F: continue
    tf,f=F[0]; want=s+(tf-t); A=g(f,False); C=[(x,g(y,mode=='crop') if mode=='crop' else np.rot90(g(y,False),-1)) for x,y in frames(O[k],want-.25,want+.25)]
    if mode=='look':  # the reel is zoomed, brightened and captioned: undo that, and find where it was cropped from
        A=cv2.resize(A[130:830],(480,467),interpolation=cv2.INTER_AREA); L=[(x,(255*(y/255)**(1/1.45)).astype('float32')) for x,y in C]
        near=min(L,key=lambda q:abs(q[0]-want))[1]; _,score,_,(X,Y)=cv2.minMaxLoc(cv2.matchTemplate(near,A,cv2.TM_CCOEFF_NORMED))
        if score<.8: print('  poor match at',round(t,1),round(score,2)); continue
        C=[(x,y[Y:Y+467,X:X+480]) for x,y in L]
    # compare only what moved, or a still court matches every frame equally
    st=np.stack([y for _,y in C]); m=st.std(0)>6
    if m.sum()<150: continue
    e=[np.abs((A-y)[m]).mean() for _,y in C]; j=int(np.argmin(e)); err.append((C[j][0]-want)*1000)
err=np.array(err); print('  picture against original sound at',len(err),'moments: worst',round(np.abs(err).max(),1),'ms, average',round(np.abs(err).mean(),1),'ms')
