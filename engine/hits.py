"""Detect racket impacts from audio. usage: hits.py in.wav out.npy"""
import sys,numpy as np
from scipy.io import wavfile
from scipy.signal import butter,sosfilt,find_peaks
from scipy.ndimage import median_filter
sr,x=wavfile.read(sys.argv[1]); x=x.astype(np.float32)/32768
e=sosfilt(butter(4,[900,5000],'band',fs=sr,output='sos'),x)**2
hop=sr//200; n=len(e)//hop; env=np.sqrt(e[:n*hop].reshape(n,hop).mean(1))
db=20*np.log10(env+1e-6); base=median_filter(db,401); s=db-base
rise=s-np.maximum.reduce([np.roll(s,k) for k in (4,5,6,7)])
p,_=find_peaks(s,height=9,distance=30); 
dt=hop/sr
out=[(i*dt,s[i],db[i],max(rise[max(0,i-2):i+1]),(s[i:i+30]>s[i]-10).sum()*dt) for i in p if max(rise[max(0,i-2):i+1])>6]
np.save(sys.argv[2],np.array(out)); a=np.array(out); print(sys.argv[1][-10:],len(a),np.percentile(a[:,1],[10,50,90]).round(1))
