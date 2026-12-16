# keepers.py IR REACHED: for the Java structures no run can make (exist.py's F list), the
# names that keep them outside tag lists, and the forms holding those names (a defun's
# name, whether reached).
import os, sys, collections
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from sexp import forms, walk

PREFIX = '%struct-'
reached = set()
for line in open(sys.argv[2], errors='replace'):
    parts = line.rstrip('\n').split('\t')[0].split(' ', 3)
    if len(parts) == 4 and parts[0] == 'R':
        reached.add(parts[3])
targets = set(l[2:].strip() for l in open(sys.argv[1] + '.none.txt') if l.startswith('F '))

structs = {}
others = []
for form, size in forms(sys.argv[1]):
    if isinstance(form, list) and form and form[0] == 'DEFSTRUCT':
        head = form[1]
        name = head[0] if isinstance(head, list) else head
        if name in targets:
            info = {'names': {PREFIX + name: 'tag', name: 'name'}}
            conc = name + '-'
            for o in head[1:]:
                if isinstance(o, list) and len(o) > 1 and o[1] != 'NIL':
                    if o[0] == ':CONSTRUCTOR':
                        info['names'][o[1]] = 'ctor'
                    elif o[0] == ':PREDICATE':
                        info['names'][o[1]] = 'pred'
                    elif o[0] == ':CONC-NAME':
                        conc = o[1]
            for s in form[2:]:
                info['names'][conc + (s[0] if isinstance(s, list) else s)] = 'accessor'
            structs[name] = info
            continue
    others.append(form)

index = {}
for n, info in structs.items():
    for k, kind in info['names'].items():
        index[k] = (n, kind)

hits = collections.defaultdict(list)


def scan(form, owner):
    work = [form]
    while work:
        x = work.pop()
        if isinstance(x, list):
            if x and x[0] in ('%OBJ-WHICH', '%OBJ-IS'):
                work.append(x[1] if len(x) > 1 else None)
                for lst in x[2:]:
                    if not (isinstance(lst, list) and lst and lst[0] == 'QUOTE'):
                        work.append(lst)
                continue
            work.extend(x)
        elif isinstance(x, tuple) and x[0] == 'vec':
            work.extend(x[1])
        elif isinstance(x, str) and x in index:
            hits[index[x][0]].append((index[x][1], x, owner))


for f in others:
    owner = '?'
    if isinstance(f, list) and f and f[0] in ('DEFUN', 'DEFVAR', 'DEFPARAMETER', 'DEFSTRUCT', 'DEFMACRO'):
        h = f[1]
        owner = f[0] + ' ' + (h if isinstance(h, str) else (h[0] if isinstance(h, list) and h else '?'))
    elif isinstance(f, list) and f:
        owner = str(f[0])
    scan(f, owner)

kinds = collections.Counter()
owner_kinds = collections.Counter()
for n in sorted(structs):
    hs = hits.get(n, [])
    if not hs:
        continue
    for kind, name, owner in hs:
        kinds[kind] += 1
        oname = owner.split(' ', 1)[1] if ' ' in owner else owner
        status = 'reached' if oname in reached else ('struct' if owner.startswith('DEFSTRUCT') else 'unreached')
        owner_kinds[(kind, status, owner.split(' ')[0])] += 1
print('structures kept by a name outside tag lists', sum(1 for n in structs if hits.get(n)))
print(kinds)
for k, v in owner_kinds.most_common():
    print(v, k)
with open(sys.argv[1] + '.keepers.txt', 'w') as out:
    for n in sorted(structs):
        for kind, name, owner in hits.get(n, []):
            oname = owner.split(' ', 1)[1] if ' ' in owner else owner
            out.write(f"{n}\t{kind}\t{name}\t{owner}\t{'R' if oname in reached else '-'}\n")
