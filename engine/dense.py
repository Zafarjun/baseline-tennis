"""Full-rate poses around likely strokes. usage: dense.py video_id outdir model proxy part parts"""
import sys,os,cv2,time,numpy as np
sys.path.insert(0,os.path.dirname(os.path.abspath(__file__)))
from common import DEVICE
from identify import load
from ultralytics import YOLO
v,O,M,P,part,parts=sys.argv[1],sys.argv[2],sys.argv[3],sys.argv[4],int(sys.argv[5]),int(sys.argv[6])
Y0,Y1=390,850
r,_,_=load(v,O); near=np.unique(r[(r[:,5]>640)&(r[:,5]-r[:,3]>90)][:,0])
h=np.load(f'{O}/hits_{v}.npy'); fps=15
want=set()
for t in h[h[:,2]>-34][:,0]:
    if len(near) and np.abs(near-t).min()<.45: want|=set(range(int((t-1.0)*fps),int((t+.8)*fps)))
want=np.array_split(np.array(sorted(want)),parts)[part]
cap=cv2.VideoCapture(P); m=YOLO(M,task='pose'); out=[]; pos=-1; st=time.time()
for f in want:
    if f<0: continue
    if f-pos>30 or f<pos: cap.set(1,int(f)); pos=int(f)
    while pos<f: cap.grab(); pos+=1
    ok,im=cap.read(); pos+=1
    if not ok: break
    im=im[Y0:Y1]; q=m.predict(im,device=DEVICE,imgsz=(448,576),conf=.3,verbose=False)[0]
    if q.keypoints is None or not len(q.boxes): continue
    b=q.boxes.xyxy.numpy(); k=q.keypoints.data.numpy(); i=np.argmax(b[:,3]*1.0+(b[:,3]-b[:,1])*.5)
    if b[i,3]+Y0<640 or b[i,3]-b[i,1]<90: continue
    out.append(np.concatenate([[f/fps],b[i]+[0,Y0,0,Y0],(k[i]+[0,Y0,0]).ravel()]))
np.save(f'{O}/d_{v}_{part}.npy',np.array(out)); print(v,part,len(want),'frames',len(out),'poses',round(time.time()-st),'s')
