#!/usr/bin/env python3
"""landings.py DUMP: the sites of a module one landing a body would take, by function and try_table.

DUMP is `wasm-tools dump MODULE` of a module built without am.ik.wasm.WasmMissLandings. Sites: a null
test (block; X; br_on_non_null 0; call F; end), an inline slot read (its miss a call), a checked store
(block; block; br_on_cast_fail 0; ..; br 1; end; M; end). Prints the checked stores and their misses,
the sites a group (function, try_table, miss) and what a landing a group saves at 5, 11 and 14 B a
site against 6 B a landing.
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


OPEN = ('block', 'loop', 'if', 'try_table')


def main():
    funcs = list(functions(sys.argv[1]))
    groups = collections.Counter()   # (func, region, kind, callee) -> sites
    store_miss = collections.Counter()
    store_sites = 0
    store_bytes = 0
    store_this = 0
    read_callee = collections.Counter()
    for idx, _, rows in funcs:
        # region ids: a stack of frames; each frame = (opener, region)
        stack = []
        region = 0
        nregion = 0
        j = 0
        n = len(rows)
        while j < n:
            mn, ops, sz = rows[j]
            if mn in OPEN:
                if mn == 'try_table':
                    nregion += 1
                    stack.append((mn, region))
                    region = nregion
                else:
                    stack.append((mn, region))
                # sites that start with a block
                if mn == 'block':
                    # null test: block; ...; br_on_non_null 0; call F; end -- found at the br below
                    pass
            elif mn == 'end':
                if stack:
                    _, region = stack.pop()
            elif mn == 'br_on_non_null' and 'relative_depth:0' in ops and j + 2 < n and rows[j + 1][0] == 'call' and rows[j + 2][0] == 'end':
                groups[(idx, region, 'null', num(rows[j + 1][1], 'function_index'))] += 1
            elif mn == 'br_on_cast_fail' and 'relative_depth:0' in ops:
                # read: block block local_get . struct_get i32_const array_get br1 end call end
                if (j >= 3 and rows[j - 1][0] == 'local_get' and rows[j - 2][0] == 'block' and rows[j - 3][0] == 'block'
                        and j + 7 < n and rows[j + 1][0] == 'struct_get' and rows[j + 2][0] == 'i32_const'
                        and rows[j + 3][0] == 'array_get' and rows[j + 4][0] == 'br' and rows[j + 5][0] == 'end'
                        and rows[j + 6][0] == 'call' and rows[j + 7][0] == 'end'):
                    # the two blocks were pushed on the stack with the current region
                    callee = num(rows[j + 6][1], 'function_index')
                    read_callee[callee] += 1
                    groups[(idx, region, 'read', 'any')] += 1
                elif (j >= 2 and rows[j - 1][0] == 'block' and rows[j - 2][0] == 'block'):
                    # a store or a generic checked read: find the inner end, then the miss up to the outer end
                    k = j + 1
                    depth = 0
                    has_set = False
                    while k < n:
                        if rows[k][0] in OPEN:
                            depth += 1
                        elif rows[k][0] == 'end':
                            if depth == 0:
                                break
                            depth -= 1
                        if rows[k][0] == 'array_set':
                            has_set = True
                        k += 1
                    inner_end = k
                    k += 1
                    depth = 0
                    miss = []
                    while k < n:
                        if rows[k][0] in OPEN:
                            depth += 1
                        elif rows[k][0] == 'end':
                            if depth == 0:
                                break
                            depth -= 1
                        miss.append(rows[k][0] + ' ' + rows[k][1])
                        k += 1
                    kind = 'store' if has_set else 'cread'
                    key = ' ; '.join(re.sub(r'local_index:\d+', 'local_index:N', m) for m in miss)
                    store_miss[(kind, key)] += 1
                    if has_set:
                        store_sites += 1
                        store_bytes += sum(r[2] for r in rows[j - 2:k + 1])
                        if rows[j - 3][0] == 'local_get' and 'local_index:0' == rows[j - 3][1].strip():
                            store_this += 1
                        groups[(idx, region, 'store', key)] += 1
            j += 1
    print('checked stores', store_sites, 'bytes', store_bytes, 'object local 0:', store_this)
    print('miss shapes of stores / checked reads:')
    for (kind, key), c in store_miss.most_common(12):
        print(f'  {c:6d} {kind:6s} {key[:200]}')
    print('read miss callees (top):', read_callee.most_common(5), 'distinct', len(read_callee))
    # distribution
    for kind, per_site, pad in (('null', 5, 6), ('read', 11, 6), ('store', 14, 6)):
        dist = collections.Counter()
        gain = 0
        total = 0
        pads = 0
        for (f, r, k, c), cnt in groups.items():
            if k != kind:
                continue
            dist[min(cnt, 10)] += 1
            total += cnt
            g = cnt * per_site - pad
            if g > 0:
                gain += g
                pads += 1
        print(kind, 'sites', total, 'groups by sites (10 = 10+):', sorted(dist.items()), 'pads', pads, 'gain B', gain)
    # function-level (region 0) vs in a try
    for kind in ('null', 'read', 'store'):
        top = sum(c for (f, r, k, _), c in groups.items() if k == kind and r == 0)
        intry = sum(c for (f, r, k, _), c in groups.items() if k == kind and r != 0)
        print(kind, 'at function level', top, 'inside a try_table', intry)


main()
