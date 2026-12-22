#!/usr/bin/env python3
"""datacensus.py MODULE [DATA_MAP [DETAIL]]: a packed module's initial memory by what it holds.

MODULE: a module whose active data `WasmDataPack` packed (LZ4 sequences in its last passive
segment). The sequences are decoded, and every packed byte is charged to the memory bytes it
makes: a literal to its byte, a sequence's token and count bytes over the bytes the sequence
makes, a match's distance and length bytes over the bytes it copies. So the rows sum to the
packed segment.

DATA_MAP: what `-Drontolisp.wasm.debug-data-map=FILE` (census.diff) wrote where the module was
compiled: a line an entry of the string table (kind, address, bytes, the callers, the text).
Without it, the whole image is one row. DETAIL: a category's name, to list its largest entries.
"""
import re
import sys
from collections import defaultdict

sys.path.insert(0, __file__.rsplit('/', 1)[0])
from wasmsec import data_segments, leb, sections  # noqa: E402


def sleb(b, p):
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
            return r, p


def packed_segment(b):
    """The packed segment's bytes and the address its decoder writes from."""
    secs = {sid: (lo, hi) for sid, start, lo, hi in sections(b)}
    lo, hi = secs[11]
    segs = data_segments(b, lo, hi)
    flag, off, at, ln, head = segs[-1]
    assert flag == 1, 'the last segment is not passive'
    blob = b[at:at + ln]
    index = len(segs) - 1
    # the decoder: the start function
    start, _ = leb(b, secs[8][0])
    imported = 0
    if 2 in secs:
        ilo, ihi = secs[2]
        n, p = leb(b, ilo)
        for _ in range(n):
            for _ in range(2):
                ln2, p = leb(b, p)
                p += ln2
            kind = b[p]
            p += 1
            if kind == 0:
                imported += 1
                _, p = leb(b, p)
            elif kind == 1:
                p += 1
                flags, p = leb(b, p)
                _, p = leb(b, p)
                if flags & 1:
                    _, p = leb(b, p)
            elif kind == 2:
                flags, p = leb(b, p)
                _, p = leb(b, p)
                if flags & 1:
                    _, p = leb(b, p)
            elif kind == 3:
                p += 2
            elif kind == 4:
                p += 1
                _, p = leb(b, p)
    clo, chi = secs[10]
    n, p = leb(b, clo)
    body = None
    for i in range(n):
        size, p = leb(b, p)
        if i == start - imported:
            body = (p, p + size)
        p += size
    q, end = body
    runs, q = leb(b, q)
    for _ in range(runs):
        _, q = leb(b, q)
        if b[q] in (0x63, 0x64):
            q += 1
            _, q = sleb(b, q)
        else:
            q += 1
    assert b[q] == 0x41 and b[q + 1] == 0x00, 'not the LZ4 decoder'
    q += 2
    assert b[q] == 0x41
    length, q = sleb(b, q + 1)
    assert length == ln, (length, ln)
    assert b[q] == 0xFB
    op, q = leb(b, q + 1)
    assert op == 9, 'array.new_data expected'
    _, q = leb(b, q)
    seg, q = leb(b, q)
    assert seg == index
    assert b[q] == 0x21
    _, q = leb(b, q + 1)
    assert b[q] == 0xFC
    op, q = leb(b, q + 1)
    assert op == 9, 'data.drop expected'
    _, q = leb(b, q)
    assert b[q] == 0x41
    base, q = sleb(b, q + 1)
    return blob, base, segs, (body[1] - body[0])


def decode(blob):
    """The image and, per image byte, the packed bytes charged to it."""
    out = bytearray()
    cost = []
    p = 0
    n = len(blob)
    while p < n:
        start = p
        tok = blob[p]
        p += 1
        lit = tok >> 4
        if lit == 15:
            while True:
                x = blob[p]
                p += 1
                lit += x
                if x != 255:
                    break
        head = p - start
        lit_at = len(out)
        out += blob[p:p + lit]
        p += lit
        if p >= n:
            # the last sequence has no match
            share = head / lit if lit else 0.0
            cost += [1.0 + share] * lit
            if not lit:
                cost[-1] += head
            break
        mstart = p
        dist = blob[p] | blob[p + 1] << 8
        p += 2
        m = tok & 15
        if m == 15:
            while True:
                x = blob[p]
                p += 1
                m += x
                if x != 255:
                    break
        m += 4
        mcost = p - mstart
        made = lit + m
        cost += [1.0 + head / made] * lit
        src = len(out) - dist
        for i in range(m):
            out.append(out[src + i])
        cost += [mcost / m + head / made] * m
        assert len(out) == lit_at + lit + m
    return bytes(out), cost


RESOURCE = re.compile(r'^(<\?xml|<!--|<xsd:|<!DOCTYPE|<beans|#|[A-Za-z0-9_.-]+=)')


def category(kind, who, text, length):
    """What an entry of the string table is, by who placed it and what it says."""
    frames = who.split('<')
    first = frames[0].split(':')[0]
    if kind == 'B':
        if 'compileIntVector' in who:
            return 'packed integer vectors: ' + ('the start-up image' if length > 400000 else 'other literals')
        if 'WasmInstanceLayouts.emit' in who:
            return 'structure layouts: the records'
        return 'blob: ' + frames[0]
    if 'WasmInstanceLayouts' in who:
        return 'structure layouts: tags and slot names'
    if 'ReferencePipeline' in first:
        return 'names placed by a stream (the function names, the symbols)'
    if 'internSpelledLiteral' in who or 'compileUnspelledLiteral' in who:
        body = text[1:] if text.startswith('"') else text
        if length >= 4096:
            return 'literal: ' + body[:44]
        if body.startswith('the class ') or 'cannot be read' in body or 'cannot be linked' in body or 'cannot find symbol' in body:
            return 'literals: what a class the compile could not read throws'
        if body.startswith('Manifest-Version'):
            return 'literals: jar manifests'
        if length >= 256:
            return 'literals: other, 256 B to 4 KB'
        return 'literals: other, under 256 B'
    return 'strings: ' + first


def main():
    module = open(sys.argv[1], 'rb').read()
    blob, base, segs, decoder = packed_segment(module)
    image, cost = decode(blob)
    total = sum(cost)
    print(f'packed segment {len(blob):,} B -> image {len(image):,} B at {base} (zeros {image.count(0):,}); '
          f'decoder {decoder} B; charged {total:,.1f}')
    for i, (flag, off, at, ln, head) in enumerate(segs[:-1]):
        print(f'  other segment {i}: {"passive" if flag == 1 else "active@" + str(off)} {ln:,} B')
    if len(sys.argv) < 3:
        return
    detail = sys.argv[3] if len(sys.argv) > 3 else None
    prefix = [0.0]
    for c in cost:
        prefix.append(prefix[-1] + c)

    def charged(a, z):
        a = max(a - base, 0)
        z = min(z - base, len(image))
        return prefix[z] - prefix[a] if z > a else 0.0

    rows = defaultdict(lambda: [0, 0, 0.0, 0])
    entries = defaultdict(list)
    covered = []
    table_base = None
    table_len = None
    for line in open(sys.argv[2], encoding='utf-8'):
        f = line.rstrip('\n').split('\t')
        if f[0] == 'base':
            table_base = int(f[1])
            table_len = int(f[2])
            continue
        if f[0] not in ('S', 'B'):
            continue
        kind, off, ln, who = f[0], int(f[1]), int(f[2]), f[3]
        text = f[4] if len(f) > 4 else ''
        cat = category(kind, who, text, ln)
        a = max(off - base, 0)
        z = min(off + ln - base, len(image))
        live = sum(1 for x in image[a:z] if x) if z > a else 0
        c = charged(off, off + ln)
        r = rows[cat]
        r[0] += 1
        r[1] += ln
        r[2] += c
        r[3] += live
        covered.append((off, off + ln))
        entries[cat].append((c, ln, live, who, text))
    covered.sort()
    gaps = 0.0
    gap_bytes = 0
    at = base
    for a, z in covered:
        if a > at:
            gaps += charged(at, a)
            gap_bytes += a - at
        at = max(at, z)
    tail = charged(at, base + len(image))
    print(f'string table at {table_base}, {table_len:,} B; image ends at {base + len(image)}')
    print(f'{"what":<78} {"entries":>8} {"memory B":>11} {"nonzero":>10} {"packed B":>11} {"share":>7}')
    for cat, r in sorted(rows.items(), key=lambda kv: -kv[1][2]):
        print(f'{cat[:78]:<78} {r[0]:>8,} {r[1]:>11,} {r[3]:>10,} {r[2]:>11,.0f} {100.0 * r[2] / total:6.2f}%')
    print(f'{"(between entries: padding, the words in front of the table)":<78} {"":>8} {gap_bytes:>11,} {"":>10} {gaps:>11,.0f}')
    print(f'{"(behind the last entry: the case tables, the intern table)":<78} {"":>8} {base + len(image) - at:>11,} {"":>10} {tail:>11,.0f}')
    print(f'{"total":<78} {"":>8} {len(image):>11,} {"":>10} {sum(r[2] for r in rows.values()) + gaps + tail:>11,.0f}')
    if detail:
        for cat in entries:
            if detail == 'all' or detail in cat:
                print()
                print(cat)
                for c, ln, live, who, text in sorted(entries[cat], reverse=True)[:40]:
                    print(f'  {c:>9,.0f} {ln:>8,} {live:>8,}  {who[:90]}  {text[:60]}')


if __name__ == '__main__':
    main()
