"""cost.py MODULE COSTS: what the pack's codes cost each kind of literal, and the longest other regions of the memory.

MODULE is written in front of WasmDataPack, COSTS by PackCost.java over its memory image (`MODULE` from Mod.lo on)."""
import os, sys, struct, re, collections, itertools
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from mod import *
m = Mod(sys.argv[1]); lo = m.lo
raw = open(sys.argv[2], 'rb').read(); cost = struct.unpack('<%df' % (len(raw) // 4), raw)
cum = [0.0]
for c in cost: cum.append(cum[-1] + c)
def bits(a, b): return cum[b - lo] - cum[a - lo]
L = literals(m)
def kind(t):
    if t[:1] != b'"': return 'symbol %struct-' if t.startswith(b'%struct-') else 'symbol :keyword' if t[:1] == b':' else 'symbol'
    u = t[1:-1]
    if len(t) >= 200: return 'large ' + repr(u[:24])
    if re.search(rb'\$(Annotations|Members)\$A\$\d+$', u): return 'generated annotation'
    if re.search(rb'\$A\$\d+$|\$\d+$', u): return 'numbered name'
    if re.fullmatch(rb'[\w$]+(\.[\w$]+)+', u): return 'dotted name'
    if re.fullmatch(rb'[\w$/.-]+', u) and b'/' in u: return 'slashed'
    if re.fullmatch(rb'[\w$]+', u): return 'word'
    if b'(' in u and b')' in u: return 'with parens'
    if b' ' in u: return 'sentence'
    return 'other'
g = collections.defaultdict(lambda: [0, 0, 0.0, []])
end = lo; other = []
for o, l in L:
    if o > end: other.append((end, o))
    k = kind(m.img[o:o + l]); e = g[k]
    e[0] += 1; e[1] += l; e[2] += bits(o, o + l) / 8; e[3].append(m.img[o:o + l][:50])
    end = max(end, o + l)
if end < len(m.img): other.append((end, len(m.img)))
print('whole', cum[-1] / 8)
for k, e in sorted(g.items(), key=lambda x: -x[1][2]): print('%-40s %5d %7d B -> %8.0f B' % (k, e[0], e[1], e[2]), e[3][::max(1, len(e[3]) // 4)][:4] if e[0] > 1 else '')
print('other regions', len(other), sum(b - a for a, b in other), sum(bits(a, b) for a, b in other) / 8)
for a, b in sorted(other, key=lambda r: -bits(*r))[:40]: print('  at %7d len %7d -> %7.0f B' % (a, b - a, bits(a, b) / 8), 'zeros %d' % m.img[a:b].count(0), m.img[a:b][:70])
