#!/usr/bin/env python3
"""duals.py DUMP NAMES: the snapshot barriers, the shadow tests of dual locals and the calls of _ub_read, _int_new by kind
of function."""
import collections
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from dumpfn import functions  # noqa: E402


def cls(name):
    if name.startswith('org.springframework') or name.startswith('com.example'):
        return 'java'
    if name.startswith(('java.', 'javax.', 'jakarta.', 'jdk.', 'sun.')):
        return 'java'
    if name.startswith('RONTOLISP::') or name.startswith('RONTOLISP:'):
        return 'RONTOLISP::'
    if name.startswith('%'):
        return '%runtime'
    if name.startswith('_toplevel') or name.startswith('_lambda') or name.startswith('__'):
        return '_toplevel/_lambda'
    if name.startswith('_func_') or name.startswith('FUNC_') or name.startswith('_'):
        return 'wasm runtime'
    if '(' in name:
        return 'java'
    return 'other'


def main():
    names = {}
    for line in open(sys.argv[2], encoding='utf-8', errors='replace'):
        p = line.rstrip('\n').split('\t')
        if len(p) >= 3:
            names[int(p[1])] = p[2]
    tot = collections.Counter()
    by = collections.defaultdict(collections.Counter)
    bts = collections.Counter()
    per = collections.defaultdict(collections.Counter)
    calls = collections.Counter()
    for idx, size, rows in functions(sys.argv[1]):
        mn = [r[0] for r in rows]
        ops = [r[1] for r in rows]
        nb = [r[2] for r in rows]
        c = cls(names.get(idx, '?%d' % idx))
        for j in range(len(rows) - 8):
            if mn[j] == 'memory_size' and mn[j + 1] == 'i32_eqz' and mn[j + 2] == 'if':
                k = j + 3
                while mn[k] in ('i64_const', 'local_set'):
                    k += 1
                if mn[k] == 'end':
                    tot['barrier'] += 1
                    bts['barrier'] += sum(nb[j:k + 1])
                    by['barrier'][c] += 1
                    per['barrier'][idx] += 1
            if mn[j] == 'local_get' and mn[j + 1] == 'global_get' and mn[j + 2] == 'ref_eq' and mn[j + 3] == 'if' and 'I64' in ops[j + 3]:
                k = j + 4
                depth = 1
                while depth:
                    if mn[k] in ('block', 'if', 'loop', 'try_table'):
                        depth += 1
                    elif mn[k] == 'end':
                        depth -= 1
                    k += 1
                tot['shadow'] += 1
                bts['shadow'] += sum(nb[j:k])
                kind = 'shadow-bail' if 'br_if' in mn[j:k] else 'shadow-trusted'
                tot[kind] += 1
                bts[kind] += sum(nb[j:k])
                by[kind][c] += 1
                per[kind][idx] += 1
            if mn[j] == 'call':
                calls[ops[j]] += 1
    for k in tot:
        print(k, tot[k], 'sites', bts[k], 'B', dict(by[k].most_common()))
        for idx, n in per[k].most_common(int(sys.argv[3]) if len(sys.argv) > 3 else 12):
            print(f'   {n:5d}  {names.get(idx, "?")[:150]}')
    print(calls.most_common(40))


main()
