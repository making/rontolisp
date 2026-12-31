"""mod.py: a module read: sections, segments, memory image, the literals' table."""
import re, zlib, collections
def leb(b, p, signed=False):
    r = s = 0
    while True:
        x = b[p]; p += 1; r |= (x & 127) << s; s += 7
        if x < 128:
            return (r - (1 << s) if signed and x & 64 else r), p
class Mod:
    def __init__(self, path):
        self.b = b = open(path, 'rb').read()
        self.sections = {}
        p = 8
        while p < len(b):
            sec = b[p]; size, p = leb(b, p + 1)
            self.sections.setdefault(sec, []).append((p, p + size))
            p += size
        self.segments = []
        if 11 in self.sections:
            p, e = self.sections[11][0]
            n, q = leb(b, p)
            for _ in range(n):
                f, q = leb(b, q); at = None
                if f == 0:
                    at, q = leb(b, q + 1, True); q += 1
                l, q = leb(b, q)
                self.segments.append((at, b[q:q + l])); q += l
        self.lo = min((a for a, d in self.segments if a is not None), default=0)
        hi = max((a + len(d) for a, d in self.segments if a is not None), default=0)
        img = bytearray(hi)
        for a, d in self.segments:
            if a is not None: img[a:a + len(d)] = d
        self.img = bytes(img)
        self.passive = [d for a, d in self.segments if a is None]
def sept(t, q):
    r = 0
    while True:
        x = t[q]; q += 1; r = r << 7 | x & 127
        if x < 128: return r, q
def decode(t, start):
    q = 0; end = start; L = []
    while q < len(t):
        v, q = sept(t, q)
        L.append((end, v >> 1)); end += v >> 1
        if v & 1:
            g, q = sept(t, q); end += g
    return L
def runs(t, img, start):
    """the literals of a table of runs (WasmLiteralArray.shape) of which the first is at START, or None where it is not"""
    q = 0; end = start; L = []
    while q < len(t):
        v, q = sept(t, q)
        for _ in range(1 if v & 1 else v >> 2):
            if v & 1: at = end + (v >> 2)
            elif img[end:end + 1] != b'"': return None
            else: at = img.find(b'"', end + 1) + 1
            if at < end or at > len(img): return None
            L.append((end, at - end)); end = at
        if v & 2:
            g, q = sept(t, q); end += g
    return L
def literals(m, table=-1):
    """the literals of the table (the last passive segment by default): (offset, length), by trying where it starts"""
    t = m.passive[table]
    for start in range(m.lo, len(m.img)):
        L = runs(t, m.img, start)
        if L: return L
    base = decode(t, 0)
    big = sorted(((l, o) for o, l in base), reverse=True)[:12]
    texts = collections.defaultdict(list)
    for x in re.finditer(rb'"[^"]*"', m.img): texts[len(x[0])].append(x.start())
    votes = collections.Counter()
    for l, o in big:
        for at in texts.get(l, []): votes[at - o] += 1
    s = votes.most_common(1)[0][0] if votes else 0
    return [(o + s, l) for o, l in base]
