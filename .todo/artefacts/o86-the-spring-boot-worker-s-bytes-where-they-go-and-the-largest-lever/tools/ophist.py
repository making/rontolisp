#!/usr/bin/env python3
"""ophist.py DUMP [TOP]: the code section's bytes by instruction, from `wasm-tools dump MODULE`.

A row an instruction mnemonic: how many, the bytes of all of them, the share of the code
section; then the functions' own overhead (the size prefix, the locals' declarations).
With OPERANDS=1 in the environment, the 60 commonest whole instructions (operands included).
"""
import os
import re
import sys
from collections import Counter

LINE = re.compile(r'^\s*(0x[0-9a-f]+) \| ((?:[0-9a-f]{2} ?)+)\s*\| ?(.*)$')
CONT = re.compile(r'^\s+\| ((?:[0-9a-f]{2} ?)+)\s*$')


def main():
    dump = sys.argv[1]
    top = int(sys.argv[2]) if len(sys.argv) > 2 else 70
    in_code = False
    count = Counter()
    size = Counter()
    whole_count = Counter()
    whole_size = Counter()
    call_len = Counter()
    cur = None
    cur_bytes = 0
    funcs = 0
    code_total = 0

    def flush():
        nonlocal cur, cur_bytes
        if cur is None:
            return
        text = cur
        if text.startswith('size of function'):
            key = '(function size prefix)'
        elif 'local blocks' in text or 'locals of type' in text:
            key = '(locals declaration)'
        elif text.endswith('count') and cur_bytes < 6:
            key = '(count)'
        else:
            key = text.split(' ')[0] if text else '(blank)'
        count[key] += 1
        size[key] += cur_bytes
        whole_count[text] += 1
        whole_size[text] += cur_bytes
        if key in ('call', 'return_call'):
            call_len[cur_bytes] += 1
        cur = None
        cur_bytes = 0

    with open(dump, encoding='utf-8', errors='replace') as f:
        for line in f:
            if not in_code:
                if line.rstrip().endswith('| code section'):
                    in_code = True
                continue
            if line.startswith('====='):
                flush()
                funcs += 1
                continue
            m = LINE.match(line)
            if m:
                flush()
                text = m.group(3).strip()
                if text.endswith('section') and not text.startswith('size'):
                    break
                cur = text
                cur_bytes = len(m.group(2).split())
                code_total += cur_bytes
                continue
            m = CONT.match(line)
            if m and cur is not None:
                n = len(m.group(1).split())
                cur_bytes += n
                code_total += n
        flush()
    print(f'functions {funcs:,}, code bytes {code_total:,}')
    print(f'{"instruction":<34} {"count":>10} {"bytes":>11} {"share":>7} {"B/each":>7}')
    for key, b in size.most_common(top):
        print(f'{key:<34} {count[key]:>10,} {b:>11,} {100.0 * b / code_total:6.2f}% {b / count[key]:7.2f}')
    rest = sum(b for key, b in size.most_common()[top:])
    print(f'{"(the rest)":<34} {"":>10} {rest:>11,} {100.0 * rest / code_total:6.2f}%')
    print('call / return_call by encoded length:', dict(sorted(call_len.items())))
    if os.environ.get('OPERANDS'):
        print()
        print(f'{"whole instruction":<70} {"count":>9} {"bytes":>10} {"share":>7}')
        for key, b in whole_size.most_common(int(os.environ['OPERANDS']) if os.environ['OPERANDS'].isdigit() and int(os.environ['OPERANDS']) > 1 else 60):
            print(f'{key[:70]:<70} {whole_count[key]:>9,} {b:>10,} {100.0 * b / code_total:6.2f}%')


if __name__ == '__main__':
    main()
