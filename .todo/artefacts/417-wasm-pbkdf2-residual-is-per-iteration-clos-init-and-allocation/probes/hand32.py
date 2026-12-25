# hand32.py IN.wat OUT.wat FUNC MODES: hand edits of one function's 32-bit arithmetic, a stack walk over the printed text.
#   m  drop a mask #xffffffff whose value only feeds (through + and masks) another such mask or a u32 store
#   e  the remaining masks as i32.wrap_i64; i64.extend_i32_u
#   n  drop every null check of a view local after the first of the same local in straight-line code
import re, sys
src = open(sys.argv[1]).read().split('\n'); fidx = int(sys.argv[3]); modes = sys.argv[4]
best = None
for k, line in enumerate(src):
    m = re.match(r'^(\s*)\(func \(;%d;\)' % fidx, line)
    if m:
        ind = m.group(1); end = k + 1
        while src[end] != ind + ')':
            end += 1
        if best is None or end - k > best[1] - best[0]:
            best = (k, end)
a, b = best
body = src[a:b]; s = [l.strip() for l in body]
n = {'m': 0, 'e': 0, 'n': 0}
if 'n' in modes:
    seen = set(); out = []; k = 0
    while k < len(body):
        m = re.match(r'local\.get (\d+)$', s[k])
        if m and k + 2 < len(s) and s[k+1] == 'ref.is_null' and s[k+2].startswith('if'):
            e = k + 3
            while s[e] != 'end': e += 1
            if m.group(1) in seen:
                k = e + 1; n['n'] += 1; continue
            seen.add(m.group(1))
        out.append(body[k]); k += 1
    body = out; s = [l.strip() for l in body]
if 'm' in modes:
    # a mask followed (after straight pushes of balanced operands) by an i64.add whose result is masked again
    drop = set()
    for k in range(len(s) - 1):
        if s[k] == 'i64.const 4294967295' and s[k+1] == 'i64.and':
            # directly: mask; i64.add; mask  (the masked value is the right operand)
            if s[k+2] == 'i64.add' and s[k+3] == 'i64.const 4294967295' and s[k+4] == 'i64.and':
                drop.add(k); continue
            # the masked value is the left operand: skip one balanced operand
            depth = 0; j = k + 2; ok = False
            while j < len(s):
                t = s[j]
                if t.startswith('local.get') or t.startswith('i64.const') or t.startswith('i32.const'): d = 1
                elif t.startswith('local.tee') or t in ('i32.wrap_i64', 'i64.extend_i32_u'): d = 0
                elif t.startswith('array.get'): d = -1
                elif re.match(r'i(32|64)\.(add|sub|xor|or|and|shl|shr_s|shr_u|rotl)$', t): d = -1
                else: break
                if t == 'i64.add' and depth == 1:
                    ok = s[j+1] == 'i64.const 4294967295' and s[j+2] == 'i64.and'; break
                if re.match(r'i(32|64)\.', t) and d == -1 and depth < 2: break
                depth += d; j += 1
            if ok: drop.add(k)
    out = []
    for k in range(len(s)):
        if k in drop or k - 1 in drop: continue
        out.append(body[k])
    n['m'] = len(drop); body = out; s = [l.strip() for l in body]
if 'e' in modes:
    out = []; k = 0
    while k < len(body):
        if s[k] == 'i64.const 4294967295' and k + 1 < len(s) and s[k+1] == 'i64.and':
            i = re.match(r'\s*', body[k]).group(0)
            out += [i + 'i32.wrap_i64', i + 'i64.extend_i32_u']; k += 2; n['e'] += 1; continue
        out.append(body[k]); k += 1
    body = out
sys.stderr.write('func %d: %s\n' % (fidx, n))
src[a:b] = body
open(sys.argv[2], 'w').write('\n'.join(src))
