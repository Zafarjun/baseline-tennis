"""Merge tracks, pick the near player per frame and label who it is. usage: identify.py outdir video..."""
import sys,glob,numpy as np,cv2
O=sys.argv[1] if len(sys.argv)>1 else '.'
KP=slice(6,57)
def load(v,O=None):
    O=O or globals()['O']
    R=[np.load(f) for f in sorted(glob.glob(f'{O}/t_{v}_*.npz'))]
    return np.concatenate([r['rows'] for r in R]),np.concatenate([r['thumbs'] for r in R]),np.concatenate([r['tt'] for r in R])
if __name__=='__main__':
    for v in (sys.argv[2:]):
        r,th,tt=load(v); h=r[:,5]-r[:,3]; foot=r[:,5]; near=r[(foot>660)]
        c=near[:,57:69].reshape(-1,4,3)
        print(v,'rows',len(r),'near',len(near),'height pct',np.percentile(near[:,5]-near[:,3],[5,25,50,75,95]).round())
        ts=np.unique(near[:,0]); print('  near visible',round(len(ts)*.2/60,1),'min; thumbs',len(tt))
        sel=np.linspace(0,len(tt)-1,min(120,len(tt))).astype(int); W=20
        sheet=np.zeros((((len(sel)+W-1)//W)*180,W*90,3),np.uint8)
        for i,j in enumerate(sel):
            t=th[j].copy(); cv2.putText(t,f'{int(tt[j]//60)}:{int(tt[j]%60):02d}',(2,12),0,.42,(0,255,255),1)
            sheet[i//W*180:i//W*180+180,i%W*90:i%W*90+90]=np.clip(t.astype(int)*1.7,0,255)
        cv2.imwrite(f'{O}/thumbs_{v}.jpg',sheet)
