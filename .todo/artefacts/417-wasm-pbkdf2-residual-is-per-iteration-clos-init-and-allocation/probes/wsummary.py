# wsummary.py SAMPLES.txt FUNC_SIZES.txt [N]: self and inclusive samples per function, named
# through -Drontolisp.wasm.debug-func-sizes output.
import sys, re, collections
names = {}
for line in open(sys.argv[2], errors='replace'):
    m = re.match(r'\[func-size\] (\d+)\t(\d+)\t(.*)', line.rstrip('\n'))
    if m:
        names[int(m.group(2))] = m.group(3)
n = int(sys.argv[3]) if len(sys.argv) > 3 else 40
def nm(sym):
    m = re.match(r'(~?)wasm\[(\d+)\]::function\[(\d+)\]', sym)
    if m and m.group(2) == '2':
        return m.group(1) + names.get(int(m.group(3)), sym) + f' [{m.group(3)}]'
    return sym
self_c = collections.Counter(); incl = collections.Counter(); host = collections.Counter(); hostcaller = collections.Counter()
total = 0
for line in open(sys.argv[1]):
    kind, leaf, off, frames = line.rstrip('\n').split('\t')
    total += 1
    fr = [f for f in frames.split(';') if f]
    seen = set()
    if kind == 'W':
        self_c[nm(leaf)] += 1
        seen.add(nm(leaf))
    else:
        host[leaf] += 1
        if fr:
            hostcaller[nm(fr[0]) + ' -> ' + leaf[:60]] += 1
    for f in fr:
        seen.add(nm(f).lstrip('~'))
    for s in seen:
        incl[s] += 1
print(f'total {total}')
print('-- self (wasm leaf)')
for k, c in self_c.most_common(n):
    print(f'{c:6} {100*c/total:5.1f}%  {k}')
print('-- host leaf')
for k, c in host.most_common(15):
    print(f'{c:6} {100*c/total:5.1f}%  {k}')
print('-- host leaf by wasm caller')
for k, c in hostcaller.most_common(15):
    print(f'{c:6} {100*c/total:5.1f}%  {k}')
print('-- inclusive')
for k, c in incl.most_common(n):
    print(f'{c:6} {100*c/total:5.1f}%  {k}')
