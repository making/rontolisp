# jfr-dispatch.py JFR...: self samples of jdk.ExecutionSample by the kind of dispatch (%v, %is, a structure predicate, %hash ..); a String.equals sample is charged to its caller's kind
import sys, json, subprocess, collections
def kind(name):
    if name.endswith('$pctv'): return '%v'
    if name.endswith('$pctis'): return '%is'
    if name.endswith('?'): return 'pred?'
    if name.endswith('$pcthash') or '$pcthash$pct2' in name: return '%hash'
    if name.endswith('$pctequals') or '$pctequals$pct' in name: return '%equals'
    if name.endswith('$pctstring') or '$pctstring$pct' in name: return '%string'
    if 'class-of' in name or 'class$minusof' in name: return '%class-of'
    return None
c = collections.Counter(); n = 0
for path in sys.argv[1:]:
    out = subprocess.run(['jfr', 'print', '--json', '--events', 'jdk.ExecutionSample', '--stack-depth', '400', path], capture_output=True, text=True).stdout
    for ev in json.loads(out)['recording']['events']:
        frames = ev['values']['stackTrace']['frames']
        n += 1
        names = [f['method']['name'] for f in frames]
        k = None
        for name in names[:3]:
            k = kind(name)
            if k: break
            if name not in ('equals',):
                break
        c[k or 'other'] += 1
print('samples', n)
for k, v in c.most_common():
    print(f'{v:>5} {100*v/n:5.1f}% {k}')
