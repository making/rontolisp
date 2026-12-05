# frames.py JAR...: stack-map frames, code bytes and class bytes of a jar's program classes
import sys, zipfile, struct
def u2(b, o): return struct.unpack_from('>H', b, o)[0]
def u4(b, o): return struct.unpack_from('>I', b, o)[0]
for jar in sys.argv[1:]:
    z = zipfile.ZipFile(jar); frames = code = total = 0
    for info in z.infolist():
        n = info.filename
        if not n.endswith('.class') or n.startswith('am/'): continue
        b = z.read(n); total += len(b); o = 8; cnt = u2(b, o); o += 2; i = 1; utf = {}
        while i < cnt:
            t = b[o]
            if t == 1:
                l = u2(b, o + 1); utf[i] = b[o+3:o+3+l]; o += 3 + l
            elif t in (3, 4): o += 5
            elif t in (5, 6): o += 9; i += 1
            elif t in (7, 8, 16, 19, 20): o += 3
            elif t in (9, 10, 11, 12, 17, 18): o += 5
            elif t == 15: o += 4
            i += 1
        o += 6; ic = u2(b, o); o += 2 + 2 * ic
        def attrs(o):
            global frames, code
            ac = u2(b, o); o += 2
            for _ in range(ac):
                name = utf.get(u2(b, o)); l = u4(b, o + 2)
                if name == b'Code':
                    body = o + 6; cl = u4(b, body + 4); code += cl
                    p = body + 8 + cl; et = u2(b, p); p += 2 + 8 * et
                    attrs(p)
                elif name == b'StackMapTable':
                    frames += u2(b, o + 6)
                o += 6 + l
            return o
        for kind in ('field', 'method'):
            c = u2(b, o); o += 2
            for _ in range(c):
                o += 6; o = attrs(o)
    print(f'{jar}: {frames} frames, {code} B of code, {total} B of classes')
