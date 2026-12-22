#!/usr/bin/env python3
"""marms.py FUNC.wat...: what pushing the environment and the arguments once, ahead of a ladder's
blocks, would take off its arms (estimate over the final module's text)."""
import sys, re, collections
tot = collections.Counter(); cnt = collections.Counter()
for path in sys.argv[1:]:
    lines = [re.sub(r' \(;@\d+;\)', '', l.strip()) for l in open(path)]
    head = lines[0]
    m = re.search(r'\(param ([^)]*)\)', head)
    nparams = len(m.group(1).split()) if m else 0
    n = nparams - 1
    arms = []; cur = []; depth = 0; seen_table = False
    for l in lines[1:]:
        if l.startswith('(local') or l == ')':
            continue
        if l.startswith('block'):
            cur = []; continue
        if l.startswith('br_table'):
            cur = []; seen_table = True; continue
        if l.startswith('if') or l.startswith('loop'):
            depth += 1; cur.append(l); continue
        if l == 'end':
            if depth > 0:
                depth -= 1; cur.append(l); continue
            if cur and seen_table:
                arms.append(cur)
            cur = []; continue
        cur.append(l)
    for a in arms:
        # env push
        k = 0; envlen = 0
        if len(a) >= 2 and a[0] == 'local.get 0' and a[1].startswith('call '):
            k = 2; envlen = 2 + (2 if int(a[1].split()[1]) < 128 else 3)
        elif len(a) >= 3 and a[0] == 'local.get 0' and a[1].startswith('ref.cast') and a[2].startswith('struct.get 3 1'):
            k = 3; envlen = 9
        else:
            cls = 'no env push'
            cnt[cls] += 1; tot[cls] += -(n + 1)
            continue
        j = 0
        while j < n and k + j < len(a) and a[k + j] == 'local.get %d' % (j + 1):
            j += 1
        if j == n:
            cls = 'full prefix'; save = envlen + 2 * n
        elif k < len(a) and a[k] == 'drop':
            cls = 'env dropped'; save = envlen + 1 - (n + 1)
        else:
            cls = 'partial (%d of %d)' % (j, n) if n else 'other'
            save = -(n + 1)
        cnt[cls] += 1; tot[cls] += save
for cls in sorted(cnt, key=lambda c: -cnt[c]):
    print('%-22s arms %5d  bytes saved %7d' % (cls, cnt[cls], tot[cls]))
print('total', sum(tot.values()))
