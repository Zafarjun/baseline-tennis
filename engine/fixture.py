"""Export hits and poses as a text fixture for the app's tests. usage: fixture.py outdir dest video..."""
import sys,os,glob,gzip,numpy as np
sys.path.insert(0,os.path.dirname(os.path.abspath(__file__)))
from identify import load
O,D=sys.argv[1:3]
for v in sys.argv[3:]:
    r,_,_=load(v,O); m=(r[:,5]-r[:,3]>70); r=r[m]; P={}
    for q in r:
        t=round(q[0]*15)
        if t not in P or q[5]>P[t][0]: P[t]=(q[5],q[6:57])
    for f in glob.glob(f'{O}/d_{v}_*.npy'):
        for q in np.load(f): P[round(q[0]*15)]=(q[4],q[5:56])
    with gzip.open(f'{D}/{v}.txt.gz','wt') as f:
        for h in np.load(f'{O}/hits_{v}.npy'): f.write(f'H {int(h[0]*1000)} {h[1]:.1f}\n')
        for t in sorted(P):
            k=P[t][1].reshape(17,3); f.write(f'P {int(t*1000/15)} '+' '.join(f'{x/960:.4f} {y/960:.4f} {c:.2f}' for x,y,c in k)+'\n')
    print(v,len(P))
