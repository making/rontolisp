#!/usr/bin/env python3
"""arms.py FUNC.wat...: the arms of a ladder function (the instruction runs between `end`s behind
the br_table), how many are the same text as an earlier arm of that function, and an estimate
of their bytes."""
import sys, re, collections
def leb(n):
    c = 1
    while n >= 128:
        n >>= 7; c += 1
    return c
def size(ins):
    p = ins.split()
    op = p[0]
    if op in ('local.get', 'local.set', 'local.tee', 'global.get', 'global.set', 'call', 'return_call', 'br', 'br_if', 'ref.func'):
        return 1 + leb(int(p[1]))
    if op == 'i32.const':
        v = int(p[1]); n = 1
        while not (-64 <= v < 64):
            v >>= 7; n += 1
        return 1 + n
    if op == 'i64.const':
        v = int(p[1]); n = 1
        while not (-64 <= v < 64):
            v >>= 7; n += 1
        return 1 + n
    if op in ('ref.cast', 'ref.test'):
        return 3
    if op == 'struct.get' or op == 'struct.set':
        return 2 + leb(int(p[1])) + leb(int(p[2]))
    if op == 'struct.new':
        return 2 + leb(int(p[1]))
    if op == 'array.new_fixed':
        return 2 + leb(int(p[1])) + leb(int(p[2]))
    if op in ('array.get', 'array.set', 'array.len'):
        return 3 if op != 'array.len' else 2
    if op == 'ref.null':
        return 2
    if op in ('i32.load', 'i32.load8_u', 'i32.store'):
        return 3
    if op == 'throw':
        return 2
    if op == 'if' or op == 'block' or op == 'loop':
        return 2
    return 1
tot_dup = 0; tot_dup_bytes = 0; tot_arms = 0; tot_arm_bytes = 0
per = []
for path in sys.argv[1:]:
    lines = [re.sub(r' \(;@\d+;\)', '', l.strip()) for l in open(path)]
    # arms: after the last br_table... take every run between 'end' lines that ends in a terminator
    arms = []; cur = []
    depth_if = 0
    for l in lines:
        if l.startswith('(func') or l.startswith('(local') or l == ')':
            continue
        if l.startswith('block'):
            cur = []
            continue
        if l.startswith('br_table'):
            cur = []
            continue
        if l.startswith('if') or l.startswith('loop'):
            depth_if += 1
            cur.append(l); continue
        if l == 'end':
            if depth_if > 0:
                depth_if -= 1
                cur.append(l); continue
            if cur:
                arms.append(tuple(cur))
            cur = []
            continue
        cur.append(l)
    seen = collections.Counter()
    dup = 0; dup_bytes = 0; arm_bytes = 0
    for a in arms:
        b = sum(size(i) for i in a) + 1
        arm_bytes += b
        last = a[-1].split()[0]
        if last in ('return_call', 'return', 'unreachable', 'br', 'throw') and not any(i.split()[0] in ('br', 'br_if') for i in a[:-1]) and not (last == 'br'):
            if seen[a]:
                dup += 1; dup_bytes += b
            seen[a] += 1
    per.append((path.split('/')[-1], len(arms), arm_bytes, dup, dup_bytes))
    tot_dup += dup; tot_dup_bytes += dup_bytes; tot_arms += len(arms); tot_arm_bytes += arm_bytes
for p in sorted(per, key=lambda p: -p[4])[:25]:
    print('%-22s arms %5d  %7d B  same as an earlier arm %5d  %7d B' % p)
print('total arms', tot_arms, tot_arm_bytes, 'B; duplicates', tot_dup, tot_dup_bytes, 'B')
