# rows.py FILE: the rows %class-members%placed%rest's arms make, by maker and by what their last argument is.
import sys, collections
sys.setrecursionlimit(100000)
sys.path.insert(0, __import__('os').path.dirname(__import__('os').path.abspath(__file__)))
from sexp import read_all
forms = read_all(open(sys.argv[1]).read())
kinds = collections.Counter()
last = collections.Counter()
shapes = collections.Counter()
rows = []
def walk(form, fn):
    if isinstance(form, list):
        if form and isinstance(form[0], str) and form[0].startswith('|java.lang.reflect.') and ('.found(' in form[0] or '.plain(' in form[0]):
            name = form[0].split('(')[0].strip('|').replace('java.lang.reflect.', '')
            rows.append((fn, name, form))
            return
        for each in form:
            walk(each, fn)
for form in forms:
    walk(form, form[1])
def kind_of(v):
    if v == 'NIL': return 'NIL'
    if isinstance(v, list):
        head = v[0]
        if isinstance(head, str) and 'STARTUP-CLOSURE' in head: return 'startup-closure'
        if head == 'LAMBDA': return 'lambda'
        return 'call:' + str(head)[:40]
    if isinstance(v, tuple): return 'string'
    return 'symbol:' + v
for fn, name, form in rows:
    kinds[name] += 1
    last[(name, kind_of(form[-1]))] += 1
print(len(forms), 'functions', len(rows), 'rows')
for k, v in sorted(kinds.items()): print(v, k)
for k, v in sorted(last.items()): print(v, k)
