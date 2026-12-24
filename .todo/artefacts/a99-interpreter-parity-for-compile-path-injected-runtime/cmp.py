import sys, re, collections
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
diff=[k for k in a if a[k]!=b.get(k)]
print(len(a), 'cases;', len(diff), 'differ')
if len(sys.argv)>3:
    for k in diff:
        print(k[0], k[1])
