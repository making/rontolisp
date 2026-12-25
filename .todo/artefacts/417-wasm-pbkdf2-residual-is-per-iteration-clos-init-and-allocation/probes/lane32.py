# lane32.py IN.wat OUT.wat FUNC: one function's i64 arithmetic over 32-bit fields rewritten whole into i32, to size what a 32-bit lane would buy.
import re, sys
src = open(sys.argv[1]).read().split('\n'); fidx = int(sys.argv[3])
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
out = []; body = src[a:b]; k = 0
def strip(x): return x.strip()
while k < len(body):
    l = body[k]; t = l.strip(); i = re.match(r'\s*', l).group(0)
    nx = body[k+1].strip() if k + 1 < len(body) else ''
    if k > 0 and t.startswith('(local '):
        out.append(l.replace('i64', 'i32')); k += 1; continue
    if t in ('i64.extend_i32_u', 'i32.wrap_i64'):
        k += 1; continue
    if t == 'i64.const 4294967295' and nx == 'i64.and':
        k += 2; continue
    m = re.match(r'i64\.const (-?\d+)$', t)
    if m:
        if nx.startswith('call '):
            out.append(l)
        else:
            v = int(m.group(1)) & 0xffffffff
            out.append(i + 'i32.const %d' % (v - (1 << 32) if v >> 31 else v))
        k += 1; continue
    if re.match(r'local\.get \d+$', t) and nx.startswith('call ') and k > 0 and body[k-1].strip() == 'local.get 0' and fidx == 556:
        out += [l, i + 'i64.extend_i32_u']; k += 1; continue
    m = re.match(r'i64\.(add|sub|xor|or|and|shl|lt_s|ge_u)$', t)
    if m:
        out.append(i + 'i32.' + m.group(1)); k += 1; continue
    if t == 'i64.shr_s':
        out.append(i + 'i32.shr_u'); k += 1; continue
    if t.startswith('loop (type'):
        out.append(re.sub(r'\(type \d+\) \(param i64\)', '(param i32)', l)); k += 1; continue
    out.append(l); k += 1
src[a:b] = out
open(sys.argv[2], 'w').write('\n'.join(src))
