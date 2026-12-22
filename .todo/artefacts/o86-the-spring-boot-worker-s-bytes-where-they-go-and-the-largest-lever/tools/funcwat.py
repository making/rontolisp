#!/usr/bin/env python3
"""funcwat.py WAT INDEX...: the text of functions by index, each to OUTDIR/func-INDEX.wat (env OUT)"""
import sys, os, re
want = set(int(x) for x in sys.argv[2:])
out = os.environ.get('OUT', '.')
cur = None; f = None
pat = re.compile(r'^  \(func \(;(\d+);\)')
for line in open(sys.argv[1]):
    m = pat.match(line)
    if m:
        if f: f.close(); f = None
        i = int(m.group(1))
        if i in want:
            f = open(os.path.join(out, 'func-%d.wat' % i), 'w')
    elif line.startswith('  (') and not line.startswith('  (func'):
        if f: f.close(); f = None
    if f: f.write(line)
if f: f.close()
