#!/usr/bin/env python3
"""census.py DUMP [NAMES.err]: the idioms of the default level's speed paths, counted in a module.

DUMP is `wasm-tools dump MODULE`. Each idiom: its sites, the bytes of the whole idiom, and the bytes a
site of the size level's emission would take (the idiom's operands kept), so the last column is what
making it a call would remove before the callee's own bytes.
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


def main():
    funcs = list(functions(sys.argv[1]))
    total = sum(sz for _, sz, _ in funcs)
    print('functions', len(funcs), 'code bytes (bodies with prefixes)', total)

    # the instance type: the target of the commonest br_on_cast_fail followed by struct_get _ 1
    inst = collections.Counter()
    opg = collections.Counter()
    for _, _, rows in funcs:
        for j in range(len(rows) - 2):
            if rows[j][0] == 'br_on_cast_fail' and rows[j + 1][0] == 'struct_get' and 'field_index:1' in rows[j + 1][1]:
                inst[num(rows[j + 1][1], 'struct_type_index')] += 1
            if rows[j][0] == 'i32_const' and rows[j + 1][0] == 'global_set' and rows[j + 2][0] in ('call', 'return_call'):
                opg[num(rows[j + 1][1], 'global_index')] += 1
    INST = inst.most_common(1)[0][0] if inst else -1
    OP = opg.most_common(1)[0][0] if opg else -1
    print('instance type', INST, 'operator register global', OP, opg.most_common(3))

    fam = collections.Counter()
    famn = collections.Counter()
    alt = collections.Counter()

    def add(k, sz, small=0):
        fam[k] += sz
        famn[k] += 1
        alt[k] += small

    def size(rows, j, n):
        return sum(r[2] for r in rows[j:j + n])

    def m(rows, j, pat):
        if j + len(pat) > len(rows):
            return False
        for t, p in enumerate(pat):
            r = rows[j + t]
            if isinstance(p, str):
                if r[0] != p:
                    return False
            else:
                if r[0] != p[0] or not p[1](r[1]):
                    return False
        return True

    is_inst = lambda o: ('module %d)' % INST) in o  # noqa: E731
    is_i31 = lambda o: 'I31' in o  # noqa: E731
    f1 = lambda o: 'field_index:1' in o and ('struct_type_index:%d ' % INST) in o  # noqa: E731
    d0 = lambda o: 'relative_depth:0' in o  # noqa: E731
    d1 = lambda o: 'relative_depth:1' in o  # noqa: E731
    opset = lambda o: ('global_index:%d' % OP) == o.strip()  # noqa: E731
    zero = lambda o: o.strip() == 'value:0'  # noqa: E731

    READ = ['block', 'block', 'local_get', ('br_on_cast_fail', lambda o: d0(o) and is_inst(o)), ('struct_get', f1),
            'i32_const', 'array_get', ('br', d1), 'end', 'call', 'end']
    READ_OLD = ['block', 'block', 'local_get', ('br_on_cast_fail', lambda o: d0(o) and is_inst(o)), ('struct_get', f1),
                'i32_const', 'array_get', ('br', d1), 'end', 'drop', 'local_get', 'call', 'end']
    READ_ANY = ['block', 'block', 'local_get', ('br_on_cast_fail', lambda o: d0(o) and is_inst(o)), ('struct_get', f1),
                'i32_const', 'array_get', ('br', d1), 'end']
    # a store's shape: block (param) block (param) br_on_cast_fail .. struct_get; i32_const; <value>; array_set
    NULLBR = [('br_on_non_null', d0), 'call', 'end']
    OPREG = ['i32_const', ('global_set', opset), 'call', ('i32_const', zero), ('global_set', opset)]
    OPREG_TAIL = ['i32_const', ('global_set', opset), 'return_call']
    OPREG_SET = ['i32_const', ('global_set', opset)]
    UNBOX32 = [('ref_test_non_null', is_i31), 'if', 'local_get', ('ref_cast_non_null', is_i31), 'i31_get_s',
               'i64_extend_i32_s', 'else', 'local_get', 'ref_cast_non_null', 'struct_get', 'local_tee',
               'i64_extend32_s', 'local_get', 'i64_ne', 'if', 'unreachable', 'end', 'local_get', 'end']
    UNBOX8 = UNBOX32[:11] + ['i64_extend8_s'] + UNBOX32[12:]
    UNBOX16 = UNBOX32[:11] + ['i64_extend16_s'] + UNBOX32[12:]
    UNBOX64 = [('ref_test_non_null', is_i31), 'if', 'local_get', ('ref_cast_non_null', is_i31), 'i31_get_s',
               'i64_extend_i32_s', 'else', 'local_get', 'ref_cast_non_null', 'struct_get', 'end']
    BOX = ['local_tee', ('i64_const', lambda o: o.strip() == 'value:33'), 'i64_shl',
           ('i64_const', lambda o: o.strip() == 'value:33'), 'i64_shr_s', 'local_get', 'i64_eq', 'if', 'local_get',
           'i32_wrap_i64', 'ref_i31', 'else', 'local_get', 'call', 'end']
    BOX32 = ['i32_wrap_i64', 'ref_i31']
    pairs = collections.Counter()
    npe_callee = collections.Counter()
    for _, _, rows in funcs:
        j = 0
        while j < len(rows):
            if m(rows, j, READ):
                n = len(READ)
                # the size level's: local_get; call
                add('slot read inline (miss = call)', size(rows, j, n), rows[j + 2][2] + rows[j + 9][2])
                j += n
                continue
            if m(rows, j, READ_OLD):
                n = len(READ_OLD)
                add('slot read inline (miss = drop; get; call)', size(rows, j, n), rows[j + 2][2] + rows[j + 11][2])
                j += n
                continue
            if m(rows, j, READ_ANY):
                n = len(READ_ANY)
                add('slot read inline (another miss)', size(rows, j, n), 0)
                j += n
                continue
            if m(rows, j, NULLBR):
                npe_callee[num(rows[j + 1][1], 'function_index')] += 1
                # with its block: 2 B more
                add('null test as br_on_non_null; call; end (+ block 2 B)', size(rows, j, 3) + 2, 0)
                j += 3
                continue
            if OP >= 0 and m(rows, j, OPREG):
                add('operator register around a call', size(rows, j, 5) - rows[j + 2][2], 0)
                pairs[(num(rows[j + 2][1], 'function_index'), rows[j][1])] += 1
                j += 5
                continue
            if OP >= 0 and m(rows, j, OPREG_TAIL):
                add('operator register before a tail call', size(rows, j, 2), 0)
                j += 3
                continue
            if OP >= 0 and m(rows, j, OPREG_SET):
                add('operator register set, another shape', size(rows, j, 2), 0)
                j += 2
                continue
            hit = False
            for name, pat in (('trusted unbox 32', UNBOX32), ('trusted unbox 8', UNBOX8), ('trusted unbox 16', UNBOX16)):
                if m(rows, j, pat):
                    add(name + ' (i31 test inline)', size(rows, j, len(pat)), 0)
                    j += len(pat)
                    hit = True
                    break
            if hit:
                continue
            if m(rows, j, UNBOX64):
                add('unbox 64 (i31 test inline)', size(rows, j, len(UNBOX64)), 0)
                j += len(UNBOX64)
                continue
            if m(rows, j, BOX):
                add('box by range (inline)', size(rows, j, len(BOX)), 0)
                j += len(BOX)
                continue
            j += 1
    for k, v in fam.most_common():
        print(f'{v:10,d} B {famn[k]:7,d} sites {v / famn[k]:6.1f} B/site  size-level site bytes {alt[k]:9,d}  {k}')
    print('operator register: distinct (callee, operator) pairs', len(pairs), 'callees', len({c for c, _ in pairs}))
    print('null test callees', npe_callee.most_common(5))


main()
