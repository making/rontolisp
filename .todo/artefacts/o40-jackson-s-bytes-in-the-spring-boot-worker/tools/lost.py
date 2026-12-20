# lost.py BASE.reached ENTERED.tsv REACHED...: the functions the requests enter that each
# reached file leaves unreached, with the base's first reacher of each
import sys
def own(n):
    while n.startswith('_lambda_') and ' in ' in n: n = n.split(' in ', 1)[1]
    return n
def reached(f):
    out = {}
    for l in open(f, errors='replace'):
        if l[0] == 'R':
            p = l.rstrip('\n').split(' ', 3)[3].split('\t<- '); out[p[0]] = p[1] if len(p) > 1 else ''
    return out
base = reached(sys.argv[1])
entered = {own(l.rstrip('\n').split('\t')[2]) for l in open(sys.argv[2], errors='replace')} & set(base)
for f in sys.argv[3:]:
    r = reached(f); lost = sorted(entered - set(r))
    print(f'== {f.split("/")[-1]}: {len(r)} reached, {len(lost)} entered and unreached')
    for n in lost: print(f'   {n[:150]}  <- {base[n][:110]}')
