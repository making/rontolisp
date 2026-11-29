import sys, re
sys.path.insert(0, sys.argv[0].rsplit('/',1)[0])
from forms import forms
from chain_lib import elems
t=open(sys.argv[1],encoding='utf-8',errors='replace').read()
tot={'class':0,'method':0,'ctor':0,'field':0,'other':0}
for f in forms(t):
    if f.startswith('(DEFUN |%class-generic| '):
        node=elems(f)[3]
        while node.startswith('(IF '):
            p=elems(node)
            if not re.match(r'\(EQ \S+ (\S+)\)$',p[1]): break
            a=p[2]
            # a = (IF (NULL %m) C (IF (INTEGERP %m) I (IF (STRINGP %m) S NIL)))
            while a.startswith('(IF '):
                q=elems(a)
                if q[1]=='(NULL |%m|)': tot['class']+=len(q[2])
                elif q[1]=='(INTEGERP |%m|)':
                    b=elems(q[2])  # (LET ((__case %m)) chain)
                    c=b[2]
                    while c.startswith('(IF '):
                        r=elems(c)
                        mm=re.match(r"\(EQL \|__case\| '?(-?\d+)\)$",r[1])
                        if not mm: tot['other']+=len(c); break
                        tot['ctor' if int(mm.group(1))<0 else 'method']+=len(r[2])
                        c=r[3] if len(r)>3 else 'NIL'
                elif q[1]=='(STRINGP |%m|)': tot['field']+=len(q[2])
                else: tot['other']+=len(q[2])
                a=q[3] if len(q)>3 else 'NIL'
            node=p[3] if len(p)>3 else 'NIL'
print(tot)
