"""litorder.py PRE OUTDIR: images of the memory with the literals under LIM bytes in one block, in several orders, for PackSize."""
import sys, collections, os
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from mod import *
m = Mod(sys.argv[1]); out = sys.argv[2]; lim = int(sys.argv[3]) if len(sys.argv) > 3 else 200
L = literals(m); lo = m.lo; img = m.img
def sepl(v):
    n = 1
    while v >= 128: v >>= 7; n += 1
    return n
def table(seq):
    """bytes of a table of successive (offset, length)"""
    n = 0
    for (o, l), nx in zip(seq, seq[1:] + [None]):
        g = 0 if nx is None else nx[0] - o - l
        n += sepl(l << 1 | (1 if g else 0)) + (sepl(g) if g else 0)
    return n
print('literals', len(L), 'table', len(m.passive[-1]), 'recomputed', table(L))
small = [(o, l) for o, l in L if l < lim]; big = [(o, l) for o, l in L if l >= lim]
texts = [img[o:o + l] for o, l in small]
print('small', len(small), sum(map(len, texts)), 'big', len(big))
# the image without the small ones
rest = bytearray(); p = lo; moved = {}
cut = 0
for o, l in small:
    rest += img[p:o]; p = o + l
rest += img[p:]
first = small[0][0] - lo
bigt = 0
for i, (o, l) in enumerate(big):
    bigt += sepl(l << 1 | 1) + 3
def write(name, block, tab):
    data = bytes(rest[:first]) + block + bytes(rest[first:])
    open(os.path.join(out, name + '.img'), 'wb').write(data)
    print('%-22s image %d table %d' % (name, len(data), tab))
open(os.path.join(out, '0-as-is.img'), 'wb').write(img[lo:])
def lens(ts): return sum(sepl(len(t) << 1) for t in ts)
write('1-one-block', b''.join(texts), lens(texts) + bigt)
s = sorted(texts); write('2-by-text', b''.join(s), lens(s) + bigt)
s = sorted(texts, key=lambda t: (len(t), t)); c = collections.Counter(map(len, texts))
counts = sum(sepl(c.get(i, 0)) for i in range(max(c) + 1))
write('3-by-length-text', b''.join(s), counts + bigt)
s = sorted(texts, key=lambda t: (len(t), t[::-1])); write('4-by-length-reversed', b''.join(s), counts + bigt)
s = sorted(texts, key=lambda t: t[::-1]); write('5-by-reversed', b''.join(s), lens(s) + bigt)
# the table in the image
b = bytes(rest[:first]) + b''.join(sorted(texts)) + bytes(rest[first:]) + bytes(len(t) << 1 & 255 for t in sorted(texts))
open(os.path.join(out, '6-by-text-table-in.img'), 'wb').write(b); print('6 table', bigt)
