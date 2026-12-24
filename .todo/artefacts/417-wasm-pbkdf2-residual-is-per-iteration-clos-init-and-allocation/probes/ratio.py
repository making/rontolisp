# ratio.py CWASM FUNC_SIZES.txt [N]: machine-code bytes per wasm byte of each function, largest machine code first
import sys, re, subprocess
names = {}; wsize = {}
for line in open(sys.argv[2], errors='replace'):
    m = re.match(r'\[func-size\] (\d+)\t(\d+)\t(.*)', line.rstrip('\n'))
    if m:
        names[int(m.group(2))] = m.group(3); wsize[int(m.group(2))] = int(m.group(1))
out = subprocess.run(['nm', '-n', sys.argv[1]], capture_output=True, text=True).stdout.splitlines()
syms = [(int(l.split()[0], 16), l.split()[2]) for l in out]
rows = []
for (a, n), (b, _) in zip(syms, syms[1:]):
    m = re.match(r'wasm\[2\]::function\[(\d+)\]', n)
    if m:
        i = int(m.group(1))
        rows.append((b - a, wsize.get(i, 0), names.get(i, n), i))
rows.sort(reverse=True)
n = int(sys.argv[3]) if len(sys.argv) > 3 else 30
tot = sum(r[0] for r in rows)
print('total machine code', tot)
for mc, ws, name, i in rows[:n]:
    print(f'{mc:8} {ws:7} {mc/max(ws,1):6.1f}x  {name} [{i}]')
