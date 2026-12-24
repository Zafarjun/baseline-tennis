"""Strokes removed or renamed after looking at every one of them. Times are minutes:seconds."""
DROP={'110452':'4:55 5:39.8 8:30.2 9:01.9 11:07.3 12:07.7 14:17.9 16:46.1 17:37.1 23:14.6 23:15.7 24:08.2','113637':'1:56.7 9:14.6 14:47.6','115239':'5:10.2 23:24.7 23:36.7 24:25.9 34:45.1 37:02.9 41:46.7 44:48.3 44:50.8 26:50.8 28:40.9 30:13.9 38:39 39:29.1 39:38.1 43:02 51:03.3'}
SERVE={'110452':'22:48.7','115239':'34:50.3 41:48.3 44:52.7 45:18.9'}
sec=lambda x:int(x.split(':')[0])*60+float(x.split(':')[1])
def clean(v,s):
    d=[sec(x) for x in DROP.get(v,'').split()]; z=[sec(x) for x in SERVE.get(v,'').split()]; out=[]
    for q in s:
        if not q['me'] or any(abs(q['t']-x)<1 for x in d): continue
        if any(abs(q['t']-x)<1 for x in z): q['type']='serve'
        out.append(q)
    return out
