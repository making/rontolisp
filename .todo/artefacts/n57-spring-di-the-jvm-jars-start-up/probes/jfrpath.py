# jfrpath.py TARGET DEPTH JFR...: the DEPTH caller frames above TARGET, counted
import sys, json, subprocess, collections
target = sys.argv[1]; depth = int(sys.argv[2]); c = collections.Counter(); n = 0
for path in sys.argv[3:]:
    out = subprocess.run(['jfr', 'print', '--json', '--events', 'jdk.ExecutionSample', '--stack-depth', '400', path], capture_output=True, text=True).stdout
    for ev in json.loads(out)['recording']['events']:
        frames = ev['values']['stackTrace']['frames']
        names = [f['method']['type']['name'].split('.')[-1].split('$')[-1] + '.' + f['method']['name'][:90] for f in frames]
        for i, nm in enumerate(names):
            if target in nm:
                n += 1
                c[' < '.join(names[max(0,i-1):i+depth+1])] += 1
                break
print('samples', n)
for k, v in c.most_common(25): print(f'{v:>4} {k}')
