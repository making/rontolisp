"""bound.py PRE DUMP OUTDIR: images of the memory for PackSize: as it is, the moved texts in one block in their order / as they lie, the holes closed."""
import sys, os
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from mod import *
m = Mod(sys.argv[1]); out = sys.argv[3]; os.makedirs(out, exist_ok=True)
room = []; texts = []
for l in open(sys.argv[2]):
    k, a, b = l.split()
    if k == 'room': room.append((int(a), int(b)))
    elif k == 'text': texts.append((int(a), int(b)))
img = m.img; lo = m.lo
def w(n, d):
    open(os.path.join(out, n + '.img'), 'wb').write(d); print(n, len(d))
w('0-as-is', img[lo:])
# the rest: the image without the rooms
def rest(insert):
    r = bytearray(); p = lo; first = True
    for a, b in room:
        r += img[p:a]; p = b
        if first: r += insert; first = False
    r += img[p:]
    return bytes(r)
w('1-closed-as-they-lie', rest(b''.join(img[a:b] for a, b in sorted(texts))))
w('2-closed-by-text', rest(b''.join(img[a:b] for a, b in texts)))
w('3-rest-alone', rest(b''))
# holes kept, texts at the end, for what the holes alone are
z = bytearray(img[lo:])
for a, b in room: z[a-lo:b-lo] = bytes(b-a)
w('4-holes', bytes(z))
w('5-holes-by-text-behind', bytes(z) + b''.join(img[a:b] for a, b in texts))
w('6-holes-lie-behind', bytes(z) + b''.join(img[a:b] for a, b in sorted(texts)))
# sorted text of each run by itself (no text leaves its run)
q = bytearray(img[lo:])
for a, b in room:
    mine = [t for t in texts if a <= t[0] < b]
    d = b''.join(img[x:y] for x, y in mine)
    q[a-lo:b-lo] = d + bytes(b-a-len(d))
w('7-sorted-in-each-run', bytes(q))
