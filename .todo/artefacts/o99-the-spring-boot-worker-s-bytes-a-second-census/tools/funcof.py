#!/usr/bin/env python3
"""funcof.py DUMP LOG PATTERN: the functions whose dumped instructions match PATTERN (a regex),
with the count of matches, by name (from the [func-size] lines of LOG)."""
import re, sys
from collections import Counter
names = {}
for line in open(sys.argv[2], errors='replace'):
    if line.startswith('[func-size] ') and not line.startswith('[func-size] total'):
        p = line.rstrip('\n')[12:].split('\t', 2)
        names[int(p[1])] = (int(p[0]), p[2])
rx = re.compile(sys.argv[3])
cnt = Counter()
func = None
for line in open(sys.argv[1], errors='replace'):
    if line.startswith('============== func '):
        func = int(line.split()[2]); continue
    if func is not None and rx.search(line):
        cnt[func] += 1
sys.path.insert(0, __import__('os').path.dirname(__import__('os').path.abspath(__file__)))
from origin import origin
by = Counter()
for f, n in cnt.items():
    by[origin(names.get(f, (0, '?'))[1])] += n
for o, n in by.most_common(): print(f'{n:>7,}  {o}')
print()
for f, n in cnt.most_common(int(sys.argv[4]) if len(sys.argv) > 4 else 20):
    print(f'{n:>5}  #{f} {names.get(f, (0, "?"))[0]:>7}  {names.get(f, (0, "?"))[1][:120]}')
