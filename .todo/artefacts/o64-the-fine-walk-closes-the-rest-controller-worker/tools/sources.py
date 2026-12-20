# sources.py NAMES ENTERED EDGES [TOP]: the functions a request enters taken as given, the bytes of
# those none enters that only the calls of one entered function reach (its dominated set): which
# dispatchers' arms hold the reach, each alone; and by the sources' kind together
import sys, collections
def own(n):
    while n.startswith('_lambda_') and ' in ' in n: n = n.split(' in ', 1)[1]
    return n
sizes = collections.Counter()
for l in open(sys.argv[1], errors='replace'):
    _, s, n = l.rstrip('\n').split('\t'); sizes[own(n)] += int(s)
entered = {own(l.rstrip('\n').split('\t')[2]) for l in open(sys.argv[2], errors='replace')}
out = collections.defaultdict(set)
for l in open(sys.argv[3], errors='replace'):
    p = l.rstrip('\n').split('\t')
    if len(p) != 2: continue
    a, b = (x[13:] if x.startswith('a closure of ') else x for x in p)
    if a != b: out[a].add(b)
top = int(sys.argv[4]) if len(sys.argv) > 4 else 50
ids = {'ROOT': 0}; succ = [[]]; names = ['ROOT']
def node(n):
    if n not in ids: ids[n] = len(names); names.append(n); succ.append([])
    return ids[n]
live = entered | {'a root', 'the heap or a root'}
for a, bs in out.items():
    for b in bs:
        if b in live: continue
        if a in live:
            s = node('FROM ' + a)
            if s not in succ[0]: succ[0].append(s)
            succ[s].append(node(b))
        else: succ[node(a)].append(node(b))
# reverse postorder, then Cooper, Harvey and Kennedy's iteration
order = []; seen = [False] * len(names); stack = [(0, iter(succ[0]))]; seen[0] = True
while stack:
    n, it = stack[-1]
    for m in it:
        if not seen[m]: seen[m] = True; stack.append((m, iter(succ[m]))); break
    else: order.append(n); stack.pop()
order.reverse(); num = {n: i for i, n in enumerate(order)}
pred = collections.defaultdict(list)
for n in order:
    for m in succ[n]: pred[m].append(n)
idom = {0: 0}; changed = True
def meet(a, b):
    while a != b:
        while num[a] > num[b]: a = idom[a]
        while num[b] > num[a]: b = idom[b]
    return a
while changed:
    changed = False
    for n in order[1:]:
        new = None
        for p in pred[n]:
            if p in idom: new = p if new is None else meet(p, new)
        if idom.get(n) != new: idom[n] = new; changed = True
weight = [0] * len(names); count = [0] * len(names)
for n in reversed(order):
    if not names[n].startswith('FROM ') and n: weight[n] += sizes[names[n]]; count[n] += 1
    if n: weight[idom[n]] += weight[n]; count[idom[n]] += count[n]
shared = sum(sizes[names[n]] for n in order[1:] if not names[n].startswith('FROM ')) 
rows = sorted(((weight[ids[n]], count[ids[n]], n[5:]) for n in names if n.startswith('FROM ')), reverse=True)
alone = sum(r[0] for r in rows)
print(f'{sys.argv[3].split("/")[-1]}: {shared} B no request enters; {alone} B of them behind one entered function alone, {shared - alone} B behind several')
for w, c, n in rows[:top]: print(f'  {w:8} {c:5} {n[:150]}')
kids = [(weight[n], count[n], names[n]) for n in order[1:] if idom[n] == 0 and not names[n].startswith('FROM ')]
print('the largest behind several:')
for w, c, n in sorted(kids, reverse=True)[:top]: print(f'  {w:8} {c:5} {n[:150]}')
