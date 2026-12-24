#!/usr/bin/env python3
"""hist.py DUMP [N]: the code section's bytes by mnemonic, and the commonest runs of 2..5 instructions by bytes.

DUMP is `wasm-tools dump MODULE`. A run's locals, labels, constants and indices are left out of what tells it from
another; the runs overlap, so a run's bytes are no sum over the list.
"""
import collections
import os
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from dumpfn import functions  # noqa: E402

N = int(sys.argv[2]) if len(sys.argv) > 2 else 40


def norm(mn, ops):
    if mn in ('local_get', 'local_set', 'local_tee', 'br', 'br_if', 'br_on_null', 'br_on_non_null', 'i32_const', 'i64_const'):
        return mn
    if mn == 'br_on_cast_fail' or mn == 'br_on_cast':
        return mn + ' ' + re.sub(r'relative_depth:\d+ ', '', ops)
    if mn in ('call', 'return_call', 'global_get', 'global_set'):
        return mn
    return (mn + ' ' + ops).strip()


def main():
    by = collections.Counter()
    cnt = collections.Counter()
    grams = collections.Counter()
    gcnt = collections.Counter()
    total = 0
    nf = 0
    for idx, size, rows in functions(sys.argv[1]):
        nf += 1
        total += size
        seq = []
        for mn, ops, sz in rows:
            by[mn] += sz
            cnt[mn] += 1
            seq.append((norm(mn, ops), sz))
        for n in (2, 3, 4, 5):
            for j in range(len(seq) - n + 1):
                key = ' ; '.join(s for s, _ in seq[j:j + n])
                grams[key] += sum(z for _, z in seq[j:j + n])
                gcnt[key] += 1
    print('functions', nf, 'bytes', total)
    for mn, b in by.most_common(N):
        print(f'{b:10,d} B {cnt[mn]:8,d}  {b / total * 100:5.1f}%  {mn}')
    print('--- runs')
    for key, b in grams.most_common(N * 2):
        print(f'{b:10,d} B {gcnt[key]:8,d}  {key[:230]}')


main()
