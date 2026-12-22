#!/usr/bin/env python3
# wasm-info.py WASM [--funcs]: the sections of a core module (id, bytes), its counts of
# imported and defined functions, and with --funcs each defined function's index, body size
# and count of locals (declared, not the parameters).
import sys
def leb(b, i):
    r = 0; s = 0
    while True:
        x = b[i]; i += 1
        r |= (x & 0x7f) << s; s += 7
        if x < 0x80: return r, i
def main():
    b = open(sys.argv[1], 'rb').read()
    assert b[:4] == b'\0asm', 'not a wasm binary'
    if b[4:8] != b'\x01\0\0\0':
        print('not a core module (a component?)'); return
    i = 8
    names = {0:'custom',1:'type',2:'import',3:'function',4:'table',5:'memory',6:'global',7:'export',8:'start',9:'element',10:'code',11:'data',12:'datacount',13:'tag'}
    nimp = 0; ndef = 0; bodies = []
    secs = []
    while i < len(b):
        sid = b[i]; i += 1
        size, i = leb(b, i)
        start = i
        if sid == 2:
            n, j = leb(b, i)
            for _ in range(n):
                l, j = leb(b, j); j += l
                l, j = leb(b, j); j += l
                kind = b[j]; j += 1
                if kind == 0:
                    _, j = leb(b, j); nimp += 1
                elif kind == 1:
                    j += 1  # reftype (abbreviated) -- good enough for our modules
                    fl = b[j]; j += 1
                    _, j = leb(b, j)
                    if fl & 1: _, j = leb(b, j)
                elif kind == 2:
                    fl = b[j]; j += 1
                    _, j = leb(b, j)
                    if fl & 1: _, j = leb(b, j)
                elif kind == 3:
                    j += 2
                elif kind == 4:
                    j += 1; _, j = leb(b, j)
        elif sid == 3:
            ndef, _ = leb(b, i)
        elif sid == 10:
            n, j = leb(b, i)
            for k in range(n):
                sz, j = leb(b, j)
                body_start = j
                nl, q = leb(b, j)
                locals_ = 0
                for _ in range(nl):
                    c, q = leb(b, q)
                    # value type: one byte, or a ref type with a heap type
                    t = b[q]; q += 1
                    if t in (0x63, 0x64):
                        _, q = leb(b, q)
                    locals_ += c
                bodies.append((k, sz, locals_))
                j = body_start + sz
        secs.append((names.get(sid, str(sid)), size))
        i = start + size
    print('bytes', len(b))
    for n, s in secs: print(f'section {n:10s} {s:9d}')
    print('imported functions', nimp, 'defined', ndef)
    if '--funcs' in sys.argv:
        for k, sz, lc in bodies:
            print(f'F\t{nimp + k}\t{sz}\t{lc}')
main()
