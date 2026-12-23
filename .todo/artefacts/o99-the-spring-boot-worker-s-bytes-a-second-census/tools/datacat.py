#!/usr/bin/env python3
"""datacat.py DATA_MAP IMAGE_BASE IMAGE_LEN [OUTDIR]: the string table's entries by category
(datacensus.category, the start-up image's blob apart), memory bytes each; with OUTDIR a span
file a category (image-relative first byte, length) for ZeroProbe."""
import sys, os, re
from collections import defaultdict
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from datacensus import category

def cat2(kind, who, text, ln):
    if kind == 'B' and 'WasmStartupDecoder' in who:
        return 'the start-up image (the packed vector)'
    frames = who.split('<')
    c = category(kind, who, text, ln)
    if c.startswith('strings: ') or c.startswith('blob: '):
        # name it by the first frame outside the string table
        f0 = frames[0].split(':')[0]
        c = ('strings: ' if kind == 'S' else 'blob: ') + f0
    return c

def main():
    dmap, base, length = sys.argv[1], int(sys.argv[2]), int(sys.argv[3])
    out = sys.argv[4] if len(sys.argv) > 4 else None
    rows = defaultdict(lambda: [0, 0])
    spans = defaultdict(list)
    covered = []
    for line in open(dmap, encoding='utf-8'):
        f = line.rstrip('\n').split('\t')
        if f[0] not in ('S', 'B'):
            continue
        kind, off, ln, who = f[0], int(f[1]), int(f[2]), f[3]
        text = f[4] if len(f) > 4 else ''
        c = cat2(kind, who, text, ln)
        rows[c][0] += 1; rows[c][1] += ln
        a = off - base
        if a < 0 or a + ln > length:
            continue
        spans[c].append((a, ln))
        covered.append((a, a + ln))
    covered.sort()
    gaps = []
    at = 0
    for a, z in covered:
        if a > at:
            gaps.append((at, a - at))
        at = max(at, z)
    tail = (at, length - at)
    print(f'{"category":<80} {"entries":>8} {"memory B":>10}')
    for c, r in sorted(rows.items(), key=lambda kv: -kv[1][1]):
        print(f'{c[:80]:<80} {r[0]:>8,} {r[1]:>10,}')
    print(f'gaps {len(gaps)} {sum(g[1] for g in gaps):,} B; tail at {tail[0]} {tail[1]:,} B')
    if out:
        os.makedirs(out, exist_ok=True)
        names = {}
        for i, (c, r) in enumerate(sorted(rows.items(), key=lambda kv: -kv[1][1])):
            fn = os.path.join(out, f'{i:02d}-' + re.sub(r'[^A-Za-z0-9]+', '_', c)[:60] + '.txt')
            with open(fn, 'w') as w:
                for a, ln in spans[c]:
                    w.write(f'{a} {ln}\n')
        with open(os.path.join(out, 'zz-gaps.txt'), 'w') as w:
            for a, ln in gaps: w.write(f'{a} {ln}\n')
        with open(os.path.join(out, 'zz-tail.txt'), 'w') as w:
            w.write(f'{tail[0]} {tail[1]}\n')

main()
