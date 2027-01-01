"""tcmp.py ROUNDS A.wasm B.wasm: runs the two in turn, the least CPU of each row and the ratio"""
import subprocess,sys,re
rounds=int(sys.argv[1]); mods=sys.argv[2:4]
best=[{},{}]; order=[]
ans=[{},{}]
for r in range(rounds):
    for k in ((0,1) if r%2==0 else (1,0)):
        out=subprocess.run(['timeout','100','wasmtime','run','-W','max-wasm-stack=8388608',mods[k]],stdin=subprocess.DEVNULL,capture_output=True,text=True).stdout
        for l in out.splitlines():
            m=re.match(r'(.*\S)\s+(\S+)\s+([\d.]+)$',l)
            if not m: continue
            n,t=m.group(1),float(m.group(3))
            if n not in order: order.append(n)
            best[k][n]=min(best[k].get(n,1e9),t); ans[k][n]=m.group(2)
for n in order:
    a,b=best[0].get(n),best[1].get(n)
    print('%-34s %8.3f %8.3f  %.2f%s'%(n,a,b,b/a if a else 0,'' if ans[0][n]==ans[1][n] else '  ANSWERS DIFFER'))
