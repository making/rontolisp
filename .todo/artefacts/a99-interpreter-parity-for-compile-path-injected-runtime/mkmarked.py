import sys, yaml
spec = yaml.safe_load(open(sys.argv[1], encoding='utf-8'))
out = []
for i, c in enumerate(spec['cases']):
    out.append('(cl:write-line "@@CASE %d %s")\n' % (i, c['name']))
    s = c['source']
    out.append(s if s.endswith('\n') else s + '\n')
out.append('(cl:write-line "@@END")\n')
open(sys.argv[2], 'w', encoding='utf-8').write(''.join(out))
