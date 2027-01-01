# poldiff.py WORK LEG [SHOW]: the lines a leg of Four.java answers otherwise than the JDK (WORK/<program>/jdk.txt, <leg>.txt), a JDK's words
# about modules and the class of a short List.of taken out; a text or a number made of a message's length still differs
import os, re, sys
work, leg = sys.argv[1], sys.argv[2]
show = int(sys.argv[3]) if len(sys.argv) > 3 else 40
def norm(s):
    s = re.sub(r" \([^()]*? in (?:unnamed )?module[^()]*\)", '', s)
    return s.replace('$List12', '$ListN').replace('$Set12', '$SetN').replace('$Map1', '$MapN')
n = d = cce = 0
for p in sorted(os.listdir(work)):
    a, b = '%s/%s/jdk.txt' % (work, p), '%s/%s/%s.txt' % (work, p, leg)
    if not os.path.exists(b): continue
    x, y = norm(open(a).read()).split('\n'), norm(open(b).read()).split('\n')
    for i in range(max(len(x), len(y))):
        u, v = x[i] if i < len(x) else '<none>', y[i] if i < len(y) else '<none>'
        n += 1
        cce += 'ClassCastException' in u or 'cannot be cast' in u
        if u != v:
            d += 1
            if d <= show: print('%s\n  jdk %s\n  ron %s' % (p, u[:300], v[:300]))
print(work, leg, n, 'lines,', cce, 'of a ClassCastException,', d, 'differ')
