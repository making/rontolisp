#!/usr/bin/env python3
"""wasmsec.py MODULE: the module's sections, a line each, summing to the file.

Each row: the section, its bytes with the id and size prefix, the payload's bytes and its count.
Then the data segments (mode, bytes) and, of the globals and the types, the bytes by kind.
"""
import sys

NAMES = {0: 'custom', 1: 'type', 2: 'import', 3: 'function', 4: 'table', 5: 'memory', 6: 'global',
         7: 'export', 8: 'start', 9: 'element', 10: 'code', 11: 'data', 12: 'data count', 13: 'tag'}


def leb(b, p):
    r = 0
    s = 0
    while True:
        x = b[p]
        p += 1
        r |= (x & 0x7F) << s
        s += 7
        if not x & 0x80:
            return r, p


def sections(b):
    assert b[:4] == b'\0asm'
    p = 8
    out = []
    while p < len(b):
        start = p
        sid = b[p]
        p += 1
        size, p = leb(b, p)
        out.append((sid, start, p, p + size))
        p += size
    return out


def data_segments(b, lo, hi):
    n, p = leb(b, lo)
    segs = []
    for _ in range(n):
        s0 = p
        flag, p = leb(b, p)
        off = None
        if flag == 0:
            assert b[p] == 0x41, hex(b[p])
            p += 1
            # signed leb
            r = 0
            s = 0
            while True:
                x = b[p]
                p += 1
                r |= (x & 0x7F) << s
                s += 7
                if not x & 0x80:
                    if x & 0x40:
                        r -= 1 << s
                    break
            off = r
            assert b[p] == 0x0B
            p += 1
        elif flag == 2:
            raise SystemExit('memory index segment')
        ln, p = leb(b, p)
        segs.append((flag, off, p, ln, p - s0))
        p += ln
    assert p == hi
    return segs


def main():
    path = sys.argv[1]
    b = open(path, 'rb').read()
    total = 8
    print(f'{"section":<12} {"bytes":>10} {"payload":>10} {"count":>8}  share')
    print(f'{"header":<12} {8:>10}')
    rows = []
    for sid, start, lo, hi in sections(b):
        size = hi - start
        total += size
        count = ''
        if sid in (1, 2, 3, 4, 5, 6, 7, 9, 10, 11, 13):
            count, _ = leb(b, lo)
        elif sid == 12:
            count, _ = leb(b, lo)
        name = NAMES.get(sid, str(sid))
        if sid == 0:
            ln, q = leb(b, lo)
            name = 'custom:' + b[q:q + ln].decode('utf-8', 'replace')
        rows.append((name, size, hi - lo, count))
    for name, size, payload, count in rows:
        print(f'{name:<12} {size:>10,} {payload:>10,} {str(count):>8}  {100.0 * size / len(b):6.2f}%')
    print(f'{"total":<12} {total:>10,}  (file {len(b):,})')
    assert total == len(b)
    for sid, start, lo, hi in sections(b):
        if sid == 11:
            for i, (flag, off, p, ln, head) in enumerate(data_segments(b, lo, hi)):
                mode = 'passive' if flag == 1 else f'active@{off}'
                print(f'  data segment {i}: {mode} {ln:,} B (+{head} B head)')


if __name__ == '__main__':
    main()
