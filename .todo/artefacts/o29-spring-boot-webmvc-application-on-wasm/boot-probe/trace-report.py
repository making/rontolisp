#!/usr/bin/env python3
# trace-report.py TRACE LISTING [TOP]: the functions V8 compiled (--trace-wasm-compilation-times)
# by phase -- _initialize, then each GET (a GET's line closes its phase) -- named by the
# compiler's [func-size] listing.
import re, sys, collections
names = {}
for line in open(sys.argv[2], errors='replace'):
    if line.startswith('[func-size]'):
        p = line.rstrip('\n').split('\t')
        try:
            names[int(p[1])] = p[2] if len(p) > 2 else '?'
        except Exception:
            pass
top = int(sys.argv[3]) if len(sys.argv) > 3 else 15
phases = [('initialize', [])]
rx = re.compile(r'Compiled function \S+#(\d+) using (\w+), took (\d+) ms and \d+ bytes; bodysize (\d+) codesize (\d+)')
for line in open(sys.argv[1], errors='replace'):
    if line.startswith('_initialize in'):
        phases.append(('request 1', []))
        continue
    if line.startswith('GET '):
        phases[-1] = (line.strip()[:100], phases[-1][1])
        phases.append((f'request {len(phases)}', []))
        continue
    m = rx.search(line)
    if m:
        phases[-1][1].append((int(m.group(1)), m.group(2), int(m.group(3)), int(m.group(4)), int(m.group(5))))
for ph, r in phases:
    if not r:
        continue
    print(f'== {ph}: {len(r)} compiles, {sum(x[2] for x in r)} ms (whole ms), body {sum(x[3] for x in r)} B, code {sum(x[4] for x in r)} B; tiers {dict(collections.Counter(x[1] for x in r))}')
    for x in sorted(r, key=lambda x: (-x[2], -x[4]))[:top]:
        print(f'   {x[2]:4d} ms {x[1]:8s} body {x[3]:7d} code {x[4]:8d}  #{x[0]} {names.get(x[0], "?")[:90]}')
