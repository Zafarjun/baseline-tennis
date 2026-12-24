"""Cut video without touching the sound: original AAC packets are copied byte for byte, and each
picture keeps its original distance from them. Also usable as: syncut.py source.mp4 segments.txt out.mp4 workdir"""
import sys,os,subprocess,time
from concurrent.futures import ThreadPoolExecutor
from fractions import Fraction
import av
sys.path.insert(0,os.path.dirname(os.path.abspath(__file__)))
from common import FF
RATE=48000
ENC=['-an','-fps_mode','passthrough','-pix_fmt','yuv420p','-c:v','libx264','-preset','veryfast','-bf','0','-g','60','-video_track_timescale','90000']
class Source:
    """Audio packets of one recording: (start sample, length, bytes)."""
    def __init__(s,path):
        s.path=path; c=av.open(path); a=c.streams.audio[0]; assert a.codec_context.name=='aac' and a.rate==RATE
        s.extradata=bytes(a.codec_context.extradata); s.p=[(int(p.pts*p.time_base*RATE+Fraction(1,2)),bytes(p)) for p in c.demux(a) if p.pts is not None and p.size]
    def slice(s,t0,t1):
        """Whole packets covering t0..t1, and the exact times they span."""
        g=[p for p in s.p if t0*RATE<=p[0]<t1*RATE]; return g,g[0][0]/RATE,(g[-1][0]+1024)/RATE
def picture(src,a,b,vf,out,crf='22'):
    r=subprocess.run([FF,'-v','error','-y','-nostdin','-ss',f'{a:.6f}','-t',f'{b-a:.6f}','-i',src,'-vf',vf]+ENC+['-crf',crf,out],capture_output=True,text=True)
    if r.returncode or r.stderr.strip(): raise RuntimeError(out+' '+r.stderr[-300:])
def silence(n):
    c=av.CodecContext.create('aac','w'); c.sample_rate=RATE; c.layout='stereo'; c.format='fltp'; c.bit_rate=64000; c.time_base=Fraction(1,RATE); out=[]
    import numpy as np
    for i in range(n+4):
        f=av.AudioFrame.from_ndarray(np.zeros((2,1024),'float32'),format='fltp',layout='stereo'); f.sample_rate=RATE; f.pts=i*1024; f.time_base=Fraction(1,RATE); out+=[bytes(p) for p in c.encode(f)]
    return out[2:n+2]
def mux(parts,extradata,dest):
    """parts: (video file, list of aac packets). Sound sets the clock; pictures are offset to match."""
    o=av.open(dest,'w',options={'movflags':'+faststart'}); first=av.open(parts[0][0]); vs=o.add_stream_from_template(first.streams.video[0]); tb=Fraction(1,90000); head=bytes(first.streams.video[0].codec_context.extradata)
    aud=o.add_stream('aac',rate=RATE); aud.codec_context.layout='stereo'; aud.codec_context.extradata=extradata; at=0; last=-1; q=[]
    for f,pk in parts:
        c=av.open(f); s=c.streams.video[0]; assert bytes(s.codec_context.extradata)==head,'video headers differ: '+f
        for p in c.demux(s):
            if p.pts is None or not p.size: continue
            t=int((p.pts*p.time_base+Fraction(at*1024,RATE))/tb); t=max(t,last+1); last=t; p.pts=p.dts=t; p.time_base=tb; p.stream=vs; q.append((float(t*tb),1,p))
        for d in pk:
            p=av.Packet(d); p.pts=p.dts=at*1024; p.duration=1024; p.time_base=Fraction(1,RATE); p.stream=aud; q.append((at*1024/RATE,0,p)); at+=1
        c.close()
    for _,_,p in sorted(q,key=lambda z:z[:2]): o.mux(p)
    o.close(); return at*1024/RATE
if __name__=='__main__':
    src,seg,dest,W=sys.argv[1:5]; os.makedirs(W,exist_ok=True); st=time.time(); S=Source(src); L=[[int(x)/1000 for x in l.split()] for l in open(seg) if l.strip()]
    if len(sys.argv)>5: L=L[:int(sys.argv[5])]
    cuts=[S.slice(max(0,a),b) for a,b in L]
    def one(i): f=f'{W}/{i:03d}.mp4'; picture(src,cuts[i][1],cuts[i][2],'crop=720:720:0:500',f); return f
    with ThreadPoolExecutor(3) as ex: files=list(ex.map(one,range(len(cuts))))
    d=mux([(f,[x[1] for x in c[0]]) for f,c in zip(files,cuts)],S.extradata,dest)
    print(dest,len(L),'points',round(d),'s',os.path.getsize(dest)//1000000,'MB took',round(time.time()-st),'s')
