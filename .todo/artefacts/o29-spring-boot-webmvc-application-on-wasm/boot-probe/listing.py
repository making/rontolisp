#!/usr/bin/env python3
# listing.py LOG WASM OUT: the names of WASM's functions out of the [func-size] lines of a
# build log, which holds the listings of several compiles interleaved: a function's line is
# the one of its index whose size is its body's in the module. OUT: lines in the listing's
# own format, "[func-size] SIZE<tab>INDEX<tab>NAME".
import sys, subprocess, re, collections
info = subprocess.run([sys.executable, __file__.replace('listing.py', 'wasm-info.py'), sys.argv[2], '--funcs'], capture_output=True, text=True).stdout
sizes = {}
for line in info.splitlines():
    if line.startswith('F\t'):
        _, i, sz, _ = line.split('\t')
        sizes[int(i)] = int(sz)
cands = collections.defaultdict(list)
for line in open(sys.argv[1], errors='replace'):
    if line.startswith('[func-size] ') and not line.startswith('[func-size] total'):
        p = line.rstrip('\n').split('\t')
        try:
            sz = int(p[0].split(' ')[1]); idx = int(p[1])
        except Exception:
            continue
        if sizes.get(idx) == sz:
            cands[idx].append(p[2] if len(p) > 2 else '?')
out = open(sys.argv[3], 'w')
missing = 0; ambiguous = 0
for idx in sorted(sizes):
    c = cands.get(idx)
    if not c: missing += 1; continue
    if len(set(c)) > 1: ambiguous += 1
    out.write(f'[func-size] {sizes[idx]}\t{idx}\t{c[-1]}\n')
print(f'{len(sizes)} functions; {missing} unnamed, {ambiguous} of two names')
