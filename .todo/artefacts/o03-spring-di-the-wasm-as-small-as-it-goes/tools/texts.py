#!/usr/bin/env python3
"""texts.py MODULE [N]: the N longest texts a module's memory image holds between two quotes, and what each costs.

MODULE is one whose memory is not packed (written in front of `WasmDataPack`): the image is its active data segments.
A text's cost is what `zlib -9` of the image is longer with it than without, which other texts of its words keep below
its own compressed size."""
import re
import sys
import zlib


def leb(b, p, signed=False):
    r = s = 0
    while True:
        x = b[p]
        p += 1
        r |= (x & 127) << s
        s += 7
        if x < 128:
            return (r - (1 << s) if signed and x & 64 else r), p


def image(path):
    b = open(path, 'rb').read()
    img = bytearray()
    p = 8
    while p < len(b):
        section = b[p]
        size, p = leb(b, p + 1)
        if section == 11:
            count, q = leb(b, p)
            for _ in range(count):
                flag, q = leb(b, q)
                at = None
                if flag == 0:
                    at, q = leb(b, q + 1, True)
                    q += 1
                length, q = leb(b, q)
                if at is not None:
                    img.extend(bytes(max(0, at + length - len(img))))
                    img[at:at + length] = b[q:q + length]
                q += length
        p += size
    return bytes(img)


def main():
    img = image(sys.argv[1])
    count = int(sys.argv[2]) if len(sys.argv) > 2 else 24
    whole = len(zlib.compress(img, 9))
    print(len(img), 'bytes, zlib', whole)
    texts = sorted(re.finditer(rb'"([^"]{1000,})"', img), key=lambda m: m.start() - m.end())
    for m in texts[:count]:
        rest = len(zlib.compress(img[:m.start(1)] + img[m.end(1):], 9))
        print(f'{len(m[1]):8d} {whole - rest:7d}  {m[1][:60]!r}')


main()
