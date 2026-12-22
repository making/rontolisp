#!/usr/bin/env python3
# summary.py LABEL FILE...: the RESULT lines of first-request.mjs runs, as min-median-max per phase
# (wall ms / this thread's CPU ms / the process's CPU ms).
import sys, json, statistics
label = sys.argv[1]
runs = []
for f in sys.argv[2:]:
    for line in open(f, errors='replace'):
        if line.startswith('RESULT '):
            runs.append(json.loads(line[7:]))
def cell(vals):
    vals = sorted(vals)
    return f'{vals[0]:.0f}-{statistics.median(vals):.0f}-{vals[-1]:.0f}'
def row(name, get):
    print(f'{label:14s} {name:22s} wall {cell([get(r)["wall"] for r in runs]):>14s}  thread {cell([get(r)["thread"] for r in runs]):>14s}' + (f'  process {cell([get(r)["process"] for r in runs]):>16s}' if "process" in get(runs[0]) else ''))
print(f'{label}: {len(runs)} runs')
row('module compile', lambda r: r['phases']['compile'])
row('instance', lambda r: r['phases']['instance'])
row('_initialize', lambda r: r['phases']['initialize'])
row('first request only', lambda r: r['firstRequestOnly'])
for i, q in enumerate(runs[0]['requests']):
    row(f'GET {q["path"]}'[:22] + (' (1st: all)' if i == 0 else ''), lambda r, i=i: r['requests'][i])
row('settle', lambda r: r['settle'])
