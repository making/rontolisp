# kept_whole.py IR REACHED FUNCSIZES: the functions .fold.reached calls unreached that the
# module still holds (the [func-size] names of its build log), their code bytes and what
# names each: a reached defun's form (code / quoted data), an unreached defun's form, or
# no form at all (a function value the run time's heap holds). Totals by kind and a
# detail line per function on IR.namers.txt.
import collections
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from sexp import forms


def member(name):
    name = name.upper()
    return name.split('::', 1)[1] if '::' in name else name


reached = set()
unreached = set()
for line in open(sys.argv[2], errors='replace'):
    parts = line.rstrip('\n').split('\t')[0].split(' ', 3)
    if len(parts) == 4:
        if parts[0] == 'R':
            reached.add(member(parts[3]))
        else:
            unreached.add(parts[3])
sizes = {}
for line in open(sys.argv[3], errors='replace'):
    if line.startswith('[func-size] ') and 'total' not in line:
        parts = line.rstrip('\n').split('\t')
        sizes[parts[2]] = sizes.get(parts[2], 0) + int(parts[0].split()[1])
targets = {n for n in unreached if n in sizes}
refs = collections.defaultdict(list)
for form, size in forms(sys.argv[1]):
    kind = '?'
    owner = ''
    if isinstance(form, list) and form:
        if form[0] in ('DEFUN', 'DEFVAR', 'DEFPARAMETER', 'DEFMACRO') and len(form) > 1:
            kind = form[0]
            owner = member(form[1]) if isinstance(form[1], str) else str(form[1])
        else:
            owner = str(form[0])
    work = [(form, False)]
    while work:
        x, quoted = work.pop()
        if isinstance(x, list):
            q = quoted or (len(x) == 2 and x[0] == 'QUOTE')
            for y in x:
                work.append((y, q))
        elif isinstance(x, tuple) and x[0] == 'vec':
            for y in x[1]:
                work.append((y, True))
        elif isinstance(x, str) and x in targets:
            if not (kind == 'DEFUN' and owner == member(x)):
                refs[x].append((owner, kind, quoted))
print('unreached functions in the module', len(targets), 'code bytes', sum(sizes[n] for n in targets))
kinds = collections.Counter()
bytes_of = collections.Counter()
with open(sys.argv[1] + '.namers.txt', 'w') as out:
    for n in sorted(targets, key=lambda n: -sizes[n]):
        r = refs.get(n, [])
        rc = sorted({o for o, k, q in r if k == 'DEFUN' and o in reached and not q})
        rq = sorted({o for o, k, q in r if k == 'DEFUN' and o in reached and q})
        uc = sorted({o for o, k, q in r if k == 'DEFUN' and o not in reached and not q})
        uq = sorted({o for o, k, q in r if k == 'DEFUN' and o not in reached and q})
        other = sorted({(k, o) for o, k, q in r if k != 'DEFUN'})
        if rc:
            c = 'named by reached code'
        elif rq:
            c = 'named by quoted data of reached code'
        elif uc or uq:
            c = 'named only by unreached defuns'
        elif other:
            c = 'named by another form'
        else:
            c = 'named by no form (run-time heap)'
        kinds[c] += 1
        bytes_of[c] += sizes[n]
        out.write(f"{sizes[n]}\t{c}\t{n}\n")
        for label, owners in (('R-code', rc), ('R-quoted', rq), ('U', uc + uq), ('other', [str(x) for x in other])):
            if owners:
                out.write(f"    {label}: {', '.join(owners[:8])}{' ...' if len(owners) > 8 else ''}\n")
for c, v in sorted(kinds.items(), key=lambda kv: -bytes_of[kv[0]]):
    print(f'  {v} functions, {bytes_of[c]} B: {c}')
