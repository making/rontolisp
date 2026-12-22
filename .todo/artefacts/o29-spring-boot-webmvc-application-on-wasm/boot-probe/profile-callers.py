#!/usr/bin/env python3
# profile-callers.py PROFILE LISTING NAME [DEPTH] [TOP]: who calls the function NAME, by the
# chain of DEPTH callers above it, with the time under NAME.
import json, sys, re, collections
profile = json.load(open(sys.argv[1]))
names = {}
for line in open(sys.argv[2], errors='replace'):
    if line.startswith('[func-size]'):
        parts = line.rstrip('\n').split('\t')
        try: names[int(parts[1])] = parts[2] if len(parts) > 2 else '?'
        except Exception: pass
target = sys.argv[3]
depth = int(sys.argv[4]) if len(sys.argv) > 4 else 3
top = int(sys.argv[5]) if len(sys.argv) > 5 else 15
nodes = {n['id']: n for n in profile['nodes']}
parent = {}
for n in profile['nodes']:
    for c in n.get('children', []): parent[c] = n['id']
def label(n):
    f = n['callFrame']
    name = f['functionName'] or '(anonymous)'
    m = re.match(r'wasm-function\[(\d+)\]', name)
    if m and int(m.group(1)) in names: return names[int(m.group(1))]
    return name
by = collections.Counter(); total = 0
for sample, delta in zip(profile['samples'], profile['timeDeltas']):
    chain = []
    j = sample
    while True:
        chain.append(label(nodes[j]))
        if j not in parent: break
        j = parent[j]
    if target in chain:
        i = len(chain) - 1 - chain[::-1].index(target)   # the outermost occurrence
        callers = chain[i + 1:i + 1 + depth]
        by[' <- '.join(c[:70] for c in callers)] += delta; total += delta
print(f'{target}: {total / 1000:.1f} ms inclusive')
for k, us in by.most_common(top): print(f'{us / 1000:8.1f} ms  {k}')
