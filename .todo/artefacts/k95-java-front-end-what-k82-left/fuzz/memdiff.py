# memdiff.py WORKDIR LEG: the differing answers of members.py's programs with the call that gave them, one a kind
import os, re, sys
work, leg = sys.argv[1], sys.argv[2]
seen = {}
for name in sorted(os.listdir(work)):
    d = os.path.join(work, name)
    j, i = os.path.join(d, 'jdk.txt'), os.path.join(d, leg + '.txt')
    if not os.path.exists(j) or not os.path.exists(i): continue
    def rd(p): return {m.group(1): m.group(2) for m in (re.match(r'(\d+) (.*)$', l) for l in open(p).read().split('\n')) if m}
    a, b = rd(j), rd(i)
    src = dict(re.findall(r'try \{ (.*?); p\((\d+), r\); \}', open(os.path.join(d, name + '.java')).read()) and [(n, t) for t, n in re.findall(r'try \{ (.*?); p\((\d+), r\); \}', open(os.path.join(d, name + '.java')).read())])
    for n in a:
        if a[n] != b.get(n):
            print('%s %s: %s\n    jdk %s\n    ron %s' % (name, n, src.get(n, '?')[:330], a[n][:230], b.get(n, '<none>')[:230]))
            seen[n] = 1
print(len(seen), 'differ')
