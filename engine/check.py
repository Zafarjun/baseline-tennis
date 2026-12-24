"""Contact sheet of strokes: loading (lowest point) and contact. usage: check.py outdir proxy video out [i0 n]"""
import sys,json,cv2,numpy as np
O,P,v,out=sys.argv[1:5]; i0=int(sys.argv[5]) if len(sys.argv)>5 else 0; n=int(sys.argv[6]) if len(sys.argv)>6 else 60
s=json.load(open(f'{O}/s_{v}.json'))['strokes'][i0:i0+n]; cap=cv2.VideoCapture(P); W=12; T=[]
for q in s:
    pr=[]
    for dt in (-.4,-.13,.07):
        cap.set(1,int((q['t']+dt)*15)); ok,im=cap.read(); x=int(q['x']); y=int(q['y']); h=int(max(150,(q['y']-420)*.62))
        a,b=max(0,y-h-20),y+12; c,d=max(0,x-h//2),min(540,x+h//2); p=im[a:b,c:d]; pr.append(cv2.resize(p,(100,190)))
    t=np.clip(np.hstack(pr).astype(int)*1.6,0,255).astype(np.uint8)
    cv2.putText(t,f"{int(q['t']//60)}:{q['t']%60:04.1f} {q['type'][:5]} s{q['speed']:.1f} L{q['leg_min']:.2f}",(3,13),0,.42,(0,255,255),1); cv2.rectangle(t,(0,0),(299,189),(90,90,90),1); T.append(t)
C=7
while len(T)%C: T.append(np.zeros_like(T[0]))
cv2.imwrite(out,np.vstack([np.hstack(T[i:i+C]) for i in range(0,len(T),C)]))
