#!/usr/bin/env python3
"""standing.py DUMP: the slot reads and the class tests of a module that stand as the emitter wrote them.

DUMP is `wasm-tools dump MODULE`. A read is `local.get L; ref.cast (ref T) | br_on_cast_fail .. (ref T);
struct.get T 1`, a test `local.get L; br_on_cast_fail .. (ref T); struct.get T 0; i32.const K; i32.eq`, T the
instance type (the commonest of the tests). Prints how many stand, how many of a local its body assigns, a
(function, local) by its sites, and what one read at a body's start would save a never-assigned local's
plain reads (11 B and a local of 3 against 7 B a read).
"""
import collections
import os
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from dumpfn import functions  # noqa: E402


def num(ops, key):
    m = re.search(key + r':(-?\d+)', ops)
    return int(m.group(1)) if m else None


def is_test(rows, j, t=None):
    return (rows[j][0] == 'br_on_cast_fail' and rows[j + 1][0] == 'struct_get' and 'field_index:0' in rows[j + 1][1]
            and rows[j - 1][0] == 'local_get' and rows[j + 2][0] == 'i32_const' and rows[j + 3][0] == 'i32_eq'
            and (t is None or num(rows[j + 1][1], 'struct_type_index') == t))


def main():
    funcs = list(functions(sys.argv[1]))
    types = collections.Counter()
    for _, _, rows in funcs:
        for j in range(1, len(rows) - 3):
            if is_test(rows, j):
                types[num(rows[j + 1][1], 'struct_type_index')] += 1
    T = types.most_common(1)[0][0] if types else -1
    print('functions', len(funcs), 'code bytes', sum(sz for _, sz, _ in funcs), 'instance type', T)
    plain = branch = plain_b = branch_b = assigned_reads = 0
    tests = tests_b = assigned_tests = keeping = 0
    read_hist = collections.Counter()
    test_hist = collections.Counter()
    hoist = hoist_bodies = 0
    for _, _, rows in funcs:
        assigned = set()
        for mn, ops, _ in rows:
            if mn in ('local_set', 'local_tee'):
                assigned.add(num(ops, 'local_index'))
        reads = collections.defaultdict(list)
        per_test = collections.Counter()
        for j in range(1, len(rows) - 3):
            c = rows[j]
            g = rows[j + 1]
            if rows[j - 1][0] != 'local_get' or g[0] != 'struct_get' or num(g[1], 'struct_type_index') != T:
                continue
            L = num(rows[j - 1][1], 'local_index')
            size = rows[j - 1][2] + c[2] + g[2]
            if 'field_index:1' in g[1]:
                if c[0] == 'ref_cast_non_null':
                    plain += 1
                    plain_b += size
                    reads[L].append(size)
                elif c[0] == 'br_on_cast_fail':
                    branch += 1
                    branch_b += size
                else:
                    continue
                assigned_reads += L in assigned
            elif is_test(rows, j, T):
                tests += 1
                per_test[L] += 1
                assigned_tests += L in assigned
            elif c[0] == 'br_on_cast_fail' and 'field_index:0' in g[1] and rows[j + 2][0] == 'br':
                keeping += 1
        for L, sizes in reads.items():
            if L in assigned:
                continue
            read_hist[min(len(sizes), 8)] += 1
            gain = sum(s - 2 for s in sizes) - 11 - 3
            if gain > 0:
                hoist += gain
                hoist_bodies += 1
        for L, n in per_test.items():
            test_hist[min(n, 12)] += 1
    print(f'plain reads {plain:,d} ({plain_b:,d} B), behind a cast that branches {branch:,d} ({branch_b:,d} B),'
          f' of a local the body assigns {assigned_reads:,d}')
    print('a never-assigned local\'s plain reads, a (function, local) by its reads (8 = 8+):', sorted(read_hist.items()))
    print(f'one read at the body\'s start where it pays: {hoist_bodies:,d} bodies, {hoist:,d} B')
    print(f'class tests {tests:,d}, of a local the body assigns {assigned_tests:,d}; tests keeping the address {keeping:,d}')
    print('a (function, local) by its tests (12 = 12+):', sorted(test_hist.items()))


main()
