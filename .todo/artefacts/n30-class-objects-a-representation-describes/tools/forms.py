import sys, re
# Split an IR dump into top-level forms (paren depth, strings, |..| symbols, ; comments, #\ chars).
def forms(text):
    out=[];depth=0;start=None;i=0;n=len(text)
    while i<n:
        c=text[i]
        if c=='"':
            i+=1
            while i<n and text[i]!='"':
                if text[i]=='\\': i+=1
                i+=1
        elif c=='|':
            i+=1
            while i<n and text[i]!='|':
                if text[i]=='\\': i+=1
                i+=1
        elif c==';' :
            while i<n and text[i]!='\n': i+=1
        elif c=='#' and i+1<n and text[i+1]=='\\':
            i+=2
        elif c=='(':
            if depth==0: start=i
            depth+=1
        elif c==')':
            depth-=1
            if depth==0: out.append(text[start:i+1])
        i+=1
    return out
if __name__=='__main__':
    t=open(sys.argv[1],encoding='utf-8',errors='replace').read()
    fs=forms(t)
    rows=[]
    for f in fs:
        m=re.match(r'\((\S+)\s+(\|[^|]*\||\S+)',f)
        rows.append((len(f.encode()), (m.group(1)+' '+m.group(2)) if m else f[:60]))
    rows.sort(reverse=True)
    print(len(fs), sum(r[0] for r in rows))
    for r in rows[:int(sys.argv[2]) if len(sys.argv)>2 else 30]: print(r[0], r[1][:110])
