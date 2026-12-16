# dominated.py EDGES FUNCSIZES NAME...: of the calls the fold found (caller -> callee, a
# closure of F as its own caller), the functions no longer reached when NAME is held
# unreached (each alone, then all), and their bytes in the module: what that cut alone
# could take, the walk's other answers as they were.
import sys, collections
edges = collections.defaultdict(set)
for line in open(sys.argv[1], errors='replace'):
    p = line.rstrip('\n').split('\t')
    if len(p) == 2:
        caller = p[0]
        if caller.startswith('a closure of '):
            caller = caller[len('a closure of '):]
        edges[caller].add(p[1])
sizes = {}
for line in open(sys.argv[2], errors='replace'):
    if line.startswith('[func-size] ') and 'total' not in line:
        q = line.rstrip('\n').split('\t'); sizes[q[2]] = sizes.get(q[2], 0) + int(q[0].split()[1])
roots = ['a root', 'the heap or a root']
def reach(held):
    seen = set(roots); work = list(roots)
    while work:
        n = work.pop()
        for m in edges.get(n, ()):
            if m not in seen and m not in held:
                seen.add(m); work.append(m)
    return seen
full = reach(set())
print('reached', len(full), 'bytes', sum(sizes.get(n, 0) for n in full))
names = sys.argv[3:]
for name in names + ['ALL']:
    held = set(names) if name == 'ALL' else {name}
    r = reach(held)
    lost = full - r
    jl = [n for n in lost if n.startswith('tools.jackson') or n.startswith('com.fasterxml')]
    print(f"{name[:110]:110} -{len(lost):6} functions -{sum(sizes.get(n,0) for n in lost):8} B (Jackson -{len(jl)} / -{sum(sizes.get(n,0) for n in jl)} B)")
