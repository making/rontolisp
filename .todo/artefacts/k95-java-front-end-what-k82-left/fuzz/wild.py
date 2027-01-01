# wild.py SEED PROGRAMS TESTS OUT: generic methods over parameters of random wildcard types, each read down to
# its leaves by loops, patterns (arguments written or not), narrower types, streams and the program's own classes
import random, sys
seed, programs, tests, out = int(sys.argv[1]), int(sys.argv[2]), int(sys.argv[3]), sys.argv[4]
R = random.Random(seed)
SHARED = '''
    sealed interface Opt<T> { } record Som<T>(T v) implements Opt<T> { } record Non<T>() implements Opt<T> { }
    sealed interface Ei<L, R> permits Le, Ri { } record Le<L, R>(L v) implements Ei<L, R> { } record Ri<L, R>(R v) implements Ei<L, R> { }
    sealed interface Tree<T> { } record Leaf<T>(T v) implements Tree<T> { } record Fork<T>(Tree<T> l, Tree<T> r) implements Tree<T> { }
    record Pair<A, B>(A a, B b) { <C> Pair<C, B> first(Function<? super A, ? extends C> f) { return new Pair<>(f.apply(a), b); } <C> C fold(BiFunction<? super A, ? super B, ? extends C> f) { return f.apply(a, b); } }
    static class Cell<T> { T v; Cell(T v) { this.v = v; } T get() { return v; } <R> Cell<R> map(Function<? super T, ? extends R> f) { return new Cell<>(f.apply(v)); } <R> R with(Function<? super Cell<T>, ? extends R> f) { return f.apply(this); } }
    static class Tagged<T> extends Cell<T> { String tag = "t"; Tagged(T v) { super(v); } }
    static class Nums<T extends Number> extends Cell<T> { Nums(T v) { super(v); } int i() { return v.intValue(); } }
    interface Body { Object get() throws Exception; }
    static void run(int n, Body b) { String r; try { r = String.valueOf(b.get()); } catch (Exception e) { r = e.getClass().getName() + (e instanceof NullPointerException || e instanceof ClassCastException ? "" : " " + e.getMessage()); } System.out.println("t" + n + " " + r); }
'''
# leaves: name, bound of a type parameter, how a value is read, values
LEAF = [('Number', ['%s.intValue()', '(%s.doubleValue() + 1)', '%s.hashCode()'], [('Integer', ['1', '7', '-3']), ('Double', ['2.5', '0.5']), ('Long', ['4L', '9L'])]),
        ('CharSequence', ['%s.length()', '%s.toString().toUpperCase()', '%s.charAt(0)'], [('String', ['"abc"', '"z"', '"hi"'])]),
        ('Comparable<?>', ['%s.toString()', 'String.valueOf(%s)'], [('Integer', ['5', '6']), ('String', ['"q"', '"rs"'])]),
        ('Object', ['%s', '%s.hashCode()', 'String.valueOf(%s)'], [('Integer', ['5', '6']), ('String', ['"q"', '"rs"']), ('List<Integer>', ['List.of(1, 2)', 'List.of()'])])]
class T:  # a type: ctor, args (each (wild, T)), or leaf
    def __init__(s, c, a=(), leaf=None, name=None): s.c, s.a, s.leaf, s.name = c, a, leaf, name
def text(t): return t.name if t.leaf else t.c + '<' + ', '.join(w + text(x) for w, x in t.a) + '>'
CTORS = ['List', 'Collection', 'Set', 'Iterable', 'Map', 'Opt', 'Ei', 'Tree', 'Pair', 'Cell', 'Supplier', 'Function', 'Optional', 'Stream', 'Tagged', 'Iterator', 'Map.Entry', 'Callable']
class Ctx:
    def __init__(s, i): s.i, s.n, s.params = i, 0, []
    def var(s, p='x'): s.n += 1; return p + str(s.n)
def leaf(c):
    k = R.randrange(4); bound, reads, vals = LEAF[k]; conc = R.choice(vals)
    if R.random() < .55:
        for (nm, kk, cc) in c.params:
            if kk == k and R.random() < .7: return T('leaf', (), (k, cc), nm)
        nm = 'ABCDEFG'[len(c.params)]; c.params.append((nm, k, conc)); return T('leaf', (), (k, conc), nm)
    return T('leaf', (), (k, conc), bound if R.random() < .7 else conc[0])
def wild(x):
    r = R.random()
    return '' if r < .25 else '? extends ' if r < .95 or True else ''
def typ(c, d):
    if d == 0: return leaf(c)
    k = R.choice(CTORS)
    sub = lambda: (lambda x: (wild(x), x))(typ(c, d - 1 if R.random() < .7 else 0))
    if k == 'Map' or k == 'Map.Entry': return T(k, (('', T('leaf', (), (1, LEAF[1][2][0]), 'String')), sub()))
    if k == 'Function': return T(k, ((R.choice(['', '? super ']), T('leaf', (), (1, LEAF[1][2][0]), 'String')), sub()))
    if k in ('Ei', 'Pair'): return T(k, (sub(), sub()))
    return T(k, (sub(),))
def val(t, top=False):
    if t.leaf: return R.choice(t.leaf[1][1])
    a = [x for _, x in t.a]; c = t.c
    if c in ('List', 'Collection', 'Iterable', 'Set'):
        es = [val(a[0]) for _ in range(1 if c == 'Set' else R.randint(1, 3))]
        if c == 'Set' or (c != 'List' and R.random() < .3): return 'Set.of(%s)' % es[0]
        return 'List.of(%s)' % ', '.join(es) if R.random() < .7 else 'new ArrayList<>(List.of(%s))' % ', '.join(es)
    if c == 'Map': return 'Map.of("k", %s)' % val(a[1]) if R.random() < .6 else 'new TreeMap<>(Map.of("a", %s, "b", %s))' % (val(a[1]), val(a[1]))
    if c == 'Map.Entry': return 'Map.entry("k", %s)' % val(a[1])
    if c == 'Opt': return 'new Som<>(%s)' % val(a[0])
    if c == 'Ei': return R.choice(['new Le<%s, %s>(%s)' % (conc(a[0]), conc(a[1]), val(a[0])), 'new Ri<%s, %s>(%s)' % (conc(a[0]), conc(a[1]), val(a[1]))])
    if c == 'Tree': return 'new Fork<>(new Leaf<>(%s), new Leaf<>(%s))' % (val(a[0]), val(a[0])) if R.random() < .6 else 'new Leaf<>(%s)' % val(a[0])
    if c == 'Pair': return 'new Pair<>(%s, %s)' % (val(a[0]), val(a[1]))
    if c == 'Cell': return R.choice(['new Cell<>(%s)', 'new Tagged<>(%s)']) % val(a[0])
    if c == 'Tagged': return 'new Tagged<>(%s)' % val(a[0])
    if c in ('Supplier', 'Callable'): return '() -> ' + val(a[0])
    if c == 'Function': return '_ -> ' + val(a[1])
    if c == 'Optional': return 'Optional.of(%s)' % val(a[0])
    if c == 'Stream': return 'Stream.of(%s)' % val(a[0])
    if c == 'Iterator': return 'List.of(%s).iterator()' % val(a[0])
def conc(t):  # the type of the value made
    if t.leaf: return t.leaf[1][0]
    return t.c + '<' + ', '.join(('' if x.leaf else '? extends ' if w and False else '') + conc(x) for w, x in t.a) + '>'
def arg(t, i): w, x = t.a[i]; return w + text(x)
def read(c, e, t, ind):  # statements appending what e holds to s
    p = '    ' * ind; v = c.var(); go = lambda ex, x: read(c, ex, x, ind + 1)
    if t.leaf: return p + 's.append(%s).append(\' \');\n' % (R.choice(LEAF[t.leaf[0]][1]) % e)
    a = [x for _, x in t.a]; k = t.c; o = ''
    decl = lambda i: 'var' if R.random() < .5 or (t.a[i][0] and False) else text(a[i])
    if k in ('List', 'Collection', 'Iterable', 'Set'):
        r = R.randrange(7)
        if r == 0 and k != 'List': n = R.choice(['List', 'Set'] if k != 'Set' else ['SortedSet', 'NavigableSet']); return p + 'if (%s instanceof %s<%s> %s) {\n' % (e, n, arg(t, 0), v) + p + '    s.append(%s.size());\n' % v + p + '}\n' + p + 'for (%s %s : %s) {\n' % (decl(0), v + 'e', e) + go(v + 'e', a[0]) + p + '}\n'
        if r == 1: return p + '%s.forEach(%s -> {\n' % (e, v) + go(v, a[0]) + p + '});\n'
        if r == 2 and k != 'Iterable': return p + '%s.stream().%sforEach(%s -> {\n' % (e, R.choice(['', 'limit(2).', 'filter(z -> z != null).', 'skip(0).', 'map(z -> z).', 'peek(z -> s.append(\'.\')).']), v) + go(v, a[0]) + p + '});\n'
        if r == 3: return p + '{\n' + p + '    var %s = %s.iterator();\n' % (v, e) + p + '    while (%s.hasNext()) {\n' % v + p + '        %s %sn = %s.next();\n' % (decl(0), v, v) + read(c, v + 'n', a[0], ind + 2) + p + '    }\n' + p + '}\n'
        if r == 4 and k == 'List': return p + 'for (int %s = 0; %s < %s.size(); %s++) {\n' % (v, v, e, v) + go('%s.get(%s)' % (e, v), a[0]) + p + '}\n'
        if r == 5 and k != 'Iterable': return p + 'for (%s %s : new ArrayList<>(%s)) {\n' % (decl(0), v, e) + go(v, a[0]) + p + '}\n'
        if r == 6 and k == 'List' : return p + 'if (%s instanceof ArrayList<%s> %s && !%s.isEmpty()) {\n' % (e, arg(t, 0), v, v) + go('%s.getLast()' % v, a[0]) + p + '}\n' + p + 'else {\n' + go('%s.getFirst()' % e, a[0]) + p + '}\n'
        return p + 'for (%s %s : %s) {\n' % (decl(0), v, e) + go(v, a[0]) + p + '}\n'
    if k == 'Map':
        r = R.randrange(5)
        if r == 0: return p + '%s.forEach((%sk, %s) -> {\n' % (e, v, v) + p + '    s.append(%sk);\n' % v + go(v, a[1]) + p + '});\n'
        if r == 1: return p + 'for (var %s : %s.entrySet()) {\n' % (v, e) + p + '    s.append(%s.getKey().length());\n' % v + go(v + '.getValue()', a[1]) + p + '}\n'
        if r == 2: return p + 'for (Map.Entry<String, %s> %s : %s.entrySet()) {\n' % (arg(t, 1), v, e) + go(v + '.getValue()', a[1]) + p + '}\n'
        if r == 3: return p + 'if (%s instanceof TreeMap<String, %s> %s) {\n' % (e, arg(t, 1), v) + go(v + '.firstEntry().getValue()', a[1]) + p + '}\n'
        return p + 'for (%s %s : %s.values()) {\n' % (decl(1), v, e) + go(v, a[1]) + p + '}\n'
    if k == 'Map.Entry': return p + 's.append(%s.getKey());\n' % e + read(c, e + '.getValue()', a[1], ind)
    if k == 'Opt':
        r = R.randrange(5); tv = decl(0)
        if r == 0: return p + 'switch (%s) {\n' % e + p + '    case Som(%s %s) -> {\n' % ('var', v) + read(c, v, a[0], ind + 2) + p + '    }\n' + p + '    case Non() -> s.append("none");\n' + p + '}\n'
        if r == 1: return p + 'switch (%s) {\n' % e + p + '    case Som<%s>(%s %s) -> {\n' % (arg(t, 0), tv, v) + read(c, v, a[0], ind + 2) + p + '    }\n' + p + '    case Non<%s> %sn -> s.append("none");\n' % (arg(t, 0), v) + p + '}\n'
        if r == 2: return p + 'if (%s instanceof Som<%s>(%s %s)) {\n' % (e, arg(t, 0), tv, v) + go(v, a[0]) + p + '}\n'
        if r == 3: return p + 'if (%s instanceof Som<%s> %s) {\n' % (e, arg(t, 0), v) + go(v + '.v()', a[0]) + p + '}\n'
        return p + 'if (!(%s instanceof Som(var %s))) {\n' % (e, v) + p + '    throw new IllegalStateException("none");\n' + p + '}\n' + read(c, v, a[0], ind)
    if k == 'Ei':
        r = R.randrange(3); x, y = v + 'l', v + 'r'
        if r == 0: return p + 'switch (%s) {\n' % e + p + '    case Le(var %s) -> {\n' % x + read(c, x, a[0], ind + 2) + p + '    }\n' + p + '    case Ri(var %s) -> {\n' % y + read(c, y, a[1], ind + 2) + p + '    }\n' + p + '}\n'
        if r == 1: return p + 'switch (%s) {\n' % e + p + '    case Le<%s, %s>(%s %s) -> {\n' % (arg(t, 0), arg(t, 1), decl(0), x) + read(c, x, a[0], ind + 2) + p + '    }\n' + p + '    case Ri<%s, %s> %s -> {\n' % (arg(t, 0), arg(t, 1), y) + read(c, y + '.v()', a[1], ind + 2) + p + '    }\n' + p + '}\n'
        return p + 'if (%s instanceof Le<%s, %s> %s) {\n' % (e, arg(t, 0), arg(t, 1), x) + go(x + '.v()', a[0]) + p + '}\n' + p + 'else if (%s instanceof Ri<%s, %s>(var %s)) {\n' % (e, arg(t, 0), arg(t, 1), y) + go(y, a[1]) + p + '}\n'
    if k == 'Tree':
        r = R.randrange(3)
        if r == 0: return p + 'if (%s instanceof Fork(Leaf(var %s), var %sr)) {\n' % (e, v, v) + go(v, a[0]) + p + '}\n'
        if r == 1: return p + 'switch (%s) {\n' % e + p + '    case Leaf(var %s) -> {\n' % v + read(c, v, a[0], ind + 2) + p + '    }\n' + p + '    case Fork<%s>(var %sl, Leaf<%s>(var %s)) -> {\n' % (arg(t, 0), v, arg(t, 0), v) + read(c, v, a[0], ind + 2) + p + '    }\n' + p + '    case Fork<%s> %sf -> s.append("fork");\n' % (arg(t, 0), v) + p + '}\n'
        return p + 'for (var %s : leaves(%s)) {\n' % (v, e) + go(v, a[0]) + p + '}\n'
    if k == 'Pair':
        r = R.randrange(5); x, y = v + 'a', v + 'b'
        if r == 0: return p + 'if (%s instanceof Pair(var %s, var %s)) {\n' % (e, x, y) + go(x, a[0]) + go(y, a[1]) + p + '}\n'
        if r == 1: return p + '%s.fold((%s, %s) -> {\n' % (e, x, y) + go(x, a[0]) + go(y, a[1]) + p + '    return 0;\n' + p + '});\n'
        if r == 2: return p + 'switch (%s) {\n' % e + p + '    case Pair<%s, %s>(%s %s, %s %s) -> {\n' % (arg(t, 0), arg(t, 1), decl(0), x, decl(1), y) + read(c, x, a[0], ind + 2) + read(c, y, a[1], ind + 2) + p + '    }\n' + p + '}\n'
        if r == 3: return p + '{\n' + p + '    var %s = %s.first(z -> List.of(z));\n' % (x, e) + go(x + '.a().get(0)', a[0]) + go(x + '.b()', a[1]) + p + '}\n'
        return read(c, e + '.a()', a[0], ind) + read(c, e + '.b()', a[1], ind)
    if k in ('Cell', 'Tagged'):
        r = R.randrange(5)
        if r == 0: return p + '%s.map(%s -> {\n' % (e, v) + go(v, a[0]) + p + '    return 1;\n' + p + '});\n'
        if r == 1 and k == 'Cell': return p + 'if (%s instanceof Tagged<%s> %s) {\n' % (e, arg(t, 0), v) + p + '    s.append(%s.tag);\n' % v + go(v + '.v', a[0]) + p + '}\n' + p + 'else {\n' + go(e + '.v', a[0]) + p + '}\n'
        if r == 2: return p + '{\n' + p + '    var %s = %s.with(z -> z.get());\n' % (v, e) + go(v, a[0]) + p + '}\n'
        if r == 3: return p + '{\n' + p + '    Supplier<%s> %s = %s::get;\n' % ('? extends ' + text(a[0]), v, e) + go(v + '.get()', a[0]) + p + '}\n'
        return read(c, e + R.choice(['.get()', '.v']), a[0], ind)
    if k == 'Callable': return p + 'try {\n' + p + '    var %s = %s.call();\n' % (v, e) + go(v, a[0]) + p + '}\n' + p + 'catch (Exception ex) {\n' + p + '    throw new IllegalStateException(ex);\n' + p + '}\n'
    if k == 'Supplier': return read(c, e + '.get()', a[0], ind) if R.random() < .5 else p + 'for (var %s : List.of(%s.get())) {\n' % (v, e) + go(v, a[0]) + p + '}\n'
    if k == 'Function':
        r = R.randrange(3)
        if r == 0: return p + '%s.andThen(%s -> {\n' % (e, v) + go(v, a[1]) + p + '    return "";\n' + p + '}).apply("s");\n'
        if r == 1: return p + 'Stream.of("s").map(%s).forEach(%s -> {\n' % (e, v) + go(v, a[1]) + p + '});\n'
        return read(c, e + '.apply("s")', a[1], ind)
    if k == 'Optional':
        r = R.randrange(4)
        if r == 0: return p + '%s.ifPresent(%s -> {\n' % (e, v) + go(v, a[0]) + p + '});\n'
        if r == 1: return p + 'for (var %s : %s.stream().toList()) {\n' % (v, e) + go(v, a[0]) + p + '}\n'
        if r == 2: return p + '%s.map(z -> z).ifPresentOrElse(%s -> {\n' % (e, v) + go(v, a[0]) + p + '}, () -> s.append("empty"));\n'
        return read(c, e + R.choice(['.get()', '.orElseThrow()']), a[0], ind)
    if k == 'Stream':
        r = R.randrange(4)
        if r == 0: return p + 'for (var %s : %s.toList()) {\n' % (v, e) + go(v, a[0]) + p + '}\n'
        if r == 1: return p + '%s.collect(Collectors.toList()).forEach(%s -> {\n' % (e, v) + go(v, a[0]) + p + '});\n'
        if r == 2: return p + '%s.collect(Collectors.groupingBy(z -> 1)).get(1).forEach(%s -> {\n' % (e, v) + go(v, a[0]) + p + '});\n'
        return read(c, e + '.findFirst().get()', a[0], ind)
    if k == 'Iterator': return p + '{\n' + p + '    var %si = %s;\n' % (v, e) + p + '    while (%si.hasNext()) {\n' % v + p + '        %s %s = %si.next();\n' % (decl(0), v, v) + read(c, v, a[0], ind + 2) + p + '    }\n' + p + '}\n'
    raise Exception(k)
SHARED += '''    static <T> List<T> leaves(Tree<? extends T> t) { List<T> o = new ArrayList<>(); walk(t, o); return o; }
    private static <T> void walk(Tree<? extends T> t, List<? super T> o) { switch (t) { case Leaf<? extends T>(var v) -> o.add(v); case Fork<? extends T>(var l, var r) -> { walk(l, o); walk(r, o); } } }
'''
with open(out, 'w') as f:
    for n in range(programs):
        name = 'Wi%d' % n; o = ['//// ' + name, 'import java.util.*;', 'import java.util.concurrent.*;', 'import java.util.function.*;', 'import java.util.stream.*;', 'public class %s {' % name, SHARED]; runs = []
        for i in range(tests):
            c = Ctx(i); t = typ(c, R.choice([1, 2, 2, 3, 3, 4])); body = read(c, 'in', t, 2); ps = ', '.join(nm + ('' if LEAF[k][0] == 'Object' else ' extends ' + LEAF[k][0]) for nm, k, _ in c.params)
            call = 'f%d(%s)' % (i, val(t))
            o += ['    //<<%d' % i, '    static %sString f%d(%s in) {\n        StringBuilder s = new StringBuilder();\n%s        return s.toString();\n    }' % ('<%s> ' % ps if ps else '', i, text(t), body), '    static String t%d() throws Exception {\n        return %s;\n    }' % (i, call), '    //>>%d' % i]
            runs.append('        run(%d, %s::t%d); //==%d' % (i, name, i, i))
        o += ['    public static void main(String[] args) {'] + runs + ['    }', '}', '']
        f.write('\n'.join(o))
print(programs, 'programs')
