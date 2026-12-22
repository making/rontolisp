#!/usr/bin/env python3
"""mkmodule.py IMAGE BASE OUT.wasm: a module whose memory starts as IMAGE at BASE (one active segment),
with a function doing nothing and its memory exported: what a data pack is given."""
import sys


def uleb(n):
    out = bytearray()
    while True:
        b = n & 0x7F
        n >>= 7
        if n:
            out.append(b | 0x80)
        else:
            out.append(b)
            return bytes(out)


def sleb(n):
    out = bytearray()
    while True:
        b = n & 0x7F
        n >>= 7
        if (n == 0 and not b & 0x40) or (n == -1 and b & 0x40):
            out.append(b)
            return bytes(out)
        out.append(b | 0x80)


def section(sid, payload):
    return bytes([sid]) + uleb(len(payload)) + payload


image = open(sys.argv[1], 'rb').read()
base = int(sys.argv[2])
pages = (base + len(image) + 65535) // 65536 + 16
module = b'\0asm\x01\0\0\0'
module += section(1, uleb(1) + b'\x60\x00\x00')
module += section(3, uleb(1) + uleb(0))
module += section(5, uleb(1) + b'\x00' + uleb(pages))
module += section(7, uleb(2) + uleb(6) + b'memory' + b'\x02\x00' + uleb(4) + b'noop' + b'\x00\x00')
module += section(10, uleb(1) + uleb(2) + b'\x00\x0b')
module += section(11, uleb(1) + b'\x00\x41' + sleb(base) + b'\x0b' + uleb(len(image)) + image)
open(sys.argv[3], 'wb').write(module)
