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
