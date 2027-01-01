# inside.py SEED PROGRAMS TESTS OUT: the bodies of generic classes and methods -- sealed types of a type parameter taken apart where the parameter stands for itself
# (Cons<T>(T head, Lst<T> tail)), types fixing it (record Num(int n) implements Ex<Integer>), values of a T tested, cast, compared, held in
# arrays and maps, local classes and records, static and instance, with the patterns' types written, half written and not; for Four.java (-Dtidy=true)
import random, sys
R = random.Random(0)
def pick(a): return R.choice(a)
def chance(p): return R.random() < p
ARGS = {'Integer': ['1', '-4', '7', '12'], 'String': ['"a"', '"bcd"', '""', '"zz"'], 'Double': ['0.5', '-2.0'], 'List<Integer>': ['List.of(1)', 'List.of()', 'List.of(3, 4)'], 'Point': ['new Point(1, 2)', 'new Point(0, -3)'], 'Color': ['Color.RED', 'Color.BLUE'], 'Object': ['1', '"o"', '2.5', 'new Point(5, 5)', 'List.of("l")']}
class Fam:
    """a sealed interface of one or two type parameters and the records it permits"""
    def __init__(self, i):
        self.i = i; self.n = 'F%d' % i; self.two = chance(0.3)
        self.ps = ['T', 'U'] if self.two else ['T']
        self.bound = pick(['', '', '', ' extends Comparable<T>', ' extends Object'])
        self.vs = []
        for j in range(pick([2, 3, 3, 4])):
            k = pick(['own', 'own', 'own', 'own', 'fixed' if not self.bound and not self.two else 'own', 'class'])
            comps = [pick(['T', 'T', 'self', 'self', 'int', 'String', 'List<T>', 'Optional<T>', 'Duo<T, self>', 'U' if self.two else 'T', 'Object', 'T[]', 'Map<String, T>']) for _ in range(pick([0, 1, 2, 2, 3]))]
            if k == 'class': comps = comps[:1]
            self.vs.append((self.n + 'V%d' % j, k, comps, pick(['Integer', 'String']) if k == 'fixed' else None))
        if all('self' in ' '.join(v[2]) for v in self.vs): self.vs.append((self.n + 'End', 'own', [], None))
    def ty(self, c, args):
        """a component's type where the parameters are args"""
        m = dict(zip(self.ps, args)); c = c.replace('self', '%s<%s>' % (self.n, ', '.join(args)))
        if c in m: return m[c]
        o = ''; w = ''
        for ch in c + ' ':
            if ch.isalnum(): w += ch
            else: o += m.get(w, w) + ch; w = ''
        return o.strip()
    def decl(self):
        g = '<%s%s>' % (self.ps[0] + self.bound, ', U' if self.two else ''); a = '<%s>' % ', '.join(self.ps)
        o = ['    sealed interface %s%s permits %s { }' % (self.n, g, ', '.join(v[0] for v in self.vs))]
        for n, k, comps, fx in self.vs:
            sub = {'T': fx} if fx else {}
            tys = [self.ty(c, [fx] if fx else self.ps) for c in comps]
            if k == 'class':
                o.append('    static final class %s%s implements %s%s { %s%s(%s) { %s } @Override public String toString() { return "%s"%s; } }' % (n, g, self.n, a, ''.join('final %s c%d; ' % (t, i) for i, t in enumerate(tys)), n, ', '.join('%s c%d' % (t, i) for i, t in enumerate(tys)), ' '.join('this.c%d = c%d;' % (i, i) for i in range(len(tys))), n, ''.join(' + G.text(c%d)' % i for i in range(len(tys)))))
            elif k == 'fixed': o.append('    record %s(%s) implements %s<%s> { }' % (n, ', '.join('%s c%d' % (t, i) for i, t in enumerate(tys)), self.n, fx))
            else: o.append('    record %s%s(%s) implements %s%s { }' % (n, g, ', '.join('%s c%d' % (t, i) for i, t in enumerate(tys)), self.n, a))
        return o
    def val(self, args, d):
        """a value of the family for concrete arguments"""
        vs = [v for v in self.vs if not v[3] or v[3] == args[0]]
        flat = [v for v in vs if 'self' not in ' '.join(v[2])]
        n, k, comps, fx = pick(vs if d > 0 or not flat else flat)
        if d < -3: return 'null'
        return 'new %s%s(%s)' % (n, '' if fx else '<>' if not any(c == 'T[]' for c in comps) or True else '', ', '.join(self.cv(c, args, d - 1) for c in comps))
    def cv(self, c, args, d):
        t = args[0]
        if c == 'self': return self.val(args, d)
        if c == 'T': return pick(ARGS[t])
        if c == 'U': return pick(ARGS[args[1]])
        if c == 'int': return pick(['3', '0', '-1'])
        if c == 'String': return pick(['"s"', '""', 'null'])
        if c == 'List<T>': return 'List.of(%s)' % ', '.join(pick(ARGS[t]) for _ in range(pick([0, 1, 2])))
        if c == 'Optional<T>': return pick(['Optional.empty()', 'Optional.of(%s)' % pick(ARGS[t])])
        if c == 'Duo<T, self>': return 'new Duo<>(%s, %s)' % (pick(ARGS[t]), self.val(args, d))
        if c == 'Object': return pick(ARGS['Object'])
        if c == 'T[]': return '(%s[]) new %s[] {%s}' % (t, t.split('<')[0], ', '.join(pick(ARGS[t]) for _ in range(pick([0, 1, 2]))))
        return 'Map.of("k", %s)' % pick(ARGS[t])
    def pat(self, v, args, d, whole, names):
        """a pattern of a variant; whole: it takes every value of it"""
        n, k, comps, fx = v
        written = '' if fx else pick(['<%s>' % ', '.join(args), '<%s>' % ', '.join(args), ''])
        if k == 'class' or chance(0.2):
            x = 'v%d' % len(names); names.append((x, 'whole', v)); return '%s %s' % (n + ('' if fx else '<%s>' % ', '.join(args)), x)
        ps = []
        for c in comps:
            x = 'v%d' % len(names)
            if not whole and c == 'self' and d > 0 and chance(0.6): ps.append(self.pat(pick([y for y in self.vs if not y[3]] or self.vs), args, d - 1, False, names)); continue
            if not whole and c == 'Duo<T, self>' and d > 0 and chance(0.5): ps.append('Duo(var v%d, %s)' % (len(names), (names.append((x, 'T', None)) or self.pat(pick([y for y in self.vs if not y[3]] or self.vs), args, d - 1, False, names)))); continue
            if not whole and c == 'Object' and chance(0.6): names.append((x, 'int' if (q := pick(['Integer', 'String', 'Point'])) == 'Integer' else 'Object', None)); ps.append('%s %s' % (q, x)); continue
            if chance(0.15): ps.append('_' if chance(0.5) else 'var _'); continue
            names.append((x, c, None)); ps.append('%s %s' % (pick(['var', self.ty(c, args), self.ty(c, args)]), x))
        return '%s%s(%s)' % (n, written, ', '.join(ps))
def use(f, x, c, v, me):
    """a text out of a bound variable"""
    if c == 'self': return pick(['%s(%s)' % (me, x), 'G.text(%s)' % x]) if me else 'G.text(%s)' % x
    if c == 'whole': return pick(['G.text(%s)' % x] + (['G.text(%s.c0%s)' % (x, '' if v[1] == 'class' else '()')] if v[2] else []))
    if c == 'T': return pick(['G.text(%s)' % x, 'G.kind(%s)' % x, '%s' % x, 'G.<T>same(%s, %s)' % (x, x)])
    if c == 'int': return pick(['%s + 1' % x, x]) if False else '(%s + 1)' % x
    if c == 'String': return '(%s == null ? "nul" : %s.length())' % (x, x)
    if c == 'List<T>': return pick(['%s.size()' % x, 'G.each(%s)' % x, '(%s.isEmpty() ? "e" : G.text(%s.get(0)))' % (x, x)])
    if c == 'Optional<T>': return pick(['%s.isPresent()' % x, '%s.map(y -> G.text(y)).orElse("none")' % x, '%s' % x])
    if c == 'Duo<T, self>': return pick(['G.text(%s.a())' % x, 'G.text(%s.b())' % x])
    if c == 'T[]': return pick(['%s.length' % x, 'G.text(%s)' % x])
    return 'G.text(%s)' % x
class Prog:
    def __init__(self, n):
        self.n = n; self.fs = [Fam(i) for i in range(pick([2, 3]))]; self.ms = []
    def method(self, i):
        """a generic method switching on a family, its parameter standing for itself"""
        f = pick(self.fs); g = '<%s%s>' % (f.ps[0] + f.bound, ', U' if f.two else ''); a = ', '.join(f.ps); me = 'm%d' % i
        kind = pick(['expr', 'expr', 'stmt', 'if', 'inst']); rows = []
        for _ in range(pick([0, 0, 1, 2])):
            v = pick(f.vs)
            if v[3]: continue
            names = []; p = f.pat(v, f.ps, 2, False, names); gd = ''
            b = [x for x in names if x[1] in ('T', 'int', 'List<T>', 'String')]
            if chance(0.5) and b and (not p.endswith(')') or True): x = pick(b); gd = {'T': '%s != null' % x[0], 'int': '%s > 0' % x[0], 'List<T>': '!%s.isEmpty()' % x[0], 'String': '%s != null' % x[0]}[x[1]]
            rows.append((p, gd, names, v))
        full = []
        for v in f.vs:
            names = []; args = f.ps if not v[3] else [v[3]]
            full.append((f.pat(v, args, 0, True, names), '', names, v))
        if chance(0.15): full[-1] = (None, '', [], None)
        R.shuffle(full) if full[-1][0] else None
        rows += full
        body = lambda row: '"%s"' % (row[3][0][-2:] if row[3] else 'D') + ''.join(' + ' + use(f, x, c, v, me if not (row[3] and row[3][3]) and kind != 'inst' else None) for x, c, v in row[2])
        if kind in ('if', 'inst'):
            o = ''
            for row in rows:
                if row[0]: o += 'if (t instanceof %s%s) { return %s; } ' % (row[0], ' && ' + row[1] if row[1] else '', body(row))
            return '    static %s String %s(F t) { %sreturn "no"; }'.replace('(F t)', '(%s<%s> t)' % (f.n, a)) % (g, me, o), f
        cs = ' '.join('case %s%s -> %s' % (row[0], ' when ' + row[1] if row[1] else '', ('{ String s = %s; %s }' % (body(row), 'return s;' if kind == 'stmt' else 'yield s;') if kind == 'stmt' or chance(0.2) else body(row) + ';')) if row[0] else 'default -> %s' % ('{ return "D"; }' if kind == 'stmt' else '"D";') for row in rows)
        return '    static %s String %s(%s<%s> t) { %sswitch (t) { %s }%s }' % (g, me, f.n, a, 'return ' if kind == 'expr' else '', cs, ';' if kind == 'expr' else ''), f
    def args(self, f):
        t = pick(['Integer', 'String', 'Double', 'Integer', 'String'] if f.bound == ' extends Comparable<T>' else list(ARGS))
        return [t] + ([pick(list(ARGS))] if f.two else [])
    def body(self):
        c = R.randrange(18); t = pick(list(ARGS)); x = pick(ARGS[t]); u = pick(list(ARGS)); y = pick(ARGS[u]); tc = pick(['Integer', 'String', 'Double'])
        if c < 10 and self.ms:
            i, (_, f) = pick(list(enumerate(self.ms))); a = self.args(f)
            return pick(['return m%d(%s);', 'var v = %s;\n        return m%d(v) + v;', '%s<%s> v = %%s;\n        return m%%d(v);' % (f.n, ', '.join(a))]) % ((i, f.val(a, 2).replace('<>', '<%s>' % ', '.join(a), 1)) if R.random() < 0 else (i, self.typed(f, a))) if False else self.call(i, f, a)
        if c == 10: return 'return new Cell<%s>(%s).tell(%s) + new Cell<>(%s).swap(%s).tell(%s);' % (t, x, pick(ARGS[t]), x, pick(ARGS[t]), pick(ARGS[t]))
        if c == 11: return 'return G.best(List.of(%s, %s, %s)) + "" + G.best(%s, %s);' % (*[pick(ARGS[tc]) for _ in range(3)], pick(ARGS[tc]), pick(ARGS[tc]))
        if c == 12: return 'return G.index(List.of(%s, %s), z -> %s) + "";' % (x, pick(ARGS[t]), pick(['G.text(z)', 'z.hashCode() % 3', 'G.kind(z)']))
        if c == 13: return 'return G.as(%s, %s.class).map(z -> "is" + z).orElse("not");' % (pick(ARGS['Object']), pick(['Integer', 'String', 'Point', 'Number', 'Comparable']))
        if c == 14: return 'Cell<%s>.In i = new Cell<%s>(%s).new In(%d);\n        return i.out() + i.also(%s);' % (t, t, x, pick([1, 2]), y)
        if c == 15: return 'return G.text(G.arr(new %s[] {%s, %s}, %d)) + G.text(G.fill(2, %s));' % (t.split('<')[0], x, pick(ARGS[t]), pick([1, 3]), y)
        if c == 16: return 'var s = new Stack2<%s>();\n        s.push(%s); s.push(%s);\n        for (var z : s) G.log(z);\n        return s.pop() + "" + s.peek() + s.size() + s.match(%s);' % (t, x, pick(ARGS[t]), pick(ARGS[t]))
        return 'return G.kind(%s) + G.kind(%s) + G.<%s>same(%s, %s);' % (x, y, t, x, pick(ARGS[t]))
    def call(self, i, f, a):
        v = f.val(a, 2)
        return pick(['%s<%s> v = %s;\n        return m%d(v);' % (f.n, ', '.join(a), v, i), '%s<%s> v = %s;\n        return m%d(v) + G.text(v);' % (f.n, ', '.join(a), v, i), 'return Rf.<%s>m%d(%s);' % (', '.join(a), i, v)]).replace('Rf.', 'In%d.' % self.n)
SHARED = '''    record Point(int x, int y) implements Comparable<Point> { public int compareTo(Point o) { return Integer.compare(x, o.x); } }
    enum Color { RED, BLUE }
    record Duo<A, B>(A a, B b) { <C> Duo<C, B> first(C c) { return new Duo<>(c, b); } }
    interface Body { String get() throws Exception; }
    static class Cell<T> {
        private T held; private final List<T> old = new ArrayList<>();
        Cell(T t) { held = t; }
        Cell<T> swap(T t) { old.add(held); held = t; return this; }
        String tell(T o) { return switch (held) { case String s when s.isEmpty() -> "empty"; case String s -> "s" + s + s.length(); case Integer i when i < 0 -> "neg" + -i; case Integer i -> "i" + (i + 1); case Point(int x, var y) -> "p" + (x + y); case List<?> l -> "l" + l.size(); case Color k -> "c" + k.ordinal(); default -> held.getClass().getSimpleName(); } + held.equals(o) + old; }
        class In { final int n; In(int n) { this.n = n; } T out() { return held; } <R> String also(R r) { record Both<X, Y>(X x, Y y) { } Object o = new Both<>(held, r); return o instanceof Both<?, ?>(var x, String y) ? "str" + x + y.length() : o instanceof Both<?, ?>(Integer x, var y) && x > n ? "int" + x + y : o.toString(); } }
    }
    static class Stack2<T> implements Iterable<T> {
        private Object[] at = new Object[1]; private int n;
        void push(T t) { if (n == at.length) at = Arrays.copyOf(at, n * 2); at[n++] = t; }
        @SuppressWarnings("unchecked") T pop() { if (n == 0) throw new NoSuchElementException("none"); T t = (T) at[--n]; at[n] = null; return t; }
        @SuppressWarnings("unchecked") T peek() { return n == 0 ? null : (T) at[n - 1]; }
        int size() { return n; }
        boolean match(T t) { for (T x : this) if (Objects.equals(x, t)) return true; return false; }
        public Iterator<T> iterator() { return new Iterator<>() { int i = n; public boolean hasNext() { return i > 0; } @SuppressWarnings("unchecked") public T next() { return (T) at[--i]; } }; }
    }
    static class G {
        static final StringBuilder LOG = new StringBuilder();
        static void log(Object o) { LOG.append(o).append(' '); }
        static String text(Object o) { return o instanceof Object[] a ? Arrays.toString(a) : String.valueOf(o); }
        static <T> String kind(T t) { return t instanceof Integer i ? "int" + i : t instanceof String s && !s.isBlank() ? "str" + s.charAt(0) : t instanceof Comparable<?> ? "cmp" : t instanceof Point(var x, _) ? "pt" + x : "obj"; }
        static <T> boolean same(T a, T b) { return a == b || a != null && a.equals(b); }
        static <T> String each(Iterable<? extends T> l) { var s = new StringJoiner("/"); for (T t : l) s.add(kind(t)); return s.toString(); }
        static <T extends Comparable<? super T>> T best(Collection<? extends T> c) { Iterator<? extends T> i = c.iterator(); T b = i.next(); while (i.hasNext()) { T t = i.next(); if (t.compareTo(b) > 0) b = t; } return b; }
        static <T extends Comparable<T>> T best(T a, T b) { return a.compareTo(b) >= 0 ? a : b; }
        static <K, V> Map<K, List<V>> index(List<V> l, Function<? super V, ? extends K> f) { Map<K, List<V>> m = new LinkedHashMap<>(); for (V v : l) m.computeIfAbsent(f.apply(v), k -> new ArrayList<>()).add(v); return m; }
        static <T> Optional<T> as(Object o, Class<T> c) { return c.isInstance(o) ? Optional.of(c.cast(o)) : Optional.empty(); }
        static <T> T[] arr(T[] a, int n) { T[] b = Arrays.copyOf(a, n); if (n > a.length) b[n - 1] = a[0]; return b; }
        @SuppressWarnings("unchecked") static <T> T[] fill(int n, T t) { T[] a = (T[]) new Object[n]; Arrays.fill(a, t); return a; }
        static void run(int n, Body t) { LOG.setLength(0); String r; try { r = t.get(); } catch (Exception e) { r = e.getClass().getName() + (e instanceof NullPointerException || e instanceof ClassCastException ? "" : " " + e.getMessage()); } System.out.println("t" + n + " " + r.replaceAll(";@[0-9a-f]+", ";@") + (LOG.length() > 0 ? " log " + LOG : "")); }
    }'''
def program(n, tests):
    p = Prog(n); name = 'In%d' % n; o = ['import java.util.*;', 'import java.util.function.*;', 'import java.util.stream.*;', 'public class %s {' % name, SHARED]
    for f in p.fs: o += f.decl()
    runs = []
    for i in range(tests):
        # a test is a method and the calls of it
        m = p.method(i); p.ms.append(m); f = m[1]; a = p.args(f); b = p.args(f)
        calls = '%s<%s> v = %s;\n        %s<%s> w = %s;\n        return m%d(v) + "|" + m%d(w)' % (f.n, ', '.join(a), f.val(a, 2), f.n, ', '.join(b), f.val(b, 2), i, i)
        extra = [] if chance(0.5) else None
        o += ['    //<<%d' % i, m[0], '    static String t%d() throws Exception {' % i, '        ' + calls + ';', '    }', '    //>>%d' % i]
        runs.append('        G.run(%d, %s::t%d); //==%d' % (i, name, i, i))
    p.ms = []
    for i in range(tests, tests + tests // 2):
        o += ['    //<<%d' % i, '    static String t%d() throws Exception {' % i, '        ' + p.body2(), '    }', '    //>>%d' % i]
        runs.append('        G.run(%d, %s::t%d); //==%d' % (i, name, i, i))
    o += ['    public static void main(String[] args) {'] + runs + ['    }', '}']
    return name, '\n'.join(o)
def body2(self):
    while True:
        b = self.body()
        if b: return b
Prog.body2 = body2
if __name__ == '__main__':
    seed, programs, tests, out = int(sys.argv[1]), int(sys.argv[2]), int(sys.argv[3]), sys.argv[4]
    R.seed(seed)
    with open(out, 'w') as f:
        for n in range(programs):
            name, src = program(n, tests)
            f.write('//// %s\n%s\n' % (name, src))
