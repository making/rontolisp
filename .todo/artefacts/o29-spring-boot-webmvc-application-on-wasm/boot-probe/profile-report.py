#!/usr/bin/env python3
# profile-report.py PROFILE [FUNC-SIZE-LISTING] [TOP]: self time by function of a .cpuprofile,
# apart for what ran under the wrapped _initialize (theInitialize) and for the rest; a wasm
# function named by its index is given its name of the compiler's listing.
import json, sys, re, collections
profile = json.load(open(sys.argv[1]))
names = {}
if len(sys.argv) > 2 and sys.argv[2] != '-':
    for line in open(sys.argv[2], errors='replace'):
        if line.startswith('[func-size]'):
            parts = line.rstrip('\n').split('\t')
            try:
                names[int(parts[1])] = parts[2] if len(parts) > 2 else '?'
            except Exception:
                pass
top = int(sys.argv[3]) if len(sys.argv) > 3 else 40
nodes = {n['id']: n for n in profile['nodes']}
parent = {}
for n in profile['nodes']:
    for c in n.get('children', []):
        parent[c] = n['id']
self_us = collections.Counter()
for sample, delta in zip(profile['samples'], profile['timeDeltas']):
    self_us[sample] += delta
def label(n):
    f = n['callFrame']
    name = f['functionName'] or '(anonymous)'
    m = re.match(r'wasm-function\[(\d+)\]', name)
    if m and int(m.group(1)) in names:
        return names[int(m.group(1))]
    if f.get('url', '').startswith('wasm://') and name.isdigit() and int(name) in names:
        return names[int(name)]
    return name
def phase(i):
    while i in parent:
        if nodes[i]['callFrame']['functionName'] == 'theInitialize':
            return 'initialize'
        i = parent[i]
    return 'initialize' if nodes[i]['callFrame']['functionName'] == 'theInitialize' else 'rest'
by = {'initialize': collections.Counter(), 'rest': collections.Counter()}
for i, us in self_us.items():
    by[phase(i)][label(nodes[i])] += us
for ph in ('initialize', 'rest'):
    total = sum(by[ph].values())
    print(f'== {ph}: {total / 1000:.1f} ms of self time, {len(by[ph])} functions')
    for name, us in by[ph].most_common(top):
        print(f'{us / 1000:8.1f} ms  {name[:150]}')
