#!/usr/bin/env python3
# corpus-diff.py BEFORE-SUMMARY... -- AFTER-SUMMARY...: the corpus rows of two compilers
# against each other: how many are smaller, the same bytes, larger (raw and gzip -9), the
# totals, and every row that is larger or failed.
import sys, re
args = sys.argv[1:]
cut = args.index('--')
def load(files):
    rows = {}
    for f in files:
        for line in open(f):
            m = re.match(r'(\S+) exit=(\d+) bytes=(\d+) gzip=(\d+) sha=(\S+)', line)
            if m: rows[m.group(1)] = (int(m.group(3)), int(m.group(4)), m.group(5))
            else:
                m = re.match(r'(\S+) exit=(\d+) FAILED', line)
                if m: rows.setdefault(m.group(1), None)
    return rows
a = load(args[:cut]); b = load(args[cut + 1:])
smaller = same = larger = gz_larger = 0; ta = tb = ga = gb = 0
for name in sorted(set(a) | set(b)):
    x = a.get(name); y = b.get(name)
    if x is None or y is None:
        print(f'MISSING/FAILED {name}: before {x} after {y}'); continue
    ta += x[0]; tb += y[0]; ga += x[1]; gb += y[1]
    if x[2] == y[2]: same += 1
    elif y[0] < x[0]: smaller += 1
    elif y[0] > x[0]: larger += 1; print(f'LARGER {name}: {x[0]} -> {y[0]} ({y[0] - x[0]:+d}), gzip {x[1]} -> {y[1]} ({y[1] - x[1]:+d})')
    else: same += 1; print(f'SAME SIZE, OTHER BYTES {name}: {x[0]}, gzip {x[1]} -> {y[1]}')
    if y[1] > x[1]:
        gz_larger += 1
        if '-v' in sys.argv[0:1] or True: print(f'  gzip larger {name}: raw {x[0]} -> {y[0]} ({y[0] - x[0]:+d}), gzip {x[1]} -> {y[1]} ({y[1] - x[1]:+d})')
print(f'{smaller} smaller, {same} the same, {larger} larger; raw {ta} -> {tb} ({tb - ta:+d}), gzip -9 {ga} -> {gb} ({gb - ga:+d}); {gz_larger} larger gzip')
