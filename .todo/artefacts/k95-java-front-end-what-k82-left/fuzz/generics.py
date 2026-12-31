# generics.py SEED PROGRAMS TESTS OUT: generic classes and methods a program declares, and calls of them composed at random -- bounded and recursive type
# parameters, wildcards read and written, generic arrays, inner classes of a generic class, interfaces implemented for a type argument (the bridges a
# compiler makes), generic lambdas and records, the library's collections given comparators and functions -- for tidy.py and Four.java
import random, sys
R = random.Random(0)
def pick(a): return R.choice(a)
def chance(p): return R.random() < p
T = ['Integer', 'String', 'Double', 'Long', 'Amount', 'Character']
NUM = ['Integer', 'Double', 'Long']
def value(t):
    if isinstance(t, tuple):
        if t[0] == 'List': return 'List.of(%s)' % ', '.join(value(t[1]) for _ in range(pick([1, 2, 3])))
        if t[0] == 'Pair': return 'new Pair<>(%s, %s)' % (value(t[1]), value(t[2]))
        if t[0] == 'Box': return 'new Box<>(%s)' % value(t[1])
        if t[0] == 'Tree': return pick(['Tree.leaf(%s)', 'Tree.leaf(%s).add(%s)', 'new Tree<%s>(null, %%s, null)' % text(t[1])]).replace('%s', '\0').replace('\0', value(t[1]), 1).replace('\0', value(t[1]))
        if t[0] == 'Opt': return pick(['Opt.of(%s)' % value(t[1]), 'Opt.<%s>none()' % text(t[1])])
    if t == 'Integer': return str(pick([0, 1, 2, 3, 5, 7, 42, -4]))
    if t == 'String': return pick(['"a"', '"bb"', '"ccc"', '"zz"', '""'])
    if t == 'Double': return pick(['0.5', '2.0', '-1.25'])
    if t == 'Long': return pick(['3L', '-1L', '5000000000L'])
    if t == 'Character': return pick(["'a'", "'z'"])
    return 'new Amount(%d, "%s")' % (pick([1, 5, 9]), pick(['EUR', 'JPY']))
def text(t): return t if isinstance(t, str) else t[0] + '<' + ', '.join(text(x) for x in t[1:]) + '>'
def fn(x, t, to):
    """an expression of type `to` out of x of type t"""
    if to == 'String': return pick(['"s" + %s', 'String.valueOf(%s)', '%s.toString()', 'G.str(%s)']) % x
    if to == 'Integer': return {'Integer': pick(['%s + 1', '%s * %s', '-%s']).replace('%s', x), 'String': x + '.length()', 'Double': x + '.intValue()', 'Long': x + '.intValue()', 'Amount': x + '.cents()', 'Character': '(int) ' + x}.get(t, '%s.hashCode() & 15' % x)
    if to == 'Double': return '(%s) / 2.0' % fn(x, t, 'Integer')
    if to == 'Long': return '(long) (%s)' % fn(x, t, 'Integer')
    if to == 'Character': return "(char) ('a' + ((%s) & 7))" % fn(x, t, 'Integer')
    if to == 'Amount': return 'new Amount(%s, "X")' % fn(x, t, 'Integer')
    if to[0] == 'List': return 'List.of(%s)' % fn(x, t, to[1])
    if to[0] == 'Box': return 'new Box<>(%s)' % fn(x, t, to[1])
    if to[0] == 'Pair': return 'new Pair<>(%s, %s)' % (fn(x, t, to[1]), fn(x, t, to[2]))
    if to[0] == 'Opt': return 'Opt.of(%s)' % fn(x, t, to[1])
    if to[0] == 'Tree': return 'Tree.leaf(%s)' % fn(x, t, to[1])
class E:
    k = 0
    def v(self): self.k += 1; return 'x%d' % self.k
    def ty(self, d=1): return pick(T) if d == 0 or chance(0.7) else pick([('List', pick(T)), ('Box', pick(T)), ('Pair', pick(T), pick(T)), ('Opt', pick(T))])
    def lam(self, t, to):
        x = self.v()
        if (t, to) in REFS and chance(0.4): return pick(REFS[(t, to)])
        if chance(0.15): return '(%s %s) -> %s' % (text(t), x, fn(x, t, to))
        return '%s -> %s' % (x, fn(x, t, to))
    def cmp(self, t):
        x = self.v()
        return pick(['Comparator.naturalOrder()', 'Comparator.reverseOrder()', '(a, b) -> b.compareTo(a)', 'Comparator.comparing(%s -> %s)' % (x, fn(x, t, 'Integer')), '%s::compareTo' % t, 'G.<%s>byText()' % t, 'G.by(%s)' % self.lam(t, 'String')])
    def expr(self, t, d):
        """an expression of type t"""
        if d <= 0: return value(t)
        f = R.randrange(26)
        u = self.ty(0); w = pick(T)
        if isinstance(t, tuple):
            if t[0] == 'List':
                e = t[1]
                r = ['G.map(%s, %s)' % (self.expr(('List', u), d - 1), self.lam(u, e)), 'G.repeat(%s, %d)' % (self.expr(e, d - 1), pick([1, 2])), 'G.concat(%s, %s)' % (self.expr(t, d - 1), value(t)), 'G.pack(%s, %s)' % (value(e), value(e)), '%s.toList()' % self.par(self.expr(('Box', e), d - 1)), 'new Box<>(%s).get()' % self.expr(t, d - 1), 'G.rev(%s)' % self.expr(t, d - 1),
                     'G.keep(%s, %s -> %s != null)' % (self.expr(t, d - 1), self.v(), 'G.LOG'), 'new ArrayList<>(%s)' % self.expr(t, d - 1), 'G.fill(new ArrayList<%s>(), %s)' % (text(e), value(e)), 'List.copyOf(%s)' % self.expr(t, d - 1)]
                if isinstance(e, str): r += ['G.sort(%s)' % self.expr(t, d - 1), 'G.sort(%s, %s)' % (self.expr(t, d - 1), self.cmp(e)), '%s.walk()' % self.par(self.expr(('Tree', e), d - 1)), 'new Stack2<%s>().push(%s).push(%s).items()' % (e, value(e), value(e))]
                return pick(r)
            if t[0] == 'Box': return pick(['%s.map(%s)' % (self.par(self.expr(('Box', u), d - 1)), self.lam(u, t[1])), 'new Box<>(%s)' % self.expr(t[1], d - 1), 'Box.of(%s)' % self.expr(t[1], d - 1), '%s.flat(%s -> new Box<>(%s))' % (self.par(self.expr(('Box', u), d - 1)), 'q', fn('q', u, t[1])), 'new Box<%s>(%s) { %s get() { return super.get(); } }' % (text(t[1]), self.expr(t[1], d - 1), text(t[1]))])
            if t[0] == 'Pair': return pick(['new Pair<>(%s, %s)' % (self.expr(t[1], d - 1), self.expr(t[2], d - 1)), '%s.swap()' % self.par(self.expr(('Pair', t[2], t[1]), d - 1)), 'Pair.of(%s, %s)' % (self.expr(t[1], d - 1), value(t[2])), '%s.second(%s)' % (self.par(self.expr(('Pair', t[1], u), d - 1)), value(t[2]))])
            if t[0] == 'Opt': return pick(['Opt.of(%s)' % self.expr(t[1], d - 1), '%s.map(%s)' % (self.par(self.expr(('Opt', u), d - 1)), self.lam(u, t[1])), 'G.LOG.isEmpty() ? Opt.none() : Opt.of(%s)' % value(t[1]), '%s.or(() -> Opt.of(%s))' % (self.par(self.expr(t, d - 1)), value(t[1]))])
            if t[0] == 'Tree': return '%s.add(%s)' % (self.par(value(t)), self.expr(t[1], d - 1))
        r = ['G.id(%s)' % self.expr(t, d - 1), 'G.first(%s, %s)' % (self.expr(('List', t), d - 1), value(t)), '%s.get()' % self.par(self.expr(('Box', t), d - 1)), '%s.a()' % self.par(self.expr(('Pair', t, w), d - 1)), '%s.b()' % self.par(self.expr(('Pair', w, t), d - 1)), '%s.orElse(%s)' % (self.par(self.expr(('Opt', t), d - 1)), value(t)),
             'G.max(%s)' % self.expr(('List', t), d - 1), 'G.max(%s, %s)' % (self.expr(t, d - 1), value(t)), 'G.fold(%s, %s, (a, b) -> %s)' % (self.expr(('List', u), d - 1), value(t), pick(['a', fn('b', u, t)])), 'G.apply(%s, %s)' % (self.lam(u, t), self.expr(u, d - 1)), '%s.min()' % self.par(self.expr(('Tree', t), d - 1)), 'new Stack2<>(List.of(%s, %s)).peek()' % (value(t), value(t)), 'new Stack2<%s>().push(%s).pop()' % (t, self.expr(t, d - 1)),
             'G.<%s, %s>curry(%s).apply(%s).apply(%s)' % (u, t, '(a, b) -> ' + fn('a', u, t), value(u), value(u)), 'G.pick(true, %s, %s)' % (self.expr(t, d - 1), value(t)), 'G.with(%s, %s -> %s)' % (self.expr(u, d - 1), 'q', fn('q', u, t)), 'new Holder<%s>(%s).in().out()' % (t, self.expr(t, d - 1)), 'G.array(%s, %s)[0]' % (value(t), value(t)), 'Collections.max(%s)' % self.expr(('List', t), d - 1), '%s.stream().map(%s).reduce((a, b) -> b).get()' % (self.par(self.expr(('List', u), d - 1)), self.lam(u, t))]
        if t == 'String': r += ['G.show(%s)' % self.expr(self.ty(), d - 1), '%s.toString()' % self.par(self.expr(self.ty(), d - 1)), 'new Upper().apply(%s)' % value('String'), 'G.all(%s)' % self.expr(('List', u), d - 1), 'new Namer<%s>("n").visit(%s)' % (u, self.expr(u, d - 1)), 'G.join(%s, %s)' % (self.expr(('List', u), d - 1), self.lam(u, 'String')), 'G.name(%s)' % value(u)]
        if t == 'Integer': r += ['G.count(%s)' % self.expr(('List', self.ty(0)), d - 1), 'new ByLength().compare(%s, %s)' % (value('String'), value('String')), 'new Len().apply(%s)' % self.expr('String', d - 1), 'Integer.signum(%s.compareTo(%s))' % (self.par(self.expr(u, d - 1)), value(u)), '%s.hashCode() & 255' % self.par(self.expr(('Pair', 'Integer', 'String'), d - 1))]
        if t == 'Double': r += ['G.sum(%s)' % self.expr(('List', pick(NUM)), d - 1), 'G.total(%s, %s)' % (value('Integer'), value('Double'))]
        return pick(r)
    def par(self, e): return e if e.endswith(')') and not e.startswith('(') and ' ? ' not in e and ' -> ' not in e.split('(')[0] and '} ' not in e else '(%s)' % e
REFS = {('String', 'Integer'): ['String::length'], ('Amount', 'Integer'): ['Amount::cents'], ('Integer', 'String'): ['String::valueOf', 'Integer::toHexString'], ('String', 'String'): ['String::trim', 'Function.identity()'], ('Integer', 'Integer'): ['Math::abs', 'UnaryOperator.identity()'], ('Amount', 'String'): ['Amount::unit', 'Object::toString'], ('Double', 'String'): ['Object::toString'], ('Integer', 'Double'): ['Integer::doubleValue']}
SHARED = '''    record Amount(int cents, String unit) implements Comparable<Amount> { public int compareTo(Amount o) { return Integer.compare(cents, o.cents); } }
    static class Box<T> { protected T v; Box(T v) { this.v = v; } static <A> Box<A> of(A a) { return new Box<>(a); } T get() { return v; } <R> Box<R> map(Function<? super T, ? extends R> f) { return new Box<>(f.apply(get())); } <R> Box<R> flat(Function<? super T, Box<R>> f) { return f.apply(v); } List<T> toList() { return new ArrayList<>(List.of(v)); } @Override public String toString() { return "Box(" + v + ")"; } @Override public boolean equals(Object o) { return o instanceof Box<?> b && v.equals(b.v); } @Override public int hashCode() { return v.hashCode(); } }
    record Pair<A, B>(A a, B b) { static <X, Y> Pair<X, Y> of(X x, Y y) { return new Pair<>(x, y); } Pair<B, A> swap() { return new Pair<>(b, a); } <C> Pair<A, C> second(C c) { return new Pair<>(a, c); } }
    sealed interface Opt<T> { record Some<T>(T v) implements Opt<T> {} record None<T>() implements Opt<T> {} static <T> Opt<T> of(T t) { return new Some<>(t); } static <T> Opt<T> none() { return new None<>(); }
        default <R> Opt<R> map(Function<? super T, ? extends R> f) { return switch (this) { case Some<T>(var v) -> new Some<>(f.apply(v)); case None<T> n -> none(); }; } default T orElse(T o) { return this instanceof Some<T>(T v) ? v : o; } default Opt<T> or(Supplier<? extends Opt<? extends T>> s) { if (this instanceof Some<T>) return this; Opt<? extends T> o = s.get(); return o.map(x -> (T) x); } }
    record Tree<T extends Comparable<? super T>>(Tree<T> l, T v, Tree<T> r) { static <T extends Comparable<? super T>> Tree<T> leaf(T t) { return new Tree<>(null, t, null); } Tree<T> add(T x) { int c = x.compareTo(v); return c < 0 ? new Tree<>(l == null ? leaf(x) : l.add(x), v, r) : new Tree<>(l, v, r == null ? leaf(x) : r.add(x)); } T min() { return l == null ? v : l.min(); } List<T> walk() { List<T> o = new ArrayList<>(); each(o::add); return o; } void each(Consumer<? super T> c) { if (l != null) l.each(c); c.accept(v); if (r != null) r.each(c); } }
    static class Stack2<E> implements Iterable<E> { private E[] a; private int n; @SuppressWarnings("unchecked") Stack2() { a = (E[]) new Object[1]; } Stack2(Collection<? extends E> c) { this(); for (E e : c) push(e); } Stack2<E> push(E e) { if (n == a.length) a = Arrays.copyOf(a, n * 2); a[n++] = e; return this; } E pop() { return a[--n]; } E peek() { return a[n - 1]; } List<E> items() { List<E> l = new ArrayList<>(); for (E e : this) l.add(e); return l; } public Iterator<E> iterator() { return new Iterator<>() { int i = n; public boolean hasNext() { return i > 0; } public E next() { return a[--i]; } }; } }
    static class Holder<T> { final T held; Holder(T h) { held = h; } class In { T out() { return held; } } In in() { return new In(); } }
    interface Shape2<T, R> { R apply(T t); default <S> Shape2<T, S> then(Shape2<? super R, ? extends S> g) { return t -> g.apply(apply(t)); } }
    static class Upper implements Shape2<String, String> { public String apply(String s) { return s.toUpperCase(); } }
    static class Len implements Function<String, Integer> { public Integer apply(String s) { return s.length(); } }
    static class ByLength implements Comparator<String> { public int compare(String a, String b) { return a.length() - b.length(); } }
    static abstract class Visitor<T, R> { abstract R visit(T t); R twice(T t) { visit(t); return visit(t); } }
    static class Namer<T> extends Visitor<T, String> { final String p; int seen; Namer(String p) { this.p = p; } @Override String visit(T t) { return p + ++seen + ":" + t; } }
    static class G { static final List<String> LOG = new ArrayList<>(); static <T> T id(T t) { return t; } static <T> String str(T t) { return "<" + t + ">"; } static <A, B> List<B> map(List<? extends A> l, Function<? super A, ? extends B> f) { List<B> r = new ArrayList<>(); for (A a : l) r.add(f.apply(a)); return r; }
        static <T> List<T> repeat(T t, int n) { List<T> l = new LinkedList<>(); for (int i = 0; i < n; i++) l.add(t); return l; } static <T> List<T> concat(List<? extends T> a, List<? extends T> b) { List<T> r = new ArrayList<>(a); r.addAll(b); return r; } @SafeVarargs static <T> List<T> pack(T... ts) { return new ArrayList<>(Arrays.asList(ts)); } static <T> List<T> rev(List<T> l) { List<T> r = new ArrayList<>(l); Collections.reverse(r); return r; }
        static <T> List<T> keep(List<T> l, Predicate<? super T> p) { List<T> r = new ArrayList<>(); for (T t : l) if (p.test(t)) r.add(t); return r; } static <T, C extends Collection<? super T>> C fill(C c, T t) { c.add(t); return c; } static <T extends Comparable<? super T>> List<T> sort(List<T> l) { List<T> r = new ArrayList<>(l); Collections.sort(r); return r; } static <T> List<T> sort(List<T> l, Comparator<? super T> c) { List<T> r = new ArrayList<>(l); r.sort(c); return r; }
        static <T> T first(List<? extends T> l, T other) { return l.isEmpty() ? other : l.get(0); } static <T extends Comparable<? super T>> T max(List<? extends T> l) { T m = null; for (T t : l) if (m == null || t.compareTo(m) > 0) m = t; return m; } static <T extends Comparable<T>> T max(T a, T b) { return a.compareTo(b) >= 0 ? a : b; } static <A, R> R fold(List<A> l, R z, BiFunction<? super R, ? super A, ? extends R> f) { R r = z; for (A a : l) r = f.apply(r, a); return r; }
        static <A, R> R apply(Function<A, R> f, A a) { return f.apply(a); } static <A, R> Function<A, Function<A, R>> curry(BiFunction<A, A, R> f) { return a -> b -> f.apply(a, b); } static <T> T pick(boolean b, T x, T y) { return b ? x : y; } static <A, R> R with(A a, Function<? super A, ? extends R> f) { return f.apply(a); } @SafeVarargs static <T> T[] array(T... ts) { return ts; }
        static <T> Comparator<T> byText() { return (a, b) -> a.toString().compareTo(b.toString()); } static <T, K extends Comparable<? super K>> Comparator<T> by(Function<? super T, ? extends K> k) { return (a, b) -> k.apply(a).compareTo(k.apply(b)); } static String show(Object o) { return "o" + o; } static String show(List<?> l) { return "l" + l.size(); } static <N extends Number> String show(N n) { return "n" + n.intValue(); } static String show(String s) { return "s" + s; } static String show(char c) { return "c" + c; }
        static String all(Iterable<?> i) { StringBuilder b = new StringBuilder(); for (Object o : i) b.append(o).append(';'); return b.toString(); } static <T> String join(List<T> l, Function<? super T, String> f) { StringJoiner j = new StringJoiner("+"); for (T t : l) j.add(f.apply(t)); return j.toString(); } static <T> String name(T t) { return t.getClass().getSimpleName(); } static int count(Collection<?> c) { return c.size(); } static double sum(List<? extends Number> l) { double d = 0; for (Number n : l) d += n.doubleValue(); return d; } static <N extends Number> double total(N a, Number b) { return a.doubleValue() + b.doubleValue(); }
        static void run(int n, Supplier<String> t) { String r; try { r = t.get(); } catch (RuntimeException e) { r = e.getClass().getName() + (e instanceof NullPointerException || e instanceof ClassCastException ? "" : " " + e.getMessage()); } System.out.println("t" + n + " " + r); } }'''
def program(n, tests):
    e = E(); name = 'Gn%d' % n
    o = ['import java.util.*;', 'import java.util.function.*;', 'import java.util.stream.*;', 'public class %s {' % name, SHARED]
    for i in range(tests):
        t = e.ty(); x = e.expr(t, pick([1, 2, 2, 3, 3]))
        form = R.randrange(4)
        body = '%s r = %s;\n        return "" + r;' % (text(t), x) if form < 2 else 'var r = %s;\n        return "" + r;' % x if form == 2 else 'return String.valueOf(%s);' % x
        o += ['    //<<%d' % i, '    static String t%d() {' % i, '        ' + body, '    }', '    //>>%d' % i]
    o += ['    public static void main(String[] args) {'] + ['        G.run(%d, %s::t%d); //==%d' % (i, name, i, i) for i in range(tests)] + ['    }', '}']
    return name, '\n'.join(o)
if __name__ == '__main__':
    seed, programs, tests, out = int(sys.argv[1]), int(sys.argv[2]), int(sys.argv[3]), sys.argv[4]
    R.seed(seed)
    with open(out, 'w') as f:
        for n in range(programs):
            name, src = program(n, tests)
            f.write('//// %s\n%s\n' % (name, src))
