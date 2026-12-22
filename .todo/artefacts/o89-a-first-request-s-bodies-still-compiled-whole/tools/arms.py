#!/usr/bin/env python3
# arms.py WAT FUNC-INDEX...: the arms behind each br_table of a function of a printed module
# (wasm-tools print): how many are `local.get..; return_call F` alike, what the others are.
import sys, re, collections
wat = sys.argv[1]
wanted = set(int(x) for x in sys.argv[2:])
cur = None
bodies = {}
rx = re.compile(r'^  \(func \(;(\d+);\)')
with open(wat, errors='replace') as f:
    for line in f:
        m = rx.match(line)
        if m:
            cur = int(m.group(1)) if int(m.group(1)) in wanted else None
            if cur is not None:
                bodies[cur] = [line.rstrip('\n')]
            continue
        if cur is not None:
            if line.startswith('  (') and not line.startswith('    '):
                cur = None
                continue
            bodies[cur].append(line.rstrip('\n'))
for idx, lines in bodies.items():
    ins = [l.strip() for l in lines[1:]]
    ins = [re.sub(r'\s*;;.*$', '', l) for l in ins]
    print(f'== func {idx}: {len(ins)} lines; header {lines[0].strip()}')
    # each br_table and the arms after it: split at `end`
    i = 0
    while i < len(ins):
        if ins[i].startswith('br_table'):
            labels = ins[i].split()[1:]
            n = len(labels)
            # arms follow: sequences ending at `end`
            arms = []
            j = i + 1
            cur_arm = []
            # the miss arm first (innermost block ends right after the br_table)
            while j < len(ins) and len(arms) < len(set(labels)) + 1:
                if ins[j] == 'end':
                    arms.append(cur_arm)
                    cur_arm = []
                else:
                    cur_arm.append(ins[j])
                j += 1
            shapes = collections.Counter()
            sizes = collections.Counter()
            examples = {}
            for a in arms[1:]:
                key = ' | '.join(re.sub(r'\d+', 'N', x) for x in a)
                if len(a) > 6:
                    key = f'<{len(a)} instructions>' if len(a) > 12 else key
                shapes[key] += 1
                examples.setdefault(key, a)
            print(f'  br_table of {n} labels, {len(set(labels))} distinct; {len(arms)-1} arms after the first end')
            for k, c in shapes.most_common(25):
                print(f'    {c:5d}  {k[:150]}')
            i = j
        else:
            i += 1
