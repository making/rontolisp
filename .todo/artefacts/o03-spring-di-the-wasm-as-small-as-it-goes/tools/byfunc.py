#!/usr/bin/env python3
"""byfunc.py DUMP NAMES: the integer idioms by function: reads that bail as the emitter writes them (plain, of a dual
local), reads whose boxed arm is a call (trusted, or leaving), boxes (of a local as it stands, of a value just computed).

DUMP is `wasm-tools dump MODULE`, NAMES the `[func-size]` lines of a compile under -Drontolisp.wasm.debug-func-sizes."""
import collections
import os
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from dumpfn import functions  # noqa: E402


def main():
    names = {}
    for line in open(sys.argv[2], encoding='utf-8', errors='replace'):
        p = line.rstrip('\n').split('\t')
        if len(p) >= 3:
            names[int(p[1])] = p[2]
    tot = collections.Counter()
    per = collections.defaultdict(collections.Counter)
    fsize = {}
    for idx, size, rows in functions(sys.argv[1]):
        fsize[idx] = size
        mn = [r[0] for r in rows]
        ops = [r[1] for r in rows]
        for j in range(len(rows) - 8):
            if mn[j] == 'ref_test_non_null' and 'I31' in ops[j] and mn[j + 1] == 'if' and 'I64' in ops[j + 1]:
                # bail or trusted?
                k = j + 2
                kind = 'read64-trusted'
                while k < len(rows) and mn[k] != 'end':
                    if mn[k] == 'br_if':
                        kind = 'read64-bail'
                    k += 1
                if kind == 'read64-bail' and j >= 4 and mn[j - 2] == 'else' and mn[j - 4] == 'if':
                    kind = 'read64-bail-dual'
                tot[kind] += 1
                per[kind][idx] += 1
            if mn[j] == 'block' and 'FuncType' in ops[j] and mn[j + 1] == 'block' and mn[j + 2] == 'br_on_cast_fail' \
                    and 'i31' in ops[j + 2] and mn[j + 3] == 'i31_get_s' and mn[j + 7] == 'call':
                # the boxed arm a call: a trusted read, or one that leaves where the call answers so
                kind = 'read-two-blocks-leaves' if mn[j + 8] == 'br_if' else 'read-two-blocks-trusted'
                tot[kind] += 1
                per[kind][idx] += 1
            if mn[j] in ('local_get', 'local_tee') and mn[j + 1] == 'i64_const' and ops[j + 1].strip() == 'value:33' \
                    and mn[j + 2] == 'i64_shl' and mn[j + 4] == 'i64_shr_s' and mn[j + 6] == 'i64_eq':
                kind = 'box-plain' if mn[j] == 'local_get' else 'box-tee'
                tot[kind] += 1
                per[kind][idx] += 1
    print(tot)

    def cls(name):
        if name.startswith('org.springframework') or name.startswith('com.example'):
            return 'spring/app java'
        if name.startswith('java.') or name.startswith('javax.') or name.startswith('jakarta.') or name.startswith('jdk.') or name.startswith('sun.'):
            return 'jdk java'
        if name.startswith('RONTOLISP::') or name.startswith('RONTOLISP:'):
            return 'RONTOLISP::'
        if name.startswith('%'):
            return '%runtime'
        if name.startswith('_toplevel') or name.startswith('_lambda') or name.startswith('__'):
            return '_toplevel/_lambda'
        if name.startswith('_func_') or name.startswith('FUNC_') or name.startswith('_'):
            return 'wasm runtime'
        if '.' in name and '(' in name:
            return 'other java'
        return 'other'

    for kind in sorted(per):
        by = collections.Counter()
        for idx, n in per[kind].items():
            by[cls(names.get(idx, '?%d' % idx))] += n
        print('---', kind, tot[kind], dict(by.most_common()))
        for idx, n in per[kind].most_common(14):
            print(f'   {n:5d}  {fsize[idx]:6d} B  {names.get(idx, "?")[:150]}')


main()
