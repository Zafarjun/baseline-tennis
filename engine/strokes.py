"""Measure every stroke of the near player. usage: strokes.py outdir video..."""
import sys,glob,json,os,numpy as np
sys.path.insert(0,os.path.dirname(os.path.abspath(__file__)))
from identify import load
L=lambda p,q:np.hypot(*(p-q).T)
def scale_fit(v,O):
    """Standing height in pixels as a function of where the feet are (perspective)."""
    r,_,_=load(v,O); m=(r[:,5]>640)&(r[:,2]>6)&(r[:,4]<534); r=r[m]; k=r[:,6:57].reshape(-1,17,3)
    sh=(k[:,5,:2]+k[:,6,:2])/2; hp=(k[:,11,:2]+k[:,12,:2])/2; an=(k[:,15,:2]+k[:,16,:2])/2
    tot=L(sh,hp)+(L(k[:,11,:2],k[:,15,:2])+L(k[:,12,:2],k[:,16,:2]))/2; f=k[:,15:17,1].max(1)
    xs,ys=[],[]
    for a in np.arange(640,840,12):
        s=(f>=a)&(f<a+12)
        if s.sum()>15: xs.append(np.median(f[s])); ys.append(np.percentile(tot[s],85))
    return np.polyfit(xs,ys,1)
def strokes(v,O):
    d=np.concatenate([np.load(f) for f in sorted(glob.glob(f'{O}/d_{v}_*.npy'))]); d=d[np.unique(d[:,0],return_index=True)[1]]
    hits=np.load(f'{O}/hits_{v}.npy'); a,b=scale_fit(v,O); t=d[:,0]; k=d[:,5:56].reshape(-1,17,3); box=d[:,1:5]
    S=np.polyval((a,b),k[:,15:17,1].max(1))            # standing shoulder-to-ankle length at this depth
    sc=(k[:,5,:2]+k[:,6,:2])/2; hp=(k[:,11,:2]+k[:,12,:2])/2; an=(k[:,15,:2]+k[:,16,:2])/2
    leg=(k[:,15:17,1].max(1)-hp[:,1])/S                # hip height above the ground, standing ~ .6
    sw=np.abs(k[:,5,0]-k[:,6,0])/S; stance=np.abs(k[:,15,0]-k[:,16,0])/S
    rw=(k[:,10,:2]-sc)/S[:,None]; lw=(k[:,9,:2]-sc)/S[:,None]
    sp=np.zeros(len(t)); dt=np.diff(t); g=(dt<.1)
    sp[1:][g]=np.maximum(L(rw[1:],rw[:-1]),L(lw[1:],lw[:-1])*.8)[g]/dt[g]
    sp=np.convolve(sp,[.25,.5,.25],'same'); out=[]
    for h in hits[hits[:,2]>-34]:
        w=np.where(np.abs(t-h[0])<.3)[0]
        if len(w)<5: continue
        c=w[np.argmax(sp[w])]; tc=t[c]
        if out and tc-out[-1]['t']<.7:
            if sp[c]>out[-1]['speed']: out.pop()
            else: continue
        if sp[c]<2.2: continue
        pre=np.where((t>tc-.75)&(t<=tc+.05))[0]; post=np.where((t>tc)&(t<tc+.6))[0]; ct=np.where(np.abs(t-tc)<.14)[0]
        if len(pre)<6 or len(post)<4: continue
        edge=(box[pre,0].min()<5)|(box[pre,2].max()>535)
        overhead=(-rw[pre,1]).max(); left_up=(-lw[(t>tc-1.0)&(t<=tc+.05),1]).max()
        back=pre[:-2] if len(pre)>4 else pre; 
        x=rw[back,0]; side=x[np.argmax(np.abs(x))]
        typ='serve' if overhead>.28 and left_up>.28 and (-rw[ct,1]).max()>.2 else 'overhead' if (-rw[ct,1]).max()>.45 else 'forehand' if side>0 else 'backhand'
        out.append(dict(t=float(tc),hit=float(h[0]),db=float(h[2]),type=typ,speed=float(sp[c]),leg_min=float(leg[pre].min()),leg_contact=float(np.median(leg[ct])),
            stance=float(stance[pre].max()),turn=float(sw[pre].min()),width=float(np.percentile(sw,90)),leg_after=float(np.median(leg[post])),
            x=float(an[c,0]),y=float(k[c,15:17,1].max()),move=float(np.ptp(hp[pre,0]/S[pre])),edge=bool(edge)))
    # Bouncing the ball and starting the toss look like small swings: nobody rallies just before serving.
    sv=[q['t'] for q in out if q['type']=='serve']
    out=[q for q in out if q['type']=='serve' or not any(0<x-q['t']<8 for x in sv)]
    return out,(float(a),float(b))
if __name__=='__main__':
    O=sys.argv[1]
    for v in sys.argv[2:]:
        s,f=strokes(v,O); json.dump(dict(scale=f,strokes=s),open(f'{O}/s_{v}.json','w'),indent=0)
        print(v,len(s),{x:sum(q['type']==x for q in s) for x in ('serve','forehand','backhand','overhead')})
        for q in s[:int(os.environ.get('N',0))]: print(f"{int(q['t']//60)}:{q['t']%60:04.1f} {q['type'][:5]:5} db{q['db']:.0f} sp{q['speed']:.1f} leg {q['leg_min']:.2f}/{q['leg_contact']:.2f} st {q['stance']:.2f} turn {q['turn']:.2f}/{q['width']:.2f} mv {q['move']:.2f} {'EDGE' if q['edge'] else ''}")
