"""funcsizes.py PATTERN ERR...: the functions whose names match, by their bytes in each of several compiles (ERR what a
compile with -Drontolisp.wasm.debug-func-sizes=true wrote to its standard error), the largest first, and the sums."""
import collections
import re
import sys


def load(path):
    sizes = collections.Counter()
    for line in open(path, errors='replace'):
        fields = line.rstrip('\n').split('\t')
        if line.startswith('[func-size]') and len(fields) >= 3:
            sizes[fields[2]] += int(fields[0].split()[1])
    return sizes


pattern = re.compile(sys.argv[1])
runs = [load(path) for path in sys.argv[2:]]
names = sorted({n for run in runs for n in run if pattern.search(n)}, key=lambda n: -max(run[n] for run in runs))
for name in names:
    print('%-60s' % name, *('%7d' % run[name] for run in runs))
print('%-60s' % 'sum', *('%7d' % sum(run[n] for n in names) for run in runs),
      'the least of each %d' % sum(min(run[n] for run in runs) for n in names))
