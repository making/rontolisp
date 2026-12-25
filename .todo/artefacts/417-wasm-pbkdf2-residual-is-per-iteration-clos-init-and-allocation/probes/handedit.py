# handedit.py IN.wat OUT.wat MODE...: hand edits of the PBKDF2 component's printed text, each a lever sized before it is made.
#   norange:FUNC   drop `local.tee T; i64.const 2147483638; i64.gt_u; if; unreachable; end; local.get T` inside FUNC's loop
#   nobound:FUNC   drop the explicit `array.len; i64.extend_i32_u; i64.ge_u; if .. unreachable; end` with the index and the array read before it
#   rot:FUNC       (x << s) & 0xffffffff | x >> (32-s) of one local as an i32.rotl
import re, sys
src = open(sys.argv[1]).read().split('\n')
def bounds(fidx):
    best = None
    pat = re.compile(r'^(\s*)\(func \(;%d;\)' % fidx)
    for k, line in enumerate(src):
        m = pat.match(line)
        if m:
            ind = m.group(1); end = k + 1
            while not (src[end].startswith(ind + '(') or src[end].startswith(ind + ')')) or src[end].startswith(ind + ' '):
                end += 1
                if src[end].startswith(ind + '(func ') or src[end] == ind + ')':
                    break
            if best is None or end - k > best[1] - best[0]:
                best = (k, end)
    return best
for mode in sys.argv[3:]:
    kind, f = mode.split(':'); f = int(f)
    a, b = bounds(f)
    body = src[a:b]; s = [l.strip() for l in body]
    out = []; k = 0; n = 0
    inloop = False
    while k < len(body):
        if s[k].startswith('loop'):
            inloop = True
        if kind == 'norange' and inloop and re.match(r'local\.tee \d+$', s[k]) and k + 6 < len(s) and s[k+1] == 'i64.const 2147483638' and s[k+2] == 'i64.gt_u' and s[k+3].startswith('if') and s[k+4] == 'unreachable' and s[k+5] == 'end' and s[k+6] == s[k].replace('tee', 'get'):
            k += 7; n += 1; continue
        if kind == 'nobound' and inloop and re.match(r'local\.get \d+$', s[k]) and s[k+1] == 'array.len' and s[k+2] == 'i64.extend_i32_u' and s[k+3] == 'i64.ge_u' and s[k+4].startswith('if'):
            # the index is the value under it: drop it instead of comparing
            e = k + 5
            while s[e] != 'end':
                e += 1
            out.append(re.sub(r'\S.*', 'drop', body[k])); k = e + 1; n += 1; continue
        if kind == 'rot':
            m = re.match(r'(local\.(?:get|tee) (\d+))$', s[k])
            if m and k + 8 < len(s):
                x = m.group(2)
                m1 = re.match(r'i64\.const (\d+)$', s[k+1]); m2 = re.match(r'i64\.const (\d+)$', s[k+6])
                if m1 and s[k+2] == 'i64.shl' and s[k+3] == 'i64.const 4294967295' and s[k+4] == 'i64.and' and s[k+5] == 'local.get ' + x and m2 and s[k+7] == 'i64.shr_s' and s[k+8] == 'i64.or' and int(m1.group(1)) + int(m2.group(1)) == 32:
                    ind = re.match(r'\s*', body[k]).group(0)
                    out += [body[k], ind + 'i32.wrap_i64', ind + 'i32.const ' + m1.group(1), ind + 'i32.rotl', ind + 'i64.extend_i32_u']
                    k += 9; n += 1; continue
            # the value already on the stack (a set turned into nothing by the peephole)
            m1 = re.match(r'i64\.const (\d+)$', s[k])
            if m1 and k + 7 < len(s) and s[k+1] == 'i64.shl' and s[k+2] == 'i64.const 4294967295' and s[k+3] == 'i64.and' and re.match(r'local\.get \d+$', s[k+4]) and re.match(r'i64\.const (\d+)$', s[k+5]) and s[k+6] == 'i64.shr_s' and s[k+7] == 'i64.or' and int(m1.group(1)) + int(s[k+5].split()[1]) == 32:
                ind = re.match(r'\s*', body[k]).group(0)
                out += [ind + 'i32.wrap_i64', ind + 'i32.const ' + m1.group(1), ind + 'i32.rotl', ind + 'i64.extend_i32_u']
                k += 8; n += 1; continue
        out.append(body[k]); k += 1
    sys.stderr.write('%s: %d sites\n' % (mode, n))
    src[a:b] = out
open(sys.argv[2], 'w').write('\n'.join(src))
