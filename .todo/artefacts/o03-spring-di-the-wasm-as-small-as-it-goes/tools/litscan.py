"""litscan.py PRE OUTDIR: the literals told by their quotes: sorted, neighbours sharing a quote, no table of theirs."""
import sys, os
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from mod import *
m = Mod(sys.argv[1]); out = sys.argv[2]
L = literals(m); lo = m.lo; img = m.img
def sepl(v):
    n = 1
    while v >= 128: v >>= 7; n += 1
    return n
def framed(t): return len(t) >= 2 and t[:1] == b'"' and t[-1:] == b'"' and b'"' not in t[1:-1]
for lim in (200, 1 << 30):
    mv = [(o, l) for o, l in L if l < lim and framed(img[o:o + l])]
    ex = [(o, l) for o, l in L if not (l < lim and framed(img[o:o + l]))]
    print('lim', lim, 'scanned', len(mv), sum(l for o, l in mv), 'others', len(ex), sum(l for o, l in ex), 'of them not framed', sum(1 for o, l in ex if img[o:o + 1] != b'"'), 'inner quote', sum(1 for o, l in ex if img[o:o + 1] == b'"' and not framed(img[o:o + l])))
    rest = bytearray(); p = lo
    for o, l in mv:
        rest += img[p:o]; p = o + l
    rest += img[p:]
    first = mv[0][0] - lo
    inner = sorted(img[o + 1:o + l - 1] for o, l in mv)
    for name, block in (('two-quotes', b''.join(b'"' + t + b'"' for t in inner)), ('one-quote', b'"' + b''.join(t + b'"' for t in inner))):
        f = 'scan-%s-%s.img' % ('200' if lim == 200 else 'all', name)
        open(os.path.join(out, f), 'wb').write(bytes(rest[:first]) + block + bytes(rest[first:]))
        print(f, 'table about', sum(sepl(l << 1 | 1) + 3 for o, l in ex))
