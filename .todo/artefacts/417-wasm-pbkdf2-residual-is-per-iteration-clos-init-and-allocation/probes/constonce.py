# constonce.py IN.wat OUT.wat FUNC GLOBAL TYPE: hand-edit experiment -- in core function FUNC, hold the
# constant vector of global GLOBAL in a typed local (ref null TYPE) set at the entry, test it for null
# where the site tested its type, and read it where the site cast it.
import re, sys
src = open(sys.argv[1]).read().split('\n')
fidx, gidx, tidx = int(sys.argv[3]), sys.argv[4], sys.argv[5]
start = None
for k, line in enumerate(src):
    if re.match(r'\s*\(func \(;%d;\)' % fidx, line) and (start is None or True):
        # the largest core module's function is the last match with a long body; take the one whose body mentions the global
        end = k + 1
        ind = re.match(r'(\s*)', line).group(1)
        while not src[end].startswith(ind + '(func ') and not src[end].startswith(ind + ')') and not re.match(ind + r'\((?!local)', src[end]):
            end += 1
        if any(('global.get %s' % gidx) == l.strip() for l in src[k:end]):
            start, stop = k, end
body = src[start:stop]
assert body[1].strip().startswith('(local '), body[1]
nlocals = len(re.findall(r'\(ref[^)]*\)|[a-z0-9]+', re.findall(r'\(param ((?:[^()]|\([^)]*\))*)\)', body[0])[0])) if '(param' in body[0] else 0
nlocals += len(re.findall(r'\(ref[^)]*\)|[a-z0-9]+', body[1].strip()[len('(local '):-1]))
typed = nlocals
body[1] = body[1].rstrip()[:-1] + ' (ref null %s))' % tidx
out = body[:2] + ['      global.get %s' % gidx, '      ref.cast (ref null %s)' % tidx, '      local.set %d' % typed]
tests = casts = 0
k = 2
tmp = None
while k < len(body):
    line = body[k].strip()
    if line == 'global.get %s' % gidx and body[k + 1].strip().startswith('local.tee '):
        tmp = body[k + 1].strip().split()[1]
        out.append(body[k]); out.append(body[k + 1]); k += 2
        continue
    if line == 'ref.test (ref %s)' % tidx and body[k + 1].strip() == 'i32.eqz' and tmp is not None:
        # the eqref on the stack is the global's value: null exactly where the typed local is
        out.append(body[k].replace('ref.test (ref %s)' % tidx, 'ref.is_null'))
        k += 2
        tests += 1
        continue
    if tmp is not None and line == 'local.get %s' % tmp and body[k + 1].strip() == 'ref.cast (ref %s)' % tidx:
        out.append(body[k].replace('local.get %s' % tmp, 'local.get %d' % typed))
        k += 2
        casts += 1
        continue
    out.append(body[k]); k += 1
sys.stderr.write('func %d: %d tests, %d casts replaced, typed local %d\n' % (fidx, tests, casts, typed))
open(sys.argv[2], 'w').write('\n'.join(src[:start] + out + src[stop:]))
