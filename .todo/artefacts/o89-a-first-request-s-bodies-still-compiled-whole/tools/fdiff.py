#!/usr/bin/env python3
# fdiff.py BEFORE.wasm AFTER.wasm [LISTING]: the functions whose code entries differ in size,
# the functions appended, and each section's bytes; names from a [func-size] listing.
import sys
def leb(b, p):
    r = 0; s = 0
    while True:
        x = b[p]; p += 1
        r |= (x & 0x7f) << s; s += 7
        if not x & 0x80: return r, p
def sections(b):
    p = 8; out = []
    while p < len(b):
        sid = b[p]; p += 1
        size, p = leb(b, p)
        out.append((sid, p, size)); p += size
    return out
def code_sizes(b):
    for sid, p, size in sections(b):
        if sid == 10:
            n, p = leb(b, p); sizes = []
            for i in range(n):
                s, p = leb(b, p); sizes.append(s); p += s
            return sizes
    return []
def imports(b):
    for sid, p, size in sections(b):
        if sid == 2:
            n, p = leb(b, p); c = 0
            for i in range(n):
                l, p = leb(b, p); p += l
                l, p = leb(b, p); p += l
                kind = b[p]; p += 1
                if kind == 0:
                    c += 1; _, p = leb(b, p)
                elif kind == 1:
                    p += 1 if b[p] not in (0x63, 0x64) else 2
                    f = b[p]; p += 1; _, p = leb(b, p)
                    if f & 1: _, p = leb(b, p)
                elif kind == 2:
                    f = b[p]; p += 1; _, p = leb(b, p)
                    if f & 1: _, p = leb(b, p)
                elif kind == 3:
                    if b[p] in (0x63, 0x64): p += 1; _, p = leb(b, p)
                    else: p += 1
                    p += 1
                elif kind == 4:
                    p += 1; _, p = leb(b, p)
            return c
    return 0
a = open(sys.argv[1], 'rb').read(); b = open(sys.argv[2], 'rb').read()
names = {}
if len(sys.argv) > 3:
    for line in open(sys.argv[3], errors='replace'):
        if line.startswith('[func-size]'):
            parts = line.rstrip('\n').split('\t')
            try: names[int(parts[1])] = parts[2]
            except Exception: pass
sa = code_sizes(a); sb = code_sizes(b); ni = imports(a)
names_sec = {1:'type',2:'import',3:'function',4:'table',5:'memory',6:'global',7:'export',8:'start',9:'element',10:'code',11:'data',12:'datacount',13:'tag',0:'custom'}
da = {sid: size for sid, p, size in sections(a)}; db = {sid: size for sid, p, size in sections(b)}
for sid in sorted(set(da) | set(db)):
    if da.get(sid, 0) != db.get(sid, 0):
        print(f'section {names_sec.get(sid, sid)}: {da.get(sid, 0)} -> {db.get(sid, 0)} ({db.get(sid, 0) - da.get(sid, 0):+d})')
changed = [(i, sa[i], sb[i]) for i in range(len(sa)) if sa[i] != sb[i]]
print(f'{len(changed)} functions changed, {len(sb) - len(sa)} appended ({sum(sb[len(sa):])} B of bodies)')
for i, x, y in sorted(changed, key=lambda c: c[2] - c[1]):
    print(f'  {x:7d} -> {y:6d} ({y - x:+7d})  #{i + ni} {names.get(i + ni, "?")[:100]}')
