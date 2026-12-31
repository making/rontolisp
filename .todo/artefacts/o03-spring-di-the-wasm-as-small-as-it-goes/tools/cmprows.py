"""cmprows.py BEFORE AFTER: the programs two outputs of Rows.java tell apart, by raw bytes and gzip -9."""
import sys,re
def load(p):
    d={}
    for l in open(p):
        m=re.match(r'(\S+)\s+exit (\d+) raw (\d+) gz (\d+) sha (\S+)',l)
        if m: d[m.group(1)]=(int(m.group(3)),int(m.group(4)),m.group(5),m.group(2))
    return d
a,b=load(sys.argv[1]),load(sys.argv[2])
print(len(a),len(b))
for k in a:
    if k not in b: print('missing',k); continue
    x,y=a[k],b[k]
    if x!=y: print('%-24s %7d %7d %+6d  gz %7d %7d %+6d %s'%(k,x[0],y[0],y[0]-x[0],x[1],y[1],y[1]-x[1],'' if x[2]!=y[2] else 'same'))
