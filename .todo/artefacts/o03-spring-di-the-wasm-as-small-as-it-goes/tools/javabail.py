#!/usr/bin/env python3
"""javabail.py DUMP NAMES: the Java functions by their bailing 64-bit reads."""
import collections
import os
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from dumpfn import functions  # noqa: E402

names = {}
for line in open(sys.argv[2], encoding='utf-8', errors='replace'):
    p = line.rstrip('\n').split('\t')
    if len(p) >= 3:
        names[int(p[1])] = p[2]
per = collections.Counter()
fsize = {}
after = collections.Counter()
for idx, size, rows in functions(sys.argv[1]):
    name = names.get(idx, '')
    if not ('(' in name and '.' in name) or name.startswith('_lambda'):
        continue
    fsize[idx] = size
    mn = [r[0] for r in rows]
    ops = [r[1] for r in rows]
    for j in range(len(rows) - 8):
        if mn[j] == 'ref_test_non_null' and 'I31' in ops[j] and mn[j + 1] == 'if' and 'I64' in ops[j + 1]:
            k = j + 2
            bail = False
            while k < len(rows) and mn[k] != 'end':
                bail |= mn[k] == 'br_if'
                k += 1
            if bail:
                per[idx] += 1
                after[' ; '.join(mn[k + 1:k + 4])] += 1
print(sum(per.values()), 'sites in', len(per), 'java functions')
for idx, n in per.most_common(40):
    print(f'  {n:4d} {fsize[idx]:6d} B  {idx:6d} {names[idx][:150]}')
for k, v in after.most_common(12):
    print(f'{v:6d}  {k}')
