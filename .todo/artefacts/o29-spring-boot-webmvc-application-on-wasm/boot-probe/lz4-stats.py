#!/usr/bin/env python3
# lz4-stats.py WASM: the packed data segment of a module (the largest passive one) read as
# the decoder reads it: sequences, literal bytes by run length, match bytes.
import sys, collections
def leb(b, i):
    r = 0; s = 0
    while True:
        x = b[i]; i += 1
        r |= (x & 0x7f) << s; s += 7
        if x < 0x80: return r, i
b = open(sys.argv[1], 'rb').read()
i = 8; best = b''
while i < len(b):
    sid = b[i]; i += 1
    size, i = leb(b, i)
    if sid == 11:
        n, j = leb(b, i)
        for _ in range(n):
            flag, j = leb(b, j)
            if flag == 1:
                ln, j = leb(b, j)
                if ln > len(best): best = b[j:j + ln]
                j += ln
            elif flag == 0:
                # offset expr: i32.const x; end
                assert b[j] == 0x41; _, j = leb(b, j + 1); assert b[j] == 0x0b; j += 1
                ln, j = leb(b, j); j += ln
            else:
                raise SystemExit('segment flag %d' % flag)
    i += size
p = best; pos = 0; out = 0
runs = collections.Counter(); lit = 0; match = 0; seqs = 0; matches = 0
buckets = [(0, 0), (1, 4), (5, 15), (16, 63), (64, 255), (256, 1 << 30)]
by = collections.Counter(); bybytes = collections.Counter()
while pos < len(p):
    tok = p[pos]; pos += 1
    l = tok >> 4
    if l == 15:
        while True:
            x = p[pos]; pos += 1; l += x
            if x != 255: break
    for lo, hi in buckets:
        if lo <= l <= hi: by[(lo, hi)] += 1; bybytes[(lo, hi)] += l
    lit += l; pos += l; out += l; seqs += 1
    if pos >= len(p): break
    pos += 2
    m = tok & 15
    if m == 15:
        while True:
            x = p[pos]; pos += 1; m += x
            if x != 255: break
    m += 4; match += m; out += m; matches += 1
print(f'packed {len(p)} B -> {out} B; {seqs} sequences, literals {lit} B, matches {matches} of {match} B (avg {match / max(1, matches):.1f})')
for k in buckets: print(f'  literal runs {k[0]:>3}..{k[1] if k[1] < 1 << 30 else "":<5} {by[k]:>8} runs {bybytes[k]:>9} B')
