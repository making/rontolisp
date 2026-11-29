import sys, re
sys.path.insert(0, sys.argv[0].rsplit('/',1)[0])
from forms import forms
from chain_lib import elems
t=open(sys.argv[1],encoding='utf-8',errors='replace').read()
tot={}
for f in forms(t):
    if f.startswith('(DEFUN |%class-members'):
        node=elems(f)[3]
        while node.startswith('(IF '):
            p=elems(node)
            if not re.match(r'\(EQ \S+ (\S+)\)$',p[1]): break
            a=p[2]
            if a.startswith('(LET ((|__case| |%k|))'):
                c=elems(a)[2]
                while c.startswith('(IF '):
                    r=elems(c)
                    k=re.match(r"\(EQL \|__case\| '?(-?\d+)\)$",r[1])
                    if not k: tot['?']=tot.get('?',0)+len(c); break
                    tot[k.group(1)]=tot.get(k.group(1),0)+len(r[2])
                    c=r[3] if len(r)>3 else 'NIL'
            else: tot['other']=tot.get('other',0)+len(a)
            node=p[3] if len(p)>3 else 'NIL'
print(tot)
