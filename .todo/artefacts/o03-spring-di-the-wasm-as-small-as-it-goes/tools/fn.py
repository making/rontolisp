#!/usr/bin/env python3
"""fn.py DUMP INDEX [FROM] [TO]: one function's instructions, indented by frame."""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from dumpfn import functions  # noqa: E402


def short(mn, ops):
    o = ops.replace('hty:Abstract { shared: false, ty: I31 }', 'i31').replace('hty:Abstract { shared: false, ty: Eq }', 'eq')
    o = o.replace('hty:Concrete(Module(', 'T(').replace('struct_type_index:', 'T').replace('field_index:', 'f')
    o = o.replace('blockty:', '').replace('local_index:', '').replace('function_index:', 'F').replace('global_index:', 'G')
    o = o.replace('relative_depth:', '^').replace('value:', '').replace('from_ref_type:', '').replace('to_ref_type:', '->')
    o = o.replace('array_type_index:', 'A')
    return (mn + ' ' + o).strip()


def main():
    want = int(sys.argv[2])
    a = int(sys.argv[3]) if len(sys.argv) > 3 else 0
    b = int(sys.argv[4]) if len(sys.argv) > 4 else 10 ** 9
    for idx, size, rows in functions(sys.argv[1]):
        if idx != want:
            continue
        depth = 0
        for j, (mn, ops, n) in enumerate(rows):
            if mn in ('end', 'else'):
                depth -= 1
            if a <= j < b:
                print(f'{j:5d} {"  " * max(depth, 0)}{short(mn, ops)}')
            if mn in ('block', 'loop', 'if', 'else', 'try_table'):
                depth += 1
        return


main()
