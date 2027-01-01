"""covers.py SEED N OUT: snippets for Accepts.java: switches over generic sealed types of random parameterizations, with and without
some of their cases, patterns naming types and records. The question is whether the switch compiles (JLS 14.11.1.1), not its value."""
import random, sys

seed, n, out = int(sys.argv[1]), int(sys.argv[2]), sys.argv[3]
R = random.Random(seed)
ATOMS = ['String', 'Integer', 'Number', 'CharSequence', 'Object', 'Runnable', 'List<String>', 'List<Integer>', 'Long']


def atom():
    return R.choice(ATOMS)


def handed(ps):
    """what a class hands its superclass"""
    r = R.random()
    if ps and r < .55:
        return R.choice(ps)
    if ps and r < .65:
        return 'List<%s>' % R.choice(ps)
    return atom()


def hierarchy(k):
    """a sealed interface of one or two parameters, records and a nested sealed interface under it"""
    top = 'S%d' % k
    arity = R.choice([1, 1, 1, 2])
    ps = ['A', 'B'][:arity]
    decl, leaves = ['sealed interface %s<%s> { }' % (top, ', '.join(ps))], []
    mid = None
    if R.random() < .4:
        mid = top + 'M'
        mps = ['X', 'Y'][:R.choice([0, 1, 1, 2])]
        decl.append('sealed interface %s%s extends %s<%s> { }' % (mid, '<%s>' % ', '.join(mps) if mps else '', top, ', '.join(handed(mps) for _ in ps)))
    for i in range(R.randint(2, 4)):
        own = ['P', 'Q'][:R.choice([0, 0, 1, 1, 1, 2])]
        bounded = [p + (' extends Number' if R.random() < .15 else ' extends Comparable<%s>' % p if R.random() < .1 else '') for p in own]
        name = '%sR%d' % (top, i)
        if mid and i > 0 and R.random() < .5:
            sup = mid + ('<%s>' % ', '.join(handed(own) for _ in mps) if mps else '')
        else:
            sup = '%s<%s>' % (top, ', '.join(handed(own) for _ in ps))
        comp = R.choice(['int v', '%s v' % (own[0] if own else 'String'), '%s<%s> v' % (top, ', '.join(R.choice(own + ['String', 'Integer', '?']) for _ in ps))])
        decl.append('record %s%s(%s) implements %s { }' % (name, '<%s>' % ', '.join(bounded) if own else '', comp, sup))
        leaves.append((name, len(own), comp))
    if mid and not any(mid in d.split('implements')[-1] for d in decl[2:]):
        decl.append('record %sR9() implements %s { }' % (top, mid + ('<%s>' % ', '.join('String' for _ in mps) if mps else '')))
        leaves.append(('%sR9' % top, 0, ''))
    return top, arity, decl, leaves


def argument(tp):
    r = R.random()
    if r < .2:
        return '?'
    if r < .35:
        return '? extends ' + R.choice(['Number', 'CharSequence', 'Comparable<?>', 'List<?>', 'List<? extends Number>', 'Object'])
    if r < .42:
        return '? super ' + R.choice(['Integer', 'String', 'Number'])
    if r < .6 and tp:
        return R.choice(tp)[0]
    return atom()


tests, shared = [], []
k = 0
while len(tests) < n:
    top, arity, decl, leaves = hierarchy(k)
    k += 1
    shared += decl
    for _ in range(8):
        tp = [('T', 'T' + R.choice(['', '', ' extends Number', ' extends CharSequence', ' extends Comparable<T>'])), ('U', 'U')][:R.choice([0, 1, 1, 2])]
        sel = '%s<%s>' % (top, ', '.join(argument(tp) for _ in range(arity)))
        cases = [c for c in leaves if R.random() < .75] or leaves[:1]
        body = []
        for i, (name, m, comp) in enumerate(cases):
            typed = '%s<%s>' % (name, ', '.join('?' for _ in range(m))) if m else name
            body.append('case %s -> %d;' % ('%s(var c)' % name if comp and R.random() < .3 else '%s x%d' % (typed if R.random() < .8 or not m else name, i), i))
        head = '<%s> ' % ', '.join(d for _, d in tp) if tp else ''
        tests.append('    static %sint f(%s q) { return switch (q) { %s }; }' % (head, sel, ' '.join(body)))
open(out, 'w').write('    ' + '\n    '.join(shared) + '\n====\n' + '\n--\n'.join(tests) + '\n')
print(len(tests), 'snippets')
