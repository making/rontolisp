#!/usr/bin/env python3
"""uwp.py WAT [RETHROW]: the unwind-protect shapes -- a try_table catching tags 0 and 1, inside
block (result i32) @2 inside block @1 -- by what their two cleanups hold: the normal path
(between the try's end and its br out) and the exception path (behind @2's end)."""
import re, sys
from collections import Counter
lines = open(sys.argv[1]).read().split('\n')
n = len(lines)
ind = lambda s: len(s) - len(s.lstrip(' '))
def end_of(i, limit=20000):
    d = ind(lines[i]); j = i + 1
    while j < n and j - i < limit:
        if ind(lines[j]) == d and lines[j].strip() == 'end': return j
        if ind(lines[j]) < d: return None
        j += 1
    return None
c = Counter(); ex = {}
for i, l in enumerate(lines):
    s = l.strip()
    if not (s.startswith('try_table') and '(catch 0 0' in s and '(catch 1 1' in s):
        continue
    d = ind(l)
    j = end_of(i)
    if j is None: c['?try end'] += 1; continue
    normal = []
    k = j + 1
    while k < n and k - j < 2000 and not (ind(lines[k]) == d and lines[k].strip().startswith('br ')):
        normal.append(lines[k].strip()); k += 1
    b2 = i - 1
    while b2 > 0 and i - b2 <= 12 and not (ind(lines[b2]) == d - 6 and lines[b2].strip().startswith('block (result i32)')): b2 -= 1
    if i - b2 > 12 or b2 <= 0:
        c['no @2 block above'] += 1; ex.setdefault('no @2 block above', i + 1); continue
    e2 = end_of(b2)
    if e2 is None: c['?@2 end'] += 1; continue
    exc = []
    m = e2 + 1
    while m < n and m - e2 < 2000 and not (ind(lines[m]) < d - 6):
        exc.append(lines[m].strip()); m += 1
    norm = 'empty' if not normal else (str(len(normal)) + ' lines')
    exs = '/'.join(exc) if len(exc) <= 3 else (str(len(exc)) + ' lines, last ' + '/'.join(exc[-2:]))
    shape = re.sub(r'local\.get \d+', 'local.get N', f'normal {norm}; exception {exs}')
    c[shape] += 1
    ex.setdefault(shape, i + 1)
for k, v in c.most_common(25): print(v, k, ' | line', ex.get(k))
