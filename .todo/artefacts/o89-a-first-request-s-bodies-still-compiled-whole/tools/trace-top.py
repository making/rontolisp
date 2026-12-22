#!/usr/bin/env python3
# trace-top.py TRACE LISTING [TOP]: the functions the first GET compiled, the largest machine
# code first, and the totals of the _dispatch functions among them.
import re, sys
names = {}
for line in open(sys.argv[2], errors='replace'):
    if line.startswith('[func-size]'):
        p = line.rstrip('\n').split('\t')
        try: names[int(p[1])] = p[2]
        except Exception: pass
top = int(sys.argv[3]) if len(sys.argv) > 3 else 25
rx = re.compile(r'Compiled function \S+#(\d+) using (\w+), took (\d+) ms and \d+ bytes; bodysize (\d+) codesize (\d+)')
phase = 0; rows = []
for line in open(sys.argv[1], errors='replace'):
    if line.startswith('_initialize in'): phase = 1; continue
    if line.startswith('GET '): phase += 1; continue
    m = rx.search(line)
    if m and phase == 1: rows.append((int(m.group(1)), int(m.group(4)), int(m.group(5))))
print(f'{len(rows)} functions, body {sum(r[1] for r in rows)}, code {sum(r[2] for r in rows)}')
d = [r for r in rows if names.get(r[0], '').startswith('_dispatch')]
print(f'_dispatch*: {len(d)} functions, body {sum(r[1] for r in d)}, code {sum(r[2] for r in d)}')
a = [r for r in rows if r[0] not in names]
print(f'appended: {len(a)} functions, body {sum(r[1] for r in a)}, code {sum(r[2] for r in a)}')
for r in sorted(rows, key=lambda r: -r[2])[:top]:
    print(f'  body {r[1]:6d} code {r[2]:7d}  #{r[0]} {names.get(r[0], "_appended")[:90]}')
