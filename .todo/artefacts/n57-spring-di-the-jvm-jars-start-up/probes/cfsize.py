# cfsize.py JAR: bytes of a class file by part: the constant pool by entry kind, and attributes by name (Code's own nested)
import sys, zipfile, struct, collections
tot = collections.Counter()
def u2(b, o): return struct.unpack_from('>H', b, o)[0]
def u4(b, o): return struct.unpack_from('>I', b, o)[0]
z = zipfile.ZipFile(sys.argv[1])
for info in z.infolist():
    n = info.filename
    if not n.endswith('.class') or n.startswith('am/'): continue
    b = z.read(n); o = 8; cnt = u2(b, o); o += 2; i = 1; utf = {}
    while i < cnt:
        t = b[o]; start = o
        if t == 1:
            l = u2(b, o + 1); utf[i] = b[o+3:o+3+l].decode('utf-8', 'replace'); o += 3 + l; kind = 'Utf8'
        elif t in (3, 4): o += 5; kind = 'Int/Float'
        elif t in (5, 6): o += 9; kind = 'Long/Double'; i += 1
        elif t in (7, 8, 16, 19, 20): o += 3; kind = {7:'Class',8:'String',16:'MethodType',19:'Module',20:'Package'}[t]
        elif t in (9, 10, 11, 12, 17, 18): o += 5; kind = 'Ref/NAT/Dyn'
        elif t == 15: o += 4; kind = 'MethodHandle'
        else: raise Exception(f'tag {t}')
        tot['pool ' + kind] += o - start; i += 1
    o += 6; ic = u2(b, o); o += 2 + 2 * ic
    def attrs(o, prefix):
        ac = u2(b, o); o += 2
        for _ in range(ac):
            name = utf.get(u2(b, o)); l = u4(b, o + 2)
            if name == 'Code':
                body = o + 6; cl = u4(b, body + 4); tot[prefix + 'Code bytecode'] += cl
                p = body + 8 + cl; et = u2(b, p); tot[prefix + 'Code exception table'] += 2 + 8 * et; p += 2 + 8 * et
                tot[prefix + 'Code header'] += 6 + 8
                attrs(p, prefix + 'Code/')
            else:
                tot[prefix + name] += 6 + l
            o += 6 + l
        return o
    for kind in ('field', 'method'):
        c = u2(b, o); o += 2
        for _ in range(c):
            tot[kind + ' info'] += 8; o += 6; o = attrs(o, kind + ' ')
    attrs(o, 'class ')
    tot['FILE'] += len(b)
for k, v in tot.most_common(): print(f'{v:10} {100*v/tot["FILE"]:5.1f}% {k}')
