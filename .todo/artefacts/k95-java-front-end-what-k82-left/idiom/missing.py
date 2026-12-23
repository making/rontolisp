# missing.py CLASS... (at the root of the repository): the public methods of a JDK's class, by name and erased parameter
# types, that the file of the library has not; a bound written another way than javac erases it shows as missing
import re,os,sys
F='src/main/resources/am/ik/rontolisp/java/jdk-members.txt'
L='src/main/resources/am/ik/rontolisp/java/library/'
P={'[I':'int[]','[J':'long[]','[D':'double[]','[F':'float[]','[C':'char[]','[B':'byte[]','[S':'short[]','[Z':'boolean[]'}
cls={}; cur=None
for line in open(F):
    p=line.rstrip('\n').split(' ')
    if p[0]=='C': cur=p[1]; cls[cur]=[]
    elif p[0]=='m' and cur: cls[cur].append((int(p[1]),p[2],p[4]))
def simple(t):
    t=t.strip()
    if t in P: return P[t]
    if t.endswith(';'): return t[:-1].split('.')[-1].split('$')[-1]+'[]'
    return t.split('.')[-1].split('$')[-1]
def params(s,i):
    d=1;j=i
    while j<len(s) and d:
        if s[j]=='(':d+=1
        elif s[j]==')':d-=1
        j+=1
    return s[i:j-1],j
def split(s):
    out=[];d=0;b=''
    for ch in s:
        if ch in '<(':d+=1
        if ch in '>)':d-=1
        if ch==',' and d==0: out.append(b);b=''
        else: b+=ch
    if b.strip(): out.append(b)
    return out
for c in sys.argv[1:]:
    s=re.sub(r'//[^\n]*','',open(L+c.replace('.','/')+'.java').read())
    have=set()
    for m in re.finditer(r'(<[^;{}()]*>\s*)?[\w.<>\[\]?, ]+\s(\w+)\s*\(',s):
        ps,j=params(s,m.end())
        rest=s[j:j+80].lstrip()
        if not (rest[:1] in '{;' or rest.startswith('throws')): continue
        tv={}
        for t in split((m.group(1) or '')[1:].rstrip()[:-1] if m.group(1) else ''):
            w=t.split()
            if w: tv[w[0]]=re.sub(r'<.*','',w[2]).split('.')[-1] if len(w)>2 else 'Object'
        ts=[]
        for p in split(ps):
            p=re.sub(r'@\w+\s*','',p).strip(); p=re.sub(r'^final\s+','',p)
            t=p.rsplit(' ',1)[0].strip(); e=re.sub(r'<.*>','',t).replace('...','[]').strip()
            b=e.replace('[]',''); b=tv.get(b,b); ts.append(b.split('.')[-1]+e[len(e.replace('[]','')):])
        have.add((m.group(2),tuple(ts)))
    miss={}
    for mod,n,ps in cls[c]:
        if not mod&1: continue
        ts=tuple(simple(t) for t in ps.split(',')) if ps!='-' else ()
        if (n,ts) not in have: miss.setdefault(n,[]).append('('+','.join(ts)+')')
    print(c); [print('  ',n,' '.join(v)) for n,v in sorted(miss.items())]
