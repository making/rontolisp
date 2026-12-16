# exist.py IR REACHED: the Java structures no run can make -- no image instance (a
# %OBJ-NEW of the makers) and no reached function making one (a call of its defstruct
# constructor or an %OBJ-NEW of its tag) -- and what still names each.
import os, sys, collections
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from sexp import forms, walk

PREFIX = '%struct-'
reached = set()
for line in open(sys.argv[2], errors='replace'):
    parts = line.rstrip('\n').split('\t')[0].split(' ', 3)
    if len(parts) == 4 and parts[0] == 'R':
        reached.add(parts[3])

structs = {}
ctor_of = {}
made_in_image = set()
made_by_reached = set()
defuns = {}
all_forms = []
for form, size in forms(sys.argv[1]):
    all_forms.append((form, size))
    if not isinstance(form, list) or not form:
        continue
    if form[0] == 'DEFSTRUCT':
        head = form[1]
        name = head[0] if isinstance(head, list) else head
        if '.' not in name or name.startswith('RONTOLISP::'):
            continue
        info = {'ctors': [], 'size': size, 'include': None}
        for o in (head[1:] if isinstance(head, list) else []):
            if isinstance(o, list) and o and o[0] == ':CONSTRUCTOR' and len(o) > 1 and o[1] != 'NIL':
                info['ctors'].append(o[1])
                ctor_of[o[1]] = name
            if isinstance(o, list) and o and o[0] == ':INCLUDE':
                info['include'] = o[1]
        structs[name] = info
    elif form[0] == 'DEFUN' and isinstance(form[1], str):
        defuns[form[1]] = form

for name, form in defuns.items():
    image = name.startswith('RONTOLISP::%STARTUP-NEW') or name.startswith('%STARTUP-NEW')
    live = image or name in reached
    if not live:
        continue
    for x in walk(form):
        if isinstance(x, list) and x:
            h = x[0]
            if h == '%OBJ-NEW' and len(x) > 1:
                t = x[1]
                t = t[1] if isinstance(t, list) and t and t[0] == 'QUOTE' else t
                if isinstance(t, str) and t.startswith(PREFIX):
                    (made_in_image if image else made_by_reached).add(t[len(PREFIX):])
            elif isinstance(h, str) and h in ctor_of:
                made_by_reached.add(ctor_of[h])

exist = made_in_image | made_by_reached
none = [n for n in structs if n not in exist]
print('java structures', len(structs), 'image', len(made_in_image & set(structs)), 'made by reached code',
      len(made_by_reached & set(structs)), 'either', len(exist & set(structs)), 'neither', len(none))
print('their defstruct text', sum(structs[n]['size'] for n in none))
# a structure none of whose family exists
children = collections.defaultdict(list)
for n, info in structs.items():
    if info['include']:
        children[info['include']].append(n)


def family_exists(n, seen=None):
    if n in exist:
        return True
    return any(family_exists(c) for c in children[n])


nofam = [n for n in none if not family_exists(n)]
print('of them with no instance below either', len(nofam))
cats = collections.Counter('.'.join(n.split('.')[:2]) for n in none)
print(cats.most_common(15))
exc = sum(1 for n in none if 'Exception' in n or 'Error' in n)
print('exception/error classes', exc)
with open(sys.argv[1] + '.none.txt', 'w') as out:
    for n in sorted(none):
        out.write(('F ' if n in nofam else '- ') + n + '\n')
