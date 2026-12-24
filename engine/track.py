"""Pose-track people in a court video. usage: track.py proxy.mp4 out.npz model_dir start end step"""
import sys,os,time,cv2,numpy as np
sys.path.insert(0,os.path.dirname(os.path.abspath(__file__)))
from common import DEVICE
from ultralytics import YOLO
src,out,model,t0,t1,step=sys.argv[1],sys.argv[2],sys.argv[3],float(sys.argv[4]),float(sys.argv[5]),int(sys.argv[6])
Y0,Y1=390,850
m=YOLO(model,task='pose'); cap=cv2.VideoCapture(src); fps=cap.get(5); n=int(cap.get(7))
a=int(t0*fps); b=min(n,int(t1*fps)); cap.set(1,a); rows=[]; thumbs=[]; tt=[]; st=time.time()
for f in range(a,b):
    if not cap.grab(): break
    if (f-a)%step: continue
    im=cap.retrieve()[1][Y0:Y1]
    r=m.predict(im,device=DEVICE,imgsz=(448,576),conf=.25,verbose=False)[0]
    k=r.keypoints.data.numpy() if r.keypoints is not None and len(r.boxes) else np.zeros((0,17,3))
    bx=r.boxes.xyxy.numpy(); cf=r.boxes.conf.numpy()
    for j in range(len(bx)):
        x0,y0,x1,y1=bx[j]; h=y1-y0
        if h<40: continue
        def patch(c,s):
            x,y=c; p=im[max(0,int(y-s)):int(y+s)+1,max(0,int(x-s)):int(x+s)+1]
            return p.reshape(-1,3).mean(0) if p.size else np.zeros(3)
        q=k[j][:,:2]; hip=(q[11]+q[12])/2; sh=(q[5]+q[6])/2; kn=(q[13]+q[14])/2
        col=np.concatenate([patch(hip*.6+kn*.4,h*.03),patch(sh*.6+hip*.4,h*.04),patch(hip+(sh-hip)*.08,h*.02),patch((kn+(q[15]+q[16])/2)/2,h*.02)])
        rows.append(np.concatenate([[f/fps,cf[j]],bx[j]+[0,Y0,0,Y0],(k[j]+[0,Y0,0]).ravel(),col]))
        if h>90 and x0>4 and x1<536 and (not tt or f/fps-tt[-1]>4):
            c=im[int(max(0,y0-6)):int(y1+4),int(max(0,x0-10)):int(x1+10)]
            thumbs.append(cv2.resize(c,(90,180))); tt.append(f/fps)
np.savez_compressed(out,rows=np.array(rows),thumbs=np.array(thumbs),tt=np.array(tt),end=b/fps)
print(out,len(rows),'rows',round(time.time()-st),'s')
