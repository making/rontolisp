# gather.py SEED PROGRAMS TESTS OUT: collectors and gatherers of a program's own -- Collector.of, Gatherer.of and ofSequential, classes that implement the
# two, generic methods giving them, each composed with the library's -- with as few types written as javac takes; for Four.java (-Dtidy=true)
import functions as F
from functions import *
T = ['Integer', 'String', 'Long', 'Amount', 'Character', 'Double']
RES = ['Integer', 'String', 'Long', 'Double', 'List<Integer>', 'List<String>', 'Amount', 'Boolean']
def sync(): F.R.setstate(R.getstate())
class C(E):
    def key(self, t): return self.lam(t, pick(['Integer', 'String', 'Boolean', 'Long']))
    def bi(self, a, b, to):
        """a lambda of two onto `to`"""
        x, y = self.v('p'), self.v('q')
        return '(%s, %s) -> %s' % (x, y, fn(x, a, to) if chance(0.5) else fn(y, b, to))
    def coll(self, t, r, d):
        """a Collector<? super t, ?, r>"""
        u, w = pick(T), pick(T); c = R.randrange(20); x = self.v()
        if d > 0:
            if c == 0: return 'Collectors.mapping(%s, %s)' % (self.lam(t, u), self.coll(u, r, d - 1))
            if c == 1: return 'Collectors.filtering(%s, %s)' % (self.lam(t, 'Boolean'), self.coll(t, r, d - 1))
            if c == 2: return 'Collectors.flatMapping(%s -> Stream.of(%s, %s), %s)' % (x, fn(x, t, u), value(u), self.coll(u, r, d - 1))
            if c == 3: return 'Collectors.teeing(%s, %s, %s)' % (self.coll(t, u, d - 1), self.coll(t, w, d - 1), self.bi(u, w, r))
            if c == 4: return 'Collectors.collectingAndThen(%s, %s)' % (self.coll(t, u, d - 1), self.lam(u, r))
            if c == 5: return 'G.named("%s", %s)' % (pick('xyz'), self.coll(t, r, d - 1))
            if c == 6: return 'G.where(%s, %s)' % (self.lam(t, 'Boolean'), self.coll(t, r, d - 1))
            if c == 7: return 'new G.Logged<>(%s)' % self.coll(t, r, d - 1)
            if c == 8: return 'Collectors.collectingAndThen(Collectors.groupingBy(%s, TreeMap::new, %s), m -> m.firstEntry().getValue())' % (self.key(t), self.coll(t, r, d - 1))
            if c == 9: return 'G.onto(%s, %s)' % (self.coll(t, u, d - 1), self.lam(u, r))
        c = R.randrange(4)
        if r == 'Integer': return ['Collector.of(() -> new int[1], (a, %s) -> a[0] += %s, (a, b) -> { a[0] += b[0]; return a; }, a -> a[0])' % (x, fn(x, t, r)), 'Collectors.summingInt(%s)' % self.lam(t, r), 'G.size()', 'Collectors.reducing(0, %s, %s)' % (self.lam(t, r), pick(['Integer::sum', '(a, b) -> a * 3 + b', 'Math::max']))][c]
        if r == 'Long': return ['Collectors.counting()', 'Collector.of(() -> new long[] {%s}, (a, %s) -> { a[0] = a[0] * 7 + %s; }, (a, b) -> a, a -> a[0])' % (value('Integer'), x, fn(x, t, 'Integer')), 'Collectors.summingLong(%s)' % self.lam(t, 'Integer'), 'Collector.of(LongAdder::new, (a, %s) -> a.add(%s), (a, b) -> { a.add(b.sum()); return a; }, LongAdder::sum)' % (x, fn(x, t, 'Integer'))][c]
        if r == 'Double': return ['Collectors.averagingInt(%s)' % self.lam(t, 'Integer'), 'Collector.of(() -> new double[2], (a, %s) -> { a[0] += %s; a[1]++; }, (a, b) -> a, a -> a[1] == 0 ? 0 : a[0] / a[1])' % (x, fn(x, t, 'Double')), 'Collector.of(DoubleSummaryStatistics::new, (s, %s) -> s.accept(%s), (a, b) -> { a.combine(b); return a; }, %s)' % (x, fn(x, t, 'Double'), pick(['DoubleSummaryStatistics::getMax', 's -> s.getSum()'])), 'Collectors.reducing(0.0, %s, Double::sum)' % self.lam(t, 'Double')][c]
        if r == 'String': return ['Collector.of(StringBuilder::new, %s, StringBuilder::append, StringBuilder::toString)' % pick(['StringBuilder::append', '(b, %s) -> b.append(%s)' % (x, fn(x, t, 'String')), '(StringBuilder b, %s %s) -> b.append(%s)' % (t, x, x)]), 'Collector.of(() -> new StringJoiner("%s"), (j, %s) -> j.add(%s), StringJoiner::merge, %s)' % (pick('|;/'), x, fn(x, t, 'String'), pick(['StringJoiner::toString', 'j -> "<" + j + ">"', 'Object::toString'])), 'Collectors.mapping(%s, Collectors.joining(",", "[", "]"))' % self.lam(t, 'String'), 'G.longest(%s)' % self.lam(t, 'String')][c]
        if r == 'Boolean': return ['Collector.of(() -> new boolean[] {%s}, (a, %s) -> a[0] ^= %s, (a, b) -> a, a -> a[0])' % (value('Boolean'), x, fn(x, t, 'Boolean')), 'Collectors.reducing(true, %s, (a, b) -> a && b)' % self.lam(t, 'Boolean'), 'Collectors.collectingAndThen(Collectors.toList(), List::isEmpty)', 'Collectors.collectingAndThen(Collectors.counting(), n -> n > 2)'][c]
        if r.startswith('List'):
            e = r[5:-1]
            if e == t and chance(0.4): return pick(['Collectors.toList()', 'G.reversed()', 'G.every(%s)' % pick('123'), 'Collectors.toCollection(LinkedList::new)', 'G.sorted(%s)' % self.cmp(t), 'Collector.of(ArrayList::new, List::add, (a, b) -> { a.addAll(b); return a; })', 'Collector.of(ArrayDeque::new, ArrayDeque::addFirst, (a, b) -> a, List::copyOf)', 'G.tail()'])
            return ['Collector.of(ArrayList::new, (l, %s) -> l.add(%s), (a, b) -> { a.addAll(b); return a; }%s)' % (x, fn(x, t, e), pick(['', '', ', Collector.Characteristics.UNORDERED', ', List::copyOf'])), 'Collectors.mapping(%s, %s)' % (self.lam(t, e), pick(['Collectors.toList()', 'G.reversed()', 'G.tail()'])), 'G.map(%s)' % self.lam(t, e), 'Collector.<%s, List<%s>>of(LinkedList::new, (l, %s) -> l.addFirst(%s), (a, b) -> a)' % (t, e, x, fn(x, t, e)) if chance(0.3) else 'Collector.of(() -> new TreeSet<%s>(%s), (s, %s) -> s.add(%s), (a, b) -> a, ArrayList::new)' % (e, pick(['', 'Comparator.reverseOrder()']), x, fn(x, t, e))][c]
        return pick(['Collectors.reducing(%s, %s, (a, b) -> %s)' % (value(r), self.lam(t, r), pick('ab')), 'Collectors.collectingAndThen(Collectors.mapping(%s, Collectors.toList()), l -> l.get(%s))' % (self.lam(t, r), pick(['0', 'l.size() - 1'])), 'G.onto(G.size(), n -> new Amount(n, "N"))', 'G.last(%s, %s)' % (value(r), self.lam(t, r))])
    def gath(self, t, r, d):
        """a Gatherer<? super t, ?, r>"""
        u = pick(T); c = R.randrange(20); x = self.v()
        if d > 0:
            if c < 4: return '%s.andThen(%s)' % (self.gt(t, u, d - 1), self.gath(u, r, d - 1))
            if c == 4: return 'G.then(%s, %s)' % (self.gt(t, u, d - 1), self.gath(u, r, d - 1))
            if c == 5: return 'new G.Traced<>(%s)' % self.gath(t, r, d - 1)
        if r == t and c < 13: return pick(['G.distinctBy(%s)' % self.key(t), 'G.until(%s)' % self.lam(t, 'Boolean'), 'G.dedupe()', 'Gatherer.ofSequential(() -> new int[1], (s, %s, d) -> s[0]++ %% 2 == %s ? d.push(%s) : true)' % (x, pick('01'), x), 'Gatherer.of((_, %s, d) -> d.push(%s) && d.push(%s))' % (x, x, x), 'new G.Limit<%s>(%s)' % (pick([t, '']), pick('0123')), 'Gatherer.ofSequential((_, %s, d) -> { if (%s) return d.push(%s); return true; })' % (x, fn(x, t, 'Boolean'), x), 'G.sort(%s)' % self.cmp(t), 'Gatherer.ofSequential(() -> new ArrayDeque<%s>(), (s, %s, d) -> { s.push(%s); return s.size() < %s; }, (s, d) -> s.forEach(d::push))' % (t, x, x, pick('259')), 'G.last(%s)' % pick('12'), 'Gatherer.ofSequential(G.Run::new, Gatherer.Integrator.ofGreedy((s, %s, d) -> s.seen++ > 1 || d.push(%s)))' % (x, x), 'Gatherer.ofSequential(ArrayList<%s>::new, Gatherer.Integrator.ofGreedy((l, %s, d) -> l.add(%s)), (l, d) -> l.reversed().forEach(d::push))' % (t, x, x)])
        if r == 'List<%s>' % t and c < 15: return pick(['Gatherers.windowFixed(%s)' % pick('123'), 'Gatherers.windowSliding(%s)' % pick('123'), 'G.chunkWhile(%s)' % self.bi(t, t, 'Boolean'), 'G.chunks(%s)' % pick('12')])
        if r == 'String' and c < 11: return pick(['G.indexed()', 'Gatherers.fold(() -> "", (a, %s) -> a + %s)' % (x, fn(x, t, 'String')), 'Gatherers.scan(() -> "z", (a, %s) -> a + %s)' % (x, fn(x, t, 'Integer')), 'Gatherer.ofSequential(StringBuilder::new, (b, %s, d) -> { b.append(%s); return b.length() < 9 || d.push(b.toString()); }, (b, d) -> d.push("end" + b))' % (x, x)])
        return pick(['Gatherer.of((_, %s, d) -> d.push(%s))' % (x, fn(x, t, r)), 'Gatherer.<%s, %s>ofSequential((_, %s, d) -> d.push(%s))' % (t, r, x, fn(x, t, r)), 'Gatherer.of(Gatherer.Integrator.ofGreedy((_, %s, d) -> d.push(%s)))' % (x, fn(x, t, r)), 'G.mapping(%s)' % self.lam(t, r), 'Gatherers.scan(() -> %s, (a, %s) -> %s)' % (value(r), x, fn(x, t, r)), 'Gatherers.fold(() -> %s, (a, %s) -> %s)' % (value(r), x, fn(x, t, r) if chance(0.7) else 'a'),
                     'Gatherers.mapConcurrent(%s, %s -> %s)' % (pick('12'), x, fn(x, t, r)), 'Gatherer.<%s, int[], %s>ofSequential(() -> new int[1], (s, %s, d) -> { s[0]++; return %s || d.push(%s); }, (s, d) -> { if (s[0] > 1) d.push(%s); })' % (t, r, x, fn(x, t, 'Boolean'), fn(x, t, r), value(r)), 'G.flat(%s -> List.of(%s, %s))' % (x, fn(x, t, r), value(r)), 'G.pair(%s)' % self.bi(t, t, r)])
    def gt(self, t, r, d):
        """a gatherer whose types its own text says: what .andThen is called on"""
        g = self.gath(t, r, d)
        return g if chance(0.25) else 'G.<%s, %s>typed(%s)' % (t, r, g)
    def source(self, t):
        vs = [value(t) for _ in range(pick([0, 1, 3, 4, 5, 6]))]
        if not vs: return 'Stream.<%s>empty()' % t
        return pick(['Stream.of(%s)', 'List.of(%s).stream()', 'Arrays.asList(%s).stream()', 'Stream.of(%s).peek(G::log)', 'Stream.of(%s).limit(4)', 'new ArrayList<>(List.of(%s)).stream()']) % ', '.join(vs)
    def test(self):
        t, r, u = pick(T), pick(RES), pick(T); c = R.randrange(20); s = self.source(t); d = pick([1, 1, 2, 2])
        if c < 6: return pick(['return "" + %s.collect(%s);', 'var r = %s.collect(%s);\n        return "" + r;', r + ' r = %s.collect(%s);\n        return "" + r;']) % (s, self.coll(t, r, d))
        if c == 6: return 'Collector<%s, ?, %s> c = %s;\n        return "" + %s.collect(c) + %s.collect(c);' % (t, r, self.coll(t, r, d), s, self.source(t))
        if c == 7: return 'return %s.collect(Collectors.groupingBy(%s, TreeMap::new, %s)).toString();' % (s, self.key(t), self.coll(t, r, d))
        if c == 8: return 'return %s.collect(Collectors.partitioningBy(%s, %s)).toString();' % (s, self.lam(t, 'Boolean'), self.coll(t, r, d))
        if c == 9: return 'var c = G.<%s, %s>held(%s);\n        var a = c.supplier().get();\n        c.accumulator().accept(a, %s);\n        return "" + c.finisher().apply(a) + c.characteristics().size();' % (t, r, self.coll(t, r, d), value(t))
        if c < 15: return '%sreturn "" + %s.gather(%s)%s;' % ('', s, self.gath(t, r, d), pick(['.toList()', '.toList()', '.map(x -> %s).toList()' % fn('x', r, u), '.limit(2).toList()', '.findFirst()', '.collect(%s)' % self.coll(r, u, 1), '.count()', '.skip(1).map(String::valueOf).collect(Collectors.joining("&"))', '.gather(%s).toList()' % self.gath(r, u, 0), '.anyMatch(%s)' % self.lam(r, 'Boolean')]))
        if c == 15: return 'Gatherer<%s, ?, %s> g = %s;\n        return %s.gather(g).toList() + "" + %s.gather(g).toList();' % (t, r, self.gath(t, r, d), s, self.source(t))
        if c == 16: return 'var l = %s.gather(%s).toList();\n        return l.size() + "" + l;' % (s, self.gath(t, r, d))
        if c == 17: return 'List<%s> l = new ArrayList<>();\n        %s.gather(%s).forEach(%s);\n        return "" + l;' % (r, s, self.gath(t, r, d), pick(['l::add', 'y -> { G.log("got"); l.add(y); }']))
        if c == 18: return 'return IntStream.range(0, %s).boxed().gather(%s).mapToInt(%s).sum() + "";' % (pick('0358'), self.gath('Integer', r, d), self.lam(r, 'Integer'))
        return 'return %s.collect(Collectors.toMap(%s, %s, (a, b) -> %s, LinkedHashMap::new)).entrySet().stream().gather(%s).toList().toString();' % (s, self.key(t), self.lam(t, u), pick('ab'), pick(['Gatherers.windowFixed(2)', 'Gatherer.of((_, e, d) -> d.push(e.getKey() + "=" + e.getValue()))', 'Gatherers.scan(() -> 0, (a, e) -> a + 1)', 'G.indexed()']))
SHARED = F.SHARED.replace('static void log(Object o)', 'static synchronized void log(Object o)').replace('''        static String show(Object o) {''', '''        static <T> Collector<T, ?, Integer> size() { return Collector.of(() -> new int[1], (a, t) -> a[0]++, (a, b) -> { a[0] += b[0]; return a; }, a -> a[0]); }
        static <T> Collector<T, ?, List<T>> reversed() { return Collector.of(LinkedList<T>::new, LinkedList::addFirst, (a, b) -> { b.addAll(a); return b; }, l -> l); }
        static <T> Collector<T, ?, List<T>> every(int n) { class At { int i; final List<T> l = new ArrayList<>(); } return Collector.of(At::new, (a, t) -> { if (a.i++ % n == 0) a.l.add(t); }, (a, b) -> a, a -> a.l); }
        static <T> Collector<T, ?, List<T>> sorted(Comparator<? super T> c) { return Collectors.collectingAndThen(Collectors.toList(), l -> { l.sort(c); return l; }); }
        static <T> Collector<T, ?, List<T>> tail() { return Collectors.collectingAndThen(Collectors.toList(), l -> l.isEmpty() ? l : l.subList(1, l.size())); }
        static <T, R> Collector<T, ?, List<R>> map(Function<? super T, ? extends R> f) { return Collector.of(ArrayList::new, (l, t) -> l.add(f.apply(t)), (a, b) -> { a.addAll(b); return a; }); }
        static <T> Collector<T, ?, String> longest(Function<? super T, String> f) { return Collectors.collectingAndThen(Collectors.maxBy(Comparator.comparingInt((T t) -> f.apply(t).length())), o -> o.map(f).orElse("none")); }
        static <T, R> Collector<T, ?, R> last(R z, Function<? super T, ? extends R> f) { return Collectors.reducing(z, f, (a, b) -> b); }
        static <T, A, R> Collector<T, A, R> named(String n, Collector<T, A, R> c) { return Collector.of(c.supplier(), c.accumulator(), c.combiner(), c.finisher().andThen(r -> { log(n); return r; }), c.characteristics().stream().filter(x -> x != Collector.Characteristics.IDENTITY_FINISH).toArray(Collector.Characteristics[]::new)); }
        static <T, A, R> Collector<T, ?, R> where(Predicate<? super T> p, Collector<? super T, A, R> c) { BiConsumer<A, ? super T> add = c.accumulator(); return Collector.of(c.supplier(), (a, t) -> { if (p.test(t)) add.accept(a, t); }, c.combiner(), c.finisher()); }
        static <T, A, R, S> Collector<T, A, S> onto(Collector<T, A, R> c, Function<? super R, ? extends S> f) { return Collectors.collectingAndThen(c, f::apply); }
        static <T, R> Collector<T, Object, R> held(Collector<? super T, ?, ? extends R> c) { @SuppressWarnings("unchecked") var d = (Collector<T, Object, R>) c; return d; }
        record Logged<T, A, R>(Collector<T, A, R> c) implements Collector<T, A, R> {
            public Supplier<A> supplier() { log("new"); return c.supplier(); }
            public BiConsumer<A, T> accumulator() { return (a, t) -> { log("+" + t); c.accumulator().accept(a, t); }; }
            public BinaryOperator<A> combiner() { return c.combiner(); }
            public Function<A, R> finisher() { return c.finisher(); }
            public Set<Characteristics> characteristics() { return c.characteristics(); }
        }
        static class Run { int seen; }
        static <T, K> Gatherer<T, ?, T> distinctBy(Function<? super T, ? extends K> f) { return Gatherer.ofSequential(HashSet<K>::new, (s, t, d) -> !s.add(f.apply(t)) || d.push(t)); }
        static <T> Gatherer<T, ?, T> until(Predicate<? super T> p) { return Gatherer.ofSequential((_, t, d) -> d.push(t) && !p.test(t)); }
        static <T> Gatherer<T, ?, T> dedupe() { class Last { T t; boolean any; } return Gatherer.ofSequential(Last::new, (l, t, d) -> { if (l.any && Objects.equals(l.t, t)) return true; l.t = t; l.any = true; return d.push(t); }); }
        static <T> Gatherer<T, ?, T> sort(Comparator<? super T> c) { return Gatherer.ofSequential(ArrayList<T>::new, Gatherer.Integrator.ofGreedy((l, t, d) -> l.add(t)), (l, d) -> { l.sort(c); l.forEach(d::push); }); }
        static <T> Gatherer<T, ?, T> last(int n) { return Gatherer.ofSequential(() -> new ArrayDeque<T>(), (q, t, d) -> { if (q.size() == n) q.removeFirst(); q.addLast(t); return true; }, (q, d) -> { for (T t : q) d.push(t); }); }
        static <T> Gatherer<T, ?, List<T>> chunkWhile(BiPredicate<? super T, ? super T> p) { return Gatherer.ofSequential(() -> new ArrayList<T>(), (l, t, d) -> { boolean more = true; if (!l.isEmpty() && !p.test(l.getLast(), t)) { more = d.push(List.copyOf(l)); l.clear(); } l.add(t); return more; }, (l, d) -> { if (!l.isEmpty()) d.push(List.copyOf(l)); }); }
        static <T> Gatherer<T, ?, List<T>> chunks(int n) { return Gatherers.windowFixed(n); }
        static <T> Gatherer<T, ?, String> indexed() { return Gatherer.ofSequential(() -> new AtomicInteger(), (i, t, d) -> d.push(i.getAndIncrement() + ":" + t)); }
        static <T, R> Gatherer<T, ?, R> mapping(Function<? super T, ? extends R> f) { return Gatherer.of((_, t, d) -> d.push(f.apply(t))); }
        static <T, R> Gatherer<T, ?, R> flat(Function<? super T, ? extends Iterable<? extends R>> f) { return Gatherer.of((_, t, d) -> { for (R r : f.apply(t)) if (!d.push(r)) return false; return true; }); }
        static <T, R> Gatherer<T, ?, R> pair(BiFunction<? super T, ? super T, ? extends R> f) { class S { T p; } return Gatherer.<T, S, R>ofSequential(S::new, (s, t, d) -> { T p = s.p; s.p = t; return p == null || d.push(f.apply(p, t)); }); }
        static <T, U, R> Gatherer<T, ?, R> then(Gatherer<T, ?, U> a, Gatherer<U, ?, R> b) { return a.andThen(b); }
        static <T, R> Gatherer<T, ?, R> typed(Gatherer<T, ?, R> g) { return g; }
        static class Limit<T> implements Gatherer<T, int[], T> {
            final int n; Limit(int n) { this.n = n; }
            @Override public Supplier<int[]> initializer() { return () -> new int[] {n}; }
            @Override public Integrator<int[], T, T> integrator() { return (s, t, d) -> s[0]-- > 0 && d.push(t); }
            @Override public BiConsumer<int[], Downstream<? super T>> finisher() { return (s, d) -> log("left" + s[0]); }
        }
        record Traced<T, A, R>(Gatherer<T, A, R> g) implements Gatherer<T, A, R> {
            public Supplier<A> initializer() { return g.initializer(); }
            public Integrator<A, T, R> integrator() { var i = g.integrator(); return (a, t, d) -> { log(">" + t); return i.integrate(a, t, d); }; }
            public BiConsumer<A, Downstream<? super R>> finisher() { return (a, d) -> { log("done"); g.finisher().accept(a, d); }; }
        }
        static String show(Object o) {''')
def program(n, tests):
    e = C(); name = 'Ga%d' % n
    o = ['import java.util.*;', 'import java.util.concurrent.*;', 'import java.util.concurrent.atomic.*;', 'import java.util.function.*;', 'import java.util.stream.*;', 'public class %s {' % name, SHARED]
    for i in range(tests): o += ['    //<<%d' % i, '    static String t%d() throws Exception {' % i, '        ' + e.test(), '    }', '    //>>%d' % i]
    o += ['    public static void main(String[] args) {'] + ['        G.run(%d, %s::t%d); //==%d' % (i, name, i, i) for i in range(tests)] + ['    }', '}']
    return name, '\n'.join(o)
if __name__ == '__main__':
    seed, programs, tests, out = int(sys.argv[1]), int(sys.argv[2]), int(sys.argv[3]), sys.argv[4]
    R.seed(seed)
    with open(out, 'w') as f:
        for n in range(programs):
            name, src = program(n, tests)
            f.write('//// %s\n%s\n' % (name, src))
