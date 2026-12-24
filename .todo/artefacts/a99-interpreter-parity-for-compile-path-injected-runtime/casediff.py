import sys, re, collections, difflib
def slices(path):
    cur=None; d=collections.OrderedDict()
    for line in open(path, encoding='utf-8', errors='replace').read().split('\n'):
        m=re.match(r'^@@CASE (\d+) (.*)$', line)
        if m:
            cur=(int(m.group(1)), m.group(2)); d[cur]=[]
        elif line.startswith('@@END'):
            cur=None
        elif cur is not None:
            d[cur].append(line)
    return d
a=slices(sys.argv[1]); b=slices(sys.argv[2])
want=[int(x) for x in sys.argv[3:]]
for k in a:
    if k[0] in want:
        print('=====', k)
        for l in difflib.unified_diff(a[k], b.get(k, []), 'direct', 'rerun', lineterm='', n=1):
            print(l[:400])
