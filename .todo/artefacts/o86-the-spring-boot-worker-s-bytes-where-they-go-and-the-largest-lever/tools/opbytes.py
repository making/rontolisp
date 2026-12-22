#!/usr/bin/env python3
"""opbytes.py FUNC.wat...: the bytes of functions by instruction (computed from the text)."""
import sys, re, collections
def leb(n):
    c = 1
    while n >= 128:
        n >>= 7; c += 1
    return c
def sleb(v):
    n = 1
    while not (-64 <= v < 64):
        v >>= 7; n += 1
    return n
by = collections.Counter(); cnt = collections.Counter()
total = 0
for path in sys.argv[1:]:
    for raw in open(path):
        l = re.sub(r' \(;@?\d*;\)', '', raw.strip())
        l = re.sub(r';; label = @\d+', '', l).strip()
        if not l or l.startswith('(func') or l == ')':
            continue
        if l.startswith('(local'):
            by['locals decl'] += 3; continue
        p = l.split()
        op = p[0]
        if op == 'br_table':
            n = 1 + leb(len(p) - 2) + sum(leb(int(x)) for x in p[1:])
        elif op in ('local.get', 'local.set', 'local.tee', 'global.get', 'global.set', 'call', 'return_call', 'br', 'br_if', 'ref.func', 'throw'):
            n = 1 + leb(int(p[1]))
        elif op == 'i32.const' or op == 'i64.const':
            n = 1 + sleb(int(p[1]))
        elif op in ('ref.cast', 'ref.test'):
            n = 3
        elif op in ('struct.get', 'struct.set', 'array.new_fixed'):
            n = 2 + leb(int(p[1])) + leb(int(p[2]))
        elif op in ('struct.new', 'array.get', 'array.set', 'array.new', 'array.new_default'):
            n = 2 + leb(int(p[1]))
        elif op == 'array.len':
            n = 2
        elif op == 'ref.null':
            n = 2
        elif op in ('block', 'loop', 'if'):
            n = 2
        elif op.startswith('i32.load') or op.startswith('i32.store') or op.startswith('i64.load'):
            n = 3
        else:
            n = 1
        by[op] += n; cnt[op] += 1; total += n
print('total', total)
for op, n in by.most_common(30):
    print('%-18s %7d  %8d B  %5.1f%%' % (op, cnt[op], n, 100.0 * n / total))
