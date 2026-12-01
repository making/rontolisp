# guest-profile.py PROFILE.json: a wasmtime --profile=guest profile, self and total by function; a "wasm function N" is the defined function N, the [func-size] row of index N plus the imports
import json, sys, collections
d = json.load(open(sys.argv[1]))
th = d['threads'][0]
strings = th['stringArray']
ft = th['funcTable']; fr = th['frameTable']; st = th['stackTable']
def fname(frame):
    f = fr['func'][frame]
    return strings[ft['name'][f]]
samples = th['samples']['stack']
selfc = collections.Counter(); total = collections.Counter()
n = 0
for s in samples:
    if s is None:
        continue
    n += 1
    names = []
    while s is not None:
        names.append(fname(st['frame'][s]))
        s = st['prefix'][s]
    selfc[names[0]] += 1
    for x in set(names):
        total[x] += 1
print('samples', n)
for k, v in selfc.most_common(25):
    print(f'{v:>5} {100*v/n:5.1f}% {k[:120]}')
print('--- total')
for k, v in total.most_common(40):
    print(f'{v:>5} {100*v/n:5.1f}% {k[:120]}')
