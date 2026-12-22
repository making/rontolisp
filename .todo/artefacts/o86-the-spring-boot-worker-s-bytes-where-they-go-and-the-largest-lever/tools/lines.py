# lines.py MEMBERS-REST.lisp OUT: the lines %class-members%placed%rest's arms would be in the members text, an
# estimate of their form: `~|flags|test|methods|fields|lists|picks|outside|constructors`, a method `name
# flags[d][uN] returned parameters [exceptions]`, a field `name flags[uN] type`, a constructor `flags[a][uN]
# parameters`; a use for each row whose last argument is a function, numbered from FIRST_USE.
import sys, collections
sys.setrecursionlimit(100000)
sys.path.insert(0, __import__('os').path.dirname(__import__('os').path.abspath(__file__)))
from sexp import read_all
FIRST_USE = 3100
forms = read_all(open(sys.argv[1]).read())
use = [FIRST_USE]
test = [300]
ABSENT = 1 << 28
DEFAULT = 1 << 20
def place(v):
    if v == 'NIL': return '-1'
    if isinstance(v, list) and v[0] == '|%class-object|': return v[1]
    return '?' + str(v)[:20]
def places(v):
    if v == 'NIL': return '-'
    assert isinstance(v, list) and v[0] == 'VECTOR', v
    return ','.join(place(e) for e in v[1:]) or '-'
def runs_use(flags, last, stats):
    if flags & ABSENT:
        stats['absent'] += 1
        return ''
    if last == 'NIL':
        stats['runs-no-function'] += 1
        return 'r'
    if isinstance(last, str):
        stats['tester'] += 1
        return 'r'
    stats['use'] += 1
    use[0] += 1
    return 'u%d' % use[0]
stats = collections.Counter()
def method(row, stats):
    if '.plain(' in row[0]:
        _, obj, name, index, returned, flags, package, top, invoker = row
        types = thrown = 'NIL'
    else:
        _, obj, name, index, returned, types, thrown, flags, package, top, invoker = row
    flags = int(flags)
    text = name[1] + ' ' + str(flags & 0xFFFF) + ('d' if flags & DEFAULT else '') + runs_use(flags, invoker, stats) + ' ' + place(returned) + ' ' + places(types)
    if thrown != 'NIL' and places(thrown) != '-':
        text += ' ' + places(thrown)
    return text
def field(row, stats):
    _, obj, name, type_, flags, package, top, reader = row
    flags = int(flags)
    return name[1] + ' ' + str(flags & 0xFFFF) + runs_use(flags, reader, stats) + ' ' + place(type_)
def constructor(row, stats):
    _, obj, index, types, thrown, flags, package, top, maker = row
    flags = int(flags)
    text = str(flags & 0x1FFFFF) + ('a' if flags & ABSENT else '') + runs_use(flags & ~ABSENT, maker, stats).replace('r', '') + ' ' + places(types)
    if thrown != 'NIL' and places(thrown) != '-':
        text += ' ' + places(thrown)
    return text
def cases(form):
    """The (kind, answer) pairs of an arm's case over %k."""
    found = []
    def chain(f):
        if isinstance(f, list) and f and f[0] == 'IF' and isinstance(f[1], list) and f[1][0] == 'EQL':
            k = f[1][2]
            k = k[1] if isinstance(k, list) else k
            found.append((int(k), f[2]))
            if len(f) > 3: chain(f[3])
        elif isinstance(f, list) and f and f[0] == 'LET':
            chain(f[2])
    chain(form)
    return found
lines = []
shapes = collections.Counter()
per_kind_chars = collections.Counter()
for form in forms:
    name = form[1]
    if '%a' not in name or 'constants' in name or 'callees' in name:
        continue
    body = form[3]
    answers = dict(cases(body))
    shapes[tuple(sorted(answers))] += 1
    fields = [''] * 9
    fields[0] = '~'
    def unlined(v):
        return isinstance(v, list) and v and v[0] == 'VECTOR' and any(e == 'NIL' or (isinstance(e, list) and 'JAVA-THROW' in str(e[0])) for e in v[1:])
    if any(unlined(v) for v in answers.values()):
        stats['classes kept as arms'] += 1
        continue
    any_test = False
    if 0 in answers and isinstance(answers[0], list) and answers[0][0] == 'VECTOR':
        fields[3] = ';'.join(method(r, stats) for r in answers[0][1:] if r != 'NIL')
        per_kind_chars['methods'] += len(fields[3])
    if 1 in answers and isinstance(answers[1], list) and answers[1][0] == 'VECTOR':
        fields[4] = ';'.join(field(r, stats) for r in answers[1][1:])
        per_kind_chars['fields'] += len(fields[4])
    if 2 in answers and isinstance(answers[2], list) and answers[2][0] == 'VECTOR':
        fields[8] = ';'.join(constructor(r, stats) for r in answers[2][1:])
        per_kind_chars['constructors'] += len(fields[8])
    if 3 in answers:
        g = answers[3]
        if isinstance(g, list) and 'GATHERED' in str(g[0]):
            lists = g[1]
            fields[5] = ' '.join(place(e[1]) for e in lists[1:])
            fields[6] = g[2][1] if isinstance(g[2], tuple) else ''
            fields[7] = g[3][1] if isinstance(g[3], tuple) else ''
            per_kind_chars['gathered'] += len(fields[5]) + len(fields[6]) + len(fields[7])
    test[0] += 1
    fields[2] = str(test[0])
    lines.append('|'.join(fields))
print(len(lines), 'lines', sum(len(l) for l in lines), 'characters')
print(dict(per_kind_chars))
print(dict(stats))
print(shapes.most_common(8))
open(sys.argv[2], 'w').write('\n'.join(lines))
for l in lines[:6]: print(l[:400])
