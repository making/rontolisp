# psample-summary.py SAMPLES.txt [N]: classify ptrace samples: Java (leaf in anonymous code) or VM; for VM
# samples, the entry function from Java (the outermost named frame before the first anonymous
# frame), the leaf function, and the entry's chain
import sys, collections
lines = [l.rstrip('\n').split(' ; ') for l in open(sys.argv[1])]
n = int(sys.argv[2]) if len(sys.argv) > 2 else 25
total = len(lines)
java = 0
entry = collections.Counter(); leaf = collections.Counter(); chain = collections.Counter()
for fr in lines:
    if fr[0] in ('[[anon]]',):
        java += 1
        continue
    seg = []
    for f in fr:
        if f in ('[[anon]]',):
            break
        seg.append(f)
    entry[seg[-1]] += 1
    leaf[seg[0]] += 1
    chain[' <- '.join(seg[:6])] += 1
print(f'total {total}, leaf in anonymous code (Java, stubs) {java} ({100*java/total:.0f}%)')
print('-- entry from Java')
for k, c in entry.most_common(n):
    print(f'{c:6} {100*c/total:5.1f}% {k}')
print('-- leaf')
for k, c in leaf.most_common(n):
    print(f'{c:6} {100*c/total:5.1f}% {k}')
print('-- chains')
for k, c in chain.most_common(n):
    print(f'{c:6} {100*c/total:5.1f}% {k}')
