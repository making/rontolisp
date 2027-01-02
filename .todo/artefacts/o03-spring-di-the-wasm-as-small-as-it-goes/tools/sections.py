"""sections.py ROUNDS N DIR BENCH TAG... -- SECTION...: the sections of a program that prints "name hash
milliseconds" a line, each in a process of its own, the precompiled DIR/BENCH-TAG.cwasm in turn: its least
milliseconds and its median by tag, each beside its ratio to the first tag's. Sections of one process move one
another by where the collector runs."""
import re
import statistics
import subprocess
import sys

k = sys.argv.index('--')
rounds, n, d, bench, tags, sections = int(sys.argv[1]), sys.argv[2], sys.argv[3], sys.argv[4], sys.argv[5:k], sys.argv[k + 1:]
print('%-20s' % '', ' '.join('%24s' % t for t in tags))
for s in sections:
    got = {t: [] for t in tags}
    answers = set()
    for r in range(rounds):
        for t in tags if r % 2 == 0 else tags[::-1]:
            out = subprocess.run(['timeout', '100', 'wasmtime', 'run', '--allow-precompiled', '-W',
                                  'max-wasm-stack=8388608', f'{d}/{bench}-{t}.cwasm', n, s], stdin=subprocess.DEVNULL,
                                 stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True).stdout.strip()
            m = re.match(r'(.*\S)\s+(\S+)\s+([\d.]+)$', out.splitlines()[-1] if out else '')
            if m:
                got[t].append(float(m.group(3)))
                answers.add(m.group(2))
    least, median = min(got[tags[0]]), statistics.median(got[tags[0]])
    print('%-20s' % s, ' '.join('%8.1f %5.2f %8.1f %5.2f' % (
        min(got[t]), min(got[t]) / least, statistics.median(got[t]), statistics.median(got[t]) / median) for t in tags),
          '' if len(answers) == 1 else 'ANSWERS DIFFER')
