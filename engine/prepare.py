"""Make the small working copies the other scripts read. usage: prepare.py recordings_dir outdir video..."""
import sys,os,subprocess
sys.path.insert(0,os.path.dirname(os.path.abspath(__file__)))
from common import FF,source
D,O=sys.argv[1:3]; os.makedirs(O,exist_ok=True)
for v in sys.argv[3:]:
    s=source(D,v)
    subprocess.run([FF,'-v','error','-y','-nostdin','-i',s,'-map','0:v:0','-vf','fps=15,scale=540:960','-c:v','libx264','-preset','veryfast','-crf','24','-an',f'{O}/proxy_{v}.mp4',
                    '-map','0:a:0','-ac','1','-ar','22050',f'{O}/{v}.wav'],check=True); print(v,'ready')
