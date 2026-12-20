# gates.py NAMES ENTERED EDGES [TOP]: of the calls a walk found, those from a function a request enters
# (or a root) to one no request enters -- the gates --, with the bytes and functions reachable behind
# each through functions no request enters alone; and how many gates open into the largest region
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
    a, b = p
    if a.startswith('a closure of '): a = a[13:]
    if b.startswith('a closure of '): b = b[13:]
    if a != b: out[a].add(b)
top = int(sys.argv[4]) if len(sys.argv) > 4 else 60
roots = {'a root', 'the heap or a root'}
live = entered | roots
gates = collections.defaultdict(set)
for a in live:
    for b in out.get(a, ()):
        if b not in live: gates[b].add(a)
def behind(start):
    seen = {start}; work = [start]
    while work:
        for m in out.get(work.pop(), ()):
            if m not in seen and m not in live: seen.add(m); work.append(m)
    return seen
rows = []
for g, froms in gates.items():
    r = behind(g); rows.append((sum(sizes[n] for n in r), len(r), g, sorted(froms)))
rows.sort(key=lambda r: (-r[0], r[2]))
big = rows[0][0] if rows else 0
wide = [r for r in rows if r[0] > big * 0.6]
small = [r for r in rows if r[0] <= big * 0.6]
union = set()
for r in small: union |= behind(r[2])
print(f'{sys.argv[3].split("/")[-1]}: {len(rows)} gates; {len(wide)} open into the largest region ({big} B); '
      f'the {len(small)} others together {sum(sizes[n] for n in union)} B, {len(union)} functions')
for b, n, g, froms in wide[:top]:
    print(f'  {b:8} {n:6} {g[:120]}\n             <- {" | ".join(f[:90] for f in froms[:4])}{" ..%d" % len(froms) if len(froms) > 4 else ""}')
