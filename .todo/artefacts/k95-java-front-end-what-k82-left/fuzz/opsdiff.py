# opsdiff.py WORKDIR LEG [ALL]: the differing answers of ops.py's programs with the operation that gave them
import os, re, sys
work, leg = sys.argv[1], sys.argv[2]
seen = {}
for name in sorted(os.listdir(work)):
    d = os.path.join(work, name)
    j, i = os.path.join(d, 'jdk.txt'), os.path.join(d, leg + '.txt')
    if not os.path.exists(j) or not os.path.exists(i): continue
    a, b = open(j).read().split('\n'), open(i).read().split('\n')
    if a == b: continue
    src = open(os.path.join(d, name + '.java')).read()
    def seqs(lines):
        r, k = {}, None
        for l in lines:
            m = re.match(r'-- (\d+) (\w+)$', l)
            if m: k = int(m.group(1)); r[k] = (m.group(2), [])
            elif k is not None: r[k][1].append(l)
        return r
    sa, sb = seqs(a), seqs(b)
    for q in sa:
        kind, la = sa[q]
        lb = sb.get(q, (kind, []))[1]
        if la == lb: continue
        body = re.search(r'static void s%d\(\) \{\n(.*?)\n    \}\n' % q, src, re.S).group(1).split('\n')
        steps = []  # (text of the operation, whether it is the state)
        for l in body[2:]:
            m = re.match(r'\s+try \{ p\((.*)\); \} catch', l)
            if m: steps.append(m.group(1))
            elif l.strip() == 'p(c);': steps.append('STATE')
            elif 'c.put(' in l: pass
        k = 0
        state = '?'
        last = None
        for s in steps:
            extra = 1 if 'p(b)' in s else 0
            for _ in range(1 + extra):
                x, y = la[k] if k < len(la) else '<end>', lb[k] if k < len(lb) else '<end>'
                if x != y:
                    key = (kind, re.sub(r'\d+|"[^"]*"', '#', last if s == 'STATE' else s), s == 'STATE')
                    if key not in seen: seen[key] = 0; print('%s s%d %s | before %s\n    %s%s\n    jdk %s\n    ron %s' % (name, q, kind, state[:160], (last or '')[:200] if s == 'STATE' else s[:200], ' -> state' if s == 'STATE' else '', x[:240], y[:240]))
                    seen[key] += 1
                k += 1
            if s == 'STATE':
                if la[k-1] != (lb[k-1] if k-1 < len(lb) else None): break
                state = la[k-1]
            else: last = s
print(len(seen), 'kinds of difference')
