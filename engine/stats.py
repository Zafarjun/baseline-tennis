"""Practice against games, from reviewed strokes only. usage: stats.py outdir
Written for the three example sessions: practice, first games, match."""
import sys,json,os,numpy as np
from scipy.stats import mannwhitneyu as mw, fisher_exact
sys.path.insert(0,os.path.dirname(os.path.abspath(__file__)))
from reviewed import clean
O=sys.argv[1]; J={v:clean(v,json.load(open(f'{O}/s_{v}.json'))['strokes']) for v in ('110452','113637','115239')}
json.dump(J,open(f'{O}/final.json','w'))
P=[q for q in J['110452'] if q['type']!='serve']; M=[q for v in ('113637','115239') for q in J[v] if q['type']!='serve']
print('groundstrokes practice',len(P),'games',len(M),'match only',sum(q['type']!='serve' for q in J['115239']),'serves',{v:sum(q['type']=='serve' for q in J[v]) for v in J})
ok=lambda s:[q for q in s if not q['edge']]
for ty in (('forehand',),('backhand',),('forehand','backhand')):
    a=[q for q in ok(P) if q['type'] in ty]; b=[q for q in ok(M) if q['type'] in ty]
    for k in ('leg_min','stance','speed','move'):
        x=[q[k] for q in a]; y=[q[k] for q in b]; print('+'.join(ty)[:17].ljust(18),k.ljust(8),len(a),len(b),round(np.median(x),3),round(np.median(y),3),'p',round(mw(x,y).pvalue,3))
    n=[sum(q['leg_min']>.55 for q in g) for g in (a,b)]; print('   upright (little knee bend)',f'{n[0]}/{len(a)}',f'{n[1]}/{len(b)}','p',round(fisher_exact([[n[0],len(a)-n[0]],[n[1],len(b)-n[1]]])[1],3))
for nm,s in (('practice',ok(P)),('match',[q for q in ok(J['115239']) if q['type']!='serve'])):
    m=np.median([q['t'] for q in s]); a=[q for q in s if q['t']<m]; b=[q for q in s if q['t']>=m]
    for k in ('leg_min','speed','stance'): print(nm,'early/late split',round(m/60,1),k,round(np.median([q[k] for q in a]),3),round(np.median([q[k] for q in b]),3),'p',round(mw([q[k] for q in a],[q[k] for q in b]).pvalue,3))
sv=[q['t'] for q in J['115239'] if q['type']=='serve']; second=sum(1 for a,b in zip(sv,sv[1:]) if b-a<16)
print('match serves',len(sv),'followed by another within 16 s',second, [f'{int(b//60)}:{b%60:02.0f}(+{b-a:.0f})' for a,b in zip(sv,sv[1:]) if b-a<25])
# shots per point you were in: groundstrokes and serves chained with gaps under 6 s
for v in ('110452','115239'):
    c=[];
    for q in sorted(J[v],key=lambda q:q['t']):
        if c and q['t']-c[-1][-1]['t']<6: c[-1].append(q)
        else: c.append([q])
    n=[len(x) for x in c]; print(v,'your hits per exchange: mean',round(np.mean(n),1),'max',max(n),'dist',np.bincount(n)[1:])
