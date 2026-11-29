import sys, re
sys.path.insert(0, sys.argv[0].rsplit('/',1)[0])
from forms import forms
# children of a list text (top-level elements), as (start,end) substrings
def elems(s):
    # s starts with '(' ends with ')'
    out=[];i=1;n=len(s)-1
    while i<n:
        c=s[i]
        if c.isspace(): i+=1; continue
        j=i
        if c=='(':
            d=0
            while True:
                ch=s[j]
                if ch=='"':
                    j+=1
                    while s[j]!='"':
                        if s[j]=='\\': j+=1
                        j+=1
                elif ch=='|':
                    j+=1
                    while s[j]!='|':
                        if s[j]=='\\': j+=1
                        j+=1
                elif ch=='#' and s[j+1]=='\\': j+=2
                elif ch=='(': d+=1
                elif ch==')':
                    d-=1
                    if d==0: break
                j+=1
            out.append(s[i:j+1]); i=j+1
        elif c=='"':
            j+=1
            while s[j]!='"':
                if s[j]=='\\': j+=1
                j+=1
            out.append(s[i:j+1]); i=j+1
        elif c=="'":
            # quote prefix: attach to next
            k=i+1
            sub=elems('('+s[k:n]+')')[0]
            out.append("'"+sub); i=k+len(sub)
        else:
            if c=='#' and s[i+1]=='\\': j=i+3
            while j<n and not s[j].isspace() and s[j] not in '()':
                if s[j]=='|':
                    j+=1
                    while s[j]!='|': j+=1
                j+=1
            out.append(s[i:j]); i=j
    return out
t=open(sys.argv[1],encoding='utf-8',errors='replace').read()
name=sys.argv[2]
for f in forms(t):
    if f.startswith('(DEFUN '+name+' '):
        e=elems(f); node=e[3]; rows=[]
        while node.startswith('(IF '):
            p=elems(node)
            m=re.match(r'\(EQ \S+ (\S+)\)$',p[1])
            if not m: break
            rows.append((len(p[2].encode()), m.group(1)))
            node=p[3] if len(p)>3 else 'NIL'
        print('arms',len(rows),'bytes',sum(r[0] for r in rows),'rest',len(node))
        print('rest head', node[:300])
        rows.sort(reverse=True)
        for r in rows[:int(sys.argv[3])]: print(r[0], r[1])
