# castonce.py IN.wat OUT.wat: hand-edit experiment -- in functions 539 (sha256-expand-block) and 538
# (update-sha256-block), cast the declared u32 vector parameter once into a typed local and read
# that at each access.
import re, sys
src = open(sys.argv[1]).read().split('\n')
out = []
i = 0
n = len(src)
def find_func(idx):
    for k, line in enumerate(src):
        if line.startswith('    (func (;%d;)' % idx):
            return k
    raise SystemExit('no func %d' % idx)
edits = {}
# (function index, eqref param local index, total locals before the new one)
plans = [(539, [0], 6), (538, [1], 16)]
for fidx, params, newbase in plans:
    start = find_func(fidx)
    end = start + 1
    while not src[end].startswith('    (func (;%d;)' % (fidx + 1)):
        end += 1
    body = src[start:end]
    # the locals line is body[1]
    assert body[1].strip().startswith('(local '), body[1]
    typed = {p: newbase + k for k, p in enumerate(params)}
    body[1] = body[1].rstrip()[:-1] + ''.join(' (ref null 51)' for _ in params) + ')'
    newbody = body[:2]
    for p in params:
        newbody += ['      local.get %d' % p, '      ref.cast (ref 51)', '      local.set %d' % typed[p]]
    k = 2
    count = 0
    while k < len(body):
        m = re.match(r'(\s*)local\.get (\d+)$', body[k])
        if m and int(m.group(2)) in typed and k + 1 < len(body) and body[k + 1].strip() == 'ref.cast (ref 51)':
            newbody.append('%slocal.get %d' % (m.group(1), typed[int(m.group(2))]))
            k += 2
            count += 1
            continue
        newbody.append(body[k])
        k += 1
    sys.stderr.write('func %d: %d casts replaced\n' % (fidx, count))
    edits[start] = (end, newbody)
k = 0
while k < n:
    if k in edits:
        end, newbody = edits[k]
        out.extend(newbody)
        k = end
    else:
        out.append(src[k])
        k += 1
open(sys.argv[2], 'w').write('\n'.join(out))
