import sys, re
sys.path.insert(0, sys.argv[0].rsplit('/',1)[0])
from forms import forms
from chain_lib import elems
t=open(sys.argv[1],encoding='utf-8',errors='replace').read()
defs={}
for f in forms(t):
    m=re.match(r'\(DEFUN (\|[^|]*\||\S+) ',f)
    if m: defs[m.group(1)]=f
# methods per class from %class-members (and its segments)
sig={}
for name,f in defs.items():
    if name.startswith('|%class-members'):
        for m in re.finditer(r'\(EQ \|%o\| (\S+)\) \(LET \(\(\|__case\| \|%k\|\)\) \(IF \(EQL \|__case\| \'0\) \(\|java.lang.reflect.Method.jdkAll\([^|]*\)\| \S+ "([^"]*)"',f):
            sig[m.group(1)]=[e.split(' ') for e in m.group(2).split(';')] if m.group(2) else []
tot={'nullary':0,'params':0,'unknown':0}
node=elems(defs['|%class-generic|'])[3]
while node.startswith('(IF '):
    p=elems(node)
    mm=re.match(r'\(EQ \S+ (\S+)\)$',p[1])
    if not mm: break
    cls=mm.group(1); a=p[2]
    while a.startswith('(IF '):
        q=elems(a)
        if q[1]=='(INTEGERP |%m|)':
            c=elems(q[2])[2]
            while c.startswith('(IF '):
                r=elems(c)
                k=re.match(r"\(EQL \|__case\| '?(-?\d+)\)$",r[1])
                if not k: break
                i=int(k.group(1))
                if i>=0:
                    s=sig.get(cls)
                    if s is None or i>=len(s): tot['unknown']+=len(r[2])
                    elif s[i][3]=='-' if len(s[i])>3 else False: tot['nullary']+=len(r[2])
                    else: tot['params']+=len(r[2])
                c=r[3] if len(r)>3 else 'NIL'
        a=q[3] if len(q)>3 else 'NIL'
    node=p[3] if len(p)>3 else 'NIL'
print(tot, 'classes with sig', len(sig))
