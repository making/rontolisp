# tidy.py BATCH WORK: compiles each program of the batch with javac and takes out the tests ("//<<n" .. "//>>n" and the line ending "//==n")
# it refuses, until it takes the program; writes the batch back; prints what javac said, counted
import collections, os, re, subprocess, sys
batch, work = sys.argv[1], sys.argv[2]
os.makedirs(work, exist_ok=True)
programs = re.split(r'^//// (\w+)\n', open(batch).read(), flags=re.M)[1:]
programs = dict(zip(programs[::2], programs[1::2]))
said = collections.Counter()
dropped = 0
for round_ in range(30):
    for n, t in programs.items(): open('%s/%s.java' % (work, n), 'w').write(t)
    p = subprocess.run(['javac', '-J-Duser.language=en', '-Xmaxerrs', '100000', '-Xlint:none', '-proc:none', '-d', work + '/cls'] + ['%s/%s.java' % (work, n) for n in programs], capture_output=True, text=True)
    bad = collections.defaultdict(set)
    for f, l, m in re.findall(r'(\w+)\.java:(\d+): error: (.*)', p.stderr):
        bad[f].add(int(l)); said[re.sub(r'\b[a-zA-Z]+\d+\b', 'X', m)] += 1
    if p.returncode == 0: break
    if not bad: print(p.stderr[:2000]); sys.exit(1)
    for f, ls in bad.items():
        lines = programs[f].split('\n')
        spans, at = {}, None
        for i, line in enumerate(lines, 1):
            m = re.match(r'\s*//<<(\d+)$', line)
            if m: at = (m.group(1), i)
            m = re.match(r'\s*//>>(\d+)$', line)
            if m: spans[m.group(1)] = (at[1], i)
        out = set()
        for l in ls:
            hit = [k for k, (a, b) in spans.items() if a <= l <= b]
            if not hit:
                print('outside a test', f, l, lines[l - 1][:200]); programs[f] = None; break
            out.update(hit)
        if programs[f] is None: del programs[f]; continue
        dropped += len(out)
        keep = [line for i, line in enumerate(lines, 1) if not any(spans[k][0] <= i <= spans[k][1] for k in out) and not any(line.endswith('//==' + k) for k in out)]
        programs[f] = '\n'.join(keep)
with open(batch, 'w') as f:
    for n, t in programs.items(): f.write('//// %s\n%s' % (n, t if t.endswith('\n') else t + '\n'))
print('dropped', dropped, 'tests; programs', len(programs), dict(said.most_common(14)))
