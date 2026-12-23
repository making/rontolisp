#!/usr/bin/env python3
"""ngrams.py DUMP N [TOP]: the commonest runs of N instructions in the code section (operands
kept), by the bytes they take; a run does not cross a function."""
import re, sys
from collections import Counter
LINE = re.compile(r'^\s*(0x[0-9a-f]+) \| ((?:[0-9a-f]{2} ?)+)\s*\| ?(.*)$')
CONT = re.compile(r'^\s+\| ((?:[0-9a-f]{2} ?)+)\s*$')
def main():
    dump = sys.argv[1]; n = int(sys.argv[2]); top = int(sys.argv[3]) if len(sys.argv) > 3 else 40
    norm = len(sys.argv) > 4
    cnt = Counter(); size = Counter()
    in_code = False
    func = []
    def flush_func():
        ins = [x for x in func if not (x[0].startswith('size of function') or 'local blocks' in x[0] or 'locals of type' in x[0])]
        for i in range(len(ins) - n + 1):
            key = tuple(x[0] for x in ins[i:i+n])
            if norm:
                key = tuple(re.sub(r'(local_index|function_index|global_index|value|relative_depth):\d+', r'\1:#', k) for k in key)
            cnt[key] += 1
            size[key] += sum(x[1] for x in ins[i:i+n])
    cur = None
    with open(dump, encoding='utf-8', errors='replace') as f:
        for line in f:
            if not in_code:
                if line.rstrip().endswith('| code section'): in_code = True
                continue
            if line.startswith('====='):
                if cur: func.append(cur); cur = None
                flush_func(); func = []
                continue
            m = LINE.match(line)
            if m:
                if cur: func.append(cur)
                text = m.group(3).strip()
                if text.endswith('section') and not text.startswith('size'): break
                cur = [text, len(m.group(2).split())]
                continue
            m = CONT.match(line)
            if m and cur is not None:
                cur[1] += len(m.group(1).split())
    if cur: func.append(cur)
    flush_func()
    for key, b in size.most_common(top):
        print(f'{cnt[key]:>8,} {b:>9,}  ' + ' ; '.join(key))
main()
