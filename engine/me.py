"""Keep only the strokes of the player in dark shorts, drop walk-by false alarms. usage: me.py outdir video...
The brightness limit (20) suits one pair of players: check it against your own video."""
import sys,os,json,numpy as np
sys.path.insert(0,os.path.dirname(os.path.abspath(__file__)))
O=sys.argv[1]
from identify import load
for v in sys.argv[2:]:
    j=json.load(open(f'{O}/s_{v}.json')); r,_,_=load(v,O); n=r[(r[:,5]>640)&(r[:,5]-r[:,3]>100)]; c=n[:,57:60].mean(1)
    for q in j['strokes']:
        w=np.abs(n[:,0]-q['t'])<6; q['shorts']=float(np.median(c[w])) if w.sum()>3 else -1
        q['me']=0<q['shorts']<20 and q['leg_min']>.25 and q['y']<845
    json.dump(j,open(f'{O}/s_{v}.json','w'),indent=0)
    for who in (True,False):
        s=[q for q in j['strokes'] if q['me']==who]; print(v,'ME' if who else 'other',len(s),{x:sum(q['type']==x for q in s) for x in ('serve','forehand','backhand','overhead')})
