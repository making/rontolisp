# cover.py WASM BUILD.ERR OUT.wasm OUT.names: the module with every function's first
# instructions marking its index in a second memory exported as "cov" (multi-memory), and the
# names of the functions by index from the build log's [func-size] lines (a build with
# -Drontolisp.wasm.debug-func-sizes=true). Checks each line's size against the body it names.
import sys
data = open(sys.argv[1], 'rb').read()
def leb(b, i):
    r = s = 0
    while True:
        x = b[i]; i += 1
        r |= (x & 0x7f) << s; s += 7
        if not x & 0x80: return r, i
def enc(v):
    out = bytearray()
    while True:
        x = v & 0x7f; v >>= 7
        if v: out.append(x | 0x80)
        else: out.append(x); return bytes(out)
assert data[:8] == b'\0asm\x01\0\0\0'
i = 8; sections = []
while i < len(data):
    sid = data[i]; i += 1
    size, i = leb(data, i)
    sections.append((sid, data[i:i + size])); i += size
imports = 0
for sid, body in sections:
    if sid == 2:
        n, j = leb(body, 0)
        for _ in range(n):
            l, j = leb(body, j); j += l
            l, j = leb(body, j); j += l
            kind = body[j]; j += 1
            if kind == 0: imports += 1; _, j = leb(body, j)
            else: raise SystemExit('an import of kind %d' % kind)
sizes = {}; names = {}
for line in open(sys.argv[2], errors='replace'):
    if line.startswith('[func-size] ') and not line.startswith('[func-size] total'):
        q = line.rstrip('\n')[len('[func-size] '):].split('\t')
        sizes[int(q[1])] = int(q[0]); names[int(q[1])] = q[2]
mismatch = checked = 0
out = [data[:8]]
for sid, body in sections:
    if sid == 0:
        l, j = leb(body, 0)
        if body[j:j + l] != b'name': continue
    if sid == 5:
        n, j = leb(body, 0)
        body = enc(n + 1) + body[j:] + b'\x00\x01'
        covidx = n
    if sid == 7:
        n, j = leb(body, 0)
        body = enc(n + 1) + body[j:] + enc(3) + b'cov' + b'\x02' + enc(covidx)
    if sid == 10:
        n, j = leb(body, 0)
        parts = [enc(n)]
        for f in range(n):
            size, j = leb(body, j); fn = body[j:j + size]; j += size
            index = imports + f
            if index in sizes:
                checked += 1
                if sizes[index] != size: mismatch += 1
            decls, k = leb(fn, 0)
            for _ in range(decls):
                _, k = leb(fn, k)
                # a value type: one byte, or a reference type's prefix and heap type
                t = fn[k]; k += 1
                if t in (0x63, 0x64): _, k = leb(fn, k)
            mark = b'\x41\x00\x41\x01\x3a\x40' + enc(covidx) + enc(index)
            fn = fn[:k] + mark + fn[k:]
            parts.append(enc(len(fn)) + fn)
        body = b''.join(parts)
    out.append(bytes([sid]) + enc(len(body)) + body)
open(sys.argv[3], 'wb').write(b''.join(out))
with open(sys.argv[4], 'w') as f:
    for k in sorted(names): f.write(f'{k}\t{sizes[k]}\t{names[k]}\n')
print(f'imports {imports}, {len(names)} names, {checked} bodies checked, {mismatch} of another size')
