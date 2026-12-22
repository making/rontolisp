#!/usr/bin/env python3
# profile-tree.py PROFILE LISTING ROOT [DEPTH] [MIN-MS]: the call tree of a .cpuprofile below
# the frames named ROOT (merged), inclusive ms and self ms, to DEPTH levels.
import json, sys, re, collections
profile = json.load(open(sys.argv[1]))
names = {}
for line in open(sys.argv[2], errors='replace'):
    if line.startswith('[func-size]'):
        parts = line.rstrip('\n').split('\t')
        try: names[int(parts[1])] = parts[2] if len(parts) > 2 else '?'
        except Exception: pass
root = sys.argv[3]
depth = int(sys.argv[4]) if len(sys.argv) > 4 else 4
minms = float(sys.argv[5]) if len(sys.argv) > 5 else 1.0
nodes = {n['id']: n for n in profile['nodes']}
def label(n):
    f = n['callFrame']
    name = f['functionName'] or '(anonymous)'
    m = re.match(r'wasm-function\[(\d+)\]', name)
    if m and int(m.group(1)) in names: return names[int(m.group(1))]
    return name
self_us = collections.Counter()
for sample, delta in zip(profile['samples'], profile['timeDeltas']): self_us[sample] += delta
class T:
    def __init__(self): self.self = 0; self.kids = collections.defaultdict(T)
    def total(self): return self.self + sum(k.total() for k in self.kids.values())
tree = T()
def merge(node_id, t):
    n = nodes[node_id]
    t.self += self_us.get(node_id, 0)
    for c in n.get('children', []):
        merge(c, t.kids[label(nodes[c])])
def find(node_id):
    n = nodes[node_id]
    if label(n) == root:
        merge(node_id, tree); return
    for c in n.get('children', []): find(c)
sys.setrecursionlimit(100000)
find(profile['nodes'][0]['id'])
def show(name, t, d):
    tot = t.total() / 1000
    if tot < minms: return
    print(f'{"  " * d}{tot:7.1f} ms (self {t.self / 1000:6.1f})  {name[:100]}')
    if d >= depth: return
    for k, v in sorted(t.kids.items(), key=lambda kv: -kv[1].total()): show(k, v, d + 1)
show(root, tree, 0)
