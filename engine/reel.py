"""Build the improvement reel. usage: reel.py outdir workdir dest recordings_dir script.json
See examples/reel.json: cards have a title and lines; shots name a video, a time in seconds, a title and a note."""
import sys,json,os,subprocess,glob
from concurrent.futures import ThreadPoolExecutor
sys.path.insert(0,os.path.dirname(os.path.abspath(__file__)))
import syncut
from common import FF,font,source
O,W,DEST=sys.argv[1:4]; os.makedirs(W,exist_ok=True)
J=json.load(open(f'{O}/final.json'))
F=f"fontfile='{font(True)}'"; R=f"fontfile='{font()}'"
SCRIPT=json.load(open(sys.argv[5],encoding='utf8')); VID=sorted({s['video'] for s in SCRIPT if 'video' in s}); SRC={v:source(sys.argv[4],v) for v in VID}
def txt(i,k,s):
    p=f'{W}/{i:02d}{k}.txt'; open(p,'w',encoding='utf8').write(s); return p.replace(':','\\:')
SRCS={v:syncut.Source(SRC[v]) for v in VID}
# Every part must have the same video header or players cannot join them.
SAME=',setsar=1,setparams=range=tv:colorspace=bt709:color_primaries=bt709:color_trc=bt709'
TICK=['-bsf:v','h264_metadata=tick_rate=60:fixed_frame_rate_flag=0','-level','4.0']
def run(pre,vf,out):
    r=subprocess.run([FF,'-v','error','-y','-nostdin']+pre+['-vf',vf+SAME]+syncut.ENC+['-crf','21']+TICK+[out],capture_output=True,text=True)
    if r.returncode or r.stderr.strip(): print(out,r.stderr[-400:])
quiet=lambda d:syncut.silence(round(d*48000/1024))
def make(a):
    i,s=a; out=f'{W}/{i:02d}.mp4'
    if 'video' not in s:
        d=2.2+1.5*len(s['lines']); f=f"drawtext={F}:expansion=none:textfile='{txt(i,'t',s['title'])}':fontsize=40:fontcolor=white:x=48:y=330"
        for n,l in enumerate(s['lines']): f+=f",drawtext={R}:expansion=none:textfile='{txt(i,n,l)}':fontsize=25:fontcolor=0xD5DEEC:x=48:y={410+n*46}"
        run(['-f','lavfi','-i',f'color=0x1B3157:s=720x960:d={d}:r=30'],f,out); return [(out,quiet(d))]
    v,t,head,note,good=s['video'],s['at'],s['title'],s['note'],s.get('good',False); q=min(J[v],key=lambda q:abs(q['t']-t)); t=q['t']; 
    pre,post,slow=s.get('before',3.0),s.get('after',2.2),s.get('slow',True)
    x=int(max(0,min(240,q['x']*4/3-240))); y=int(max(480,min(640,q['y']*4/3-560)))
    look=f'crop=480:640:{x}:{y},scale=720:960:flags=lanczos,eq=gamma=1.45:saturation=1.1'
    col='0x9BE36B' if good else '0xFFD84A'
    def cap(tag): return (f",drawbox=y=0:h=64:w=iw:color=black@0.62:t=fill,drawtext={F}:expansion=none:textfile='{txt(i,'h',head)}':fontsize=27:fontcolor={col}:x=24:y=19"
        f",drawbox=y=ih-72:h=72:w=iw:color=black@0.62:t=fill,drawtext={R}:expansion=none:textfile='{txt(i,'n',note)}':fontsize=26:fontcolor=white:x=24:y=h-49"
        f",drawtext={R}:expansion=none:textfile='{txt(i,tag,tag)}':fontsize=20:fontcolor=white@0.85:x=w-tw-24:y=78")
    st=f'{int(t//60)}:{int(t%60):02d}'
    g,t0,t1=SRCS[v].slice(t-pre,t+post); f=f'{W}/{i:02d}a.mp4'
    run(['-ss',f'{t0:.6f}','-t',f'{t1-t0:.6f}','-i',SRC[v]],look+cap(st),f); parts=[(f,[x[1] for x in g])]
    if slow:
        f=f'{W}/{i:02d}b.mp4'; run(['-ss',f'{t-1.0:.3f}','-t','1.7','-i',SRC[v]],'setpts=3.3*PTS,'+look+cap('slow motion, no sound'),f); parts.append((f,quiet(1.7*3.3)))
    return parts
for f in glob.glob(f'{W}/*.mp4'): os.remove(f)
with ThreadPoolExecutor(3) as ex: parts=[p for l in ex.map(make,enumerate(SCRIPT)) for p in l]
d=syncut.mux(parts,SRCS[VID[0]].extradata,DEST); print(len(parts),'parts',round(d),'s',os.path.getsize(DEST)//1000000,'MB')
