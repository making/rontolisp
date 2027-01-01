# results.py SEED PROGRAMS TESTS OUT: the generic types programs write for themselves -- a sealed Result, a lazy sequence, a tree, a parser, a lens, a store, a pipeline, a
# validator, a bus of events by class, a cache -- with CompletableFuture's chains and streams of map entries, chained with as few types written as
# javac takes; on functions.py's expressions; for Four.java (-Dtidy=true)
import random, sys
import functions as F
R = random.Random(0)
def pick(a): return R.choice(a)
def chance(p): return R.random() < p
value, fn, T = F.value, F.fn, F.T
class E(F.E):
    def res(self, t, d):
        """a Result<t, String>"""
        u = pick(T); x = self.v()
        if d <= 0: return pick(['Result.<%s, String>ok(%s)' % (t, value(t)), 'Result.of(() -> %s)' % value(t), 'Result.<%s, String>err("e")' % t, 'Result.of(() -> G.<String, %s>boom("b"))' % t])
        c = R.randrange(12)
        if c < 3: return '%s.map(%s)' % (self.res(u, d - 1), self.f(u, t, 0))
        if c < 6: return '%s.flatMap(%s -> %s)' % (self.res(u, d - 1), x, pick(['Result.ok(%s)' % fn(x, u, t), '%s ? Result.ok(%s) : Result.err("no" + %s)' % (fn(x, u, 'Boolean'), fn(x, u, t), x), '{ if (%s) return Result.ok(%s); return Result.err("neg"); }' % (fn(x, u, 'Boolean'), fn(x, u, t)), self.res(t, 0)]))
        if c == 6: return '%s.filter(%s, () -> "filtered")' % (self.res(t, d - 1), self.lam(t, 'Boolean'))
        if c == 7: return '%s.recover(e -> %s)' % (self.res(t, d - 1), value(t))
        if c == 8: return '%s.zip(%s, (a, b) -> %s)' % (self.res(u, d - 1), self.res(t, 0), pick(['b', fn('a', u, t)]))
        if c == 9: return '%s.mapErr(String::length).mapErr(n -> "n" + n)' % self.res(t, d - 1)
        if c == 10: return 'Result.all(List.of(%s, %s)).map(l -> %s)' % (self.res(u, 0), self.res(u, 0), fn('l.get(0)', u, t))
        return 'Result.of(() -> %s).mapErr(e -> e + "!")' % self.expr(t, d - 1)
    def seq(self, t, d):
        """a Seq<t>"""
        u = pick(T); x = self.v()
        if d <= 0: return pick(['Seq.of(%s, %s)' % (value(t), value(t)), 'Seq.from(List.of(%s))' % value(t), 'Seq.iterate(%s, %s).take(3)' % (value(t), self.lam(t, t))])
        c = R.randrange(10)
        if c < 3: return '%s.map(%s)' % (self.seq(u, d - 1), self.f(u, t, 0))
        if c < 5: return '%s.flatMap(%s -> %s)' % (self.seq(u, d - 1), x, pick(['Seq.of(%s, %s)' % (fn(x, u, t), value(t)), 'List.of(%s)' % fn(x, u, t), '%s ? Seq.of(%s) : Seq.empty()' % (fn(x, u, 'Boolean'), fn(x, u, t))]))
        if c == 5: return '%s.filter(%s)' % (self.seq(t, d - 1), self.lam(t, 'Boolean'))
        if c == 6: return '%s.zip(%s, (a, b) -> %s)' % (self.seq(u, d - 1), self.seq(t, 0), pick(['b', fn('a', u, t)]))
        if c == 7: return '%s.take(%d)' % (self.seq(t, d - 1), pick([1, 2]))
        if c == 8: return '%s.sorted(%s)' % (self.seq(t, d - 1), self.cmp(t))
        return 'Seq.from(%s.groupBy(%s).entrySet()).map(e -> %s)' % (self.seq(u, d - 1), self.lam(u, 'Integer'), fn('e.getValue().get(0)', u, t))
    def cf(self, t, d):
        """a CompletableFuture<t>"""
        u = pick(T); x = self.v()
        if d <= 0: return pick(['CompletableFuture.completedFuture(%s)' % value(t), 'CompletableFuture.supplyAsync(() -> %s)' % value(t), 'CompletableFuture.<%s>failedFuture(new IllegalStateException("f")).exceptionally(e -> %s)' % (t, value(t))])
        c = R.randrange(9)
        if c < 3: return '%s.thenApply(%s)' % (self.cf(u, d - 1), self.f(u, t, 0))
        if c == 3: return '%s.thenCompose(%s -> %s)' % (self.cf(u, d - 1), x, pick(['CompletableFuture.completedFuture(%s)' % fn(x, u, t), 'CompletableFuture.supplyAsync(() -> %s)' % fn(x, u, t)]))
        if c == 4: return '%s.thenCombine(%s, (a, b) -> %s)' % (self.cf(u, d - 1), self.cf(t, 0), pick(['b', fn('a', u, t)]))
        if c == 5: return '%s.handle((v, e) -> e == null ? %s : %s)' % (self.cf(u, d - 1), fn('v', u, t), value(t))
        if c == 6: return '%s.whenComplete((v, e) -> G.log(v))' % self.cf(t, d - 1)
        if c == 7: return '%s.thenApply(%s -> G.<Object, %s>boom(%s)).exceptionally(e -> %s)' % (self.cf(u, d - 1), x, t, x, pick([value(t), fn('e.getMessage()', 'String', t)]))
        return 'CompletableFuture.supplyAsync(() -> %s)' % self.expr(t, d - 1)
    def tree(self, t, d):
        u = pick(T)
        if d <= 0: return pick(['Tree.node(%s, Tree.leaf(%s), Tree.node(%s, Tree.leaf(%s)))' % tuple(value(t) for _ in range(4)), 'Tree.leaf(%s)' % value(t), 'Tree.build(%s, n -> List.<%s>of())' % (value(t), t)])
        return pick(['%s.map(%s)' % (self.tree(u, d - 1), self.f(u, t, 0)), '%s.with(Tree.leaf(%s))' % (self.tree(t, d - 1), value(t)), 'Tree.build(%s, n -> n.hashCode() %% 2 == 0 ? List.of() : List.of(%s)).map(%s)' % (value('Integer'), '2', self.lam('Integer', t))])
    def own(self, t, d):
        """an expression of type t through one of them"""
        u, w = pick(T), pick(T); k = pick(['Integer', 'String', 'Character', 'Long']); c = R.randrange(40); x = self.v()
        if c < 5: return self.res(t, d) + pick(['.orElse(%s)' % value(t), '.fold(v -> v, e -> %s)' % value(t), '.orElseGet(e -> { G.log(e); return %s; })' % value(t), '.recover(e -> %s).orElseThrow()' % value(t)])
        if c < 7: return '%s.fold(%s, e -> %s)' % (self.res(u, d), self.lam(u, t), pick([fn('e', 'String', t), value(t)]))
        if c < 9: return 'switch (%s) { case Result.Ok(var v) -> %s; case Result.Err(var e) -> %s; }' % (self.res(u, d), fn('v', u, t), fn('e', 'String', t))
        if c < 12: return self.seq(t, d) + pick(['.first().orElse(%s)' % value(t), '.toList().get(0)', '.fold(%s, (a, b) -> b)' % value(t), '.iterator().next()'])
        if c == 12: return '%s.fold(%s, (a, y) -> %s)' % (self.seq(u, d), value(t), pick(['a', fn('y', u, t)]))
        if c < 16: return self.cf(t, d) + pick(['.join()', '.join()', '.getNow(%s)' % value(t) if False else '.join()'])
        if c == 16: return '%s.fold(%s, (a, y) -> %s)' % (self.tree(u, d), value(t), pick(['a', fn('y', u, t)]))
        if c == 17: return '%s.map(%s).value()' % (self.tree(u, d - 1), self.f(u, t, d - 1))
        if c == 18: return 'new Store<>(%s, (s, %s a) -> %s).dispatch(%s).dispatch(%s).state()' % (value(t), u, pick(['s', fn('a', u, t)]), value(u), value(u))
        if c == 19: return 'Pipe.<%s>start().add(%s).add(%s).run(%s)' % (u, self.f(u, w, 0), self.f(w, t, d - 1), value(u))
        if c == 20: return 'Pipe.of(%s).add(%s).run(%s)' % ('(%s z) -> %s' % (u, fn('z', u, w)), self.f(w, t, d - 1), value(u))
        if c == 21: return 'new Cache<%s, %s>(%s).get(%s)' % (k, t, self.lam(k, t), value(k))
        if c == 22: return 'new Cache<>((%s z) -> %s).get(%s)' % (k, fn('z', k, t), value(k))
        if c == 23: return 'Lens.of(Amount::cents, (Amount a, Integer n) -> new Amount(n, a.unit())).modify(%s).apply(%s)%s' % (self.lam('Integer', 'Integer'), value('Amount'), {'Amount': '', 'Integer': '.cents()', 'String': '.unit()'}.get(t, '.toString()') if t in ('Amount', 'Integer', 'String') else '') if t in ('Amount', 'Integer', 'String') else self.own(t, d)
        if c == 24: return 'Lens.of(Amount::unit, (Amount a, String s) -> new Amount(a.cents(), s)).then(Lens.of(String::length, (String s, Integer n) -> s + n)).get(%s)' % value('Amount') if t == 'Integer' else self.own(t, d)
        if c == 25: return '%s.parse("12,a,b").map(%s).orElse(%s)' % (self.parser(u, 1), self.lam(u, t), value(t))
        if c == 26: return 'Stream.of(%s, %s, %s).collect(Collectors.toMap(%s, %s, (a, b) -> a, %s)).entrySet().stream().%s.map(Map.Entry::getValue).findFirst().orElse(%s)' % (value(u), value(u), value(u), self.lam(u, k), self.lam(u, t), pick(['TreeMap::new', 'LinkedHashMap::new', '() -> new TreeMap<>(Comparator.reverseOrder())']), pick(['sorted(Map.Entry.comparingByKey())', 'sorted(Map.Entry.<%s, %s>comparingByKey().reversed())' % (k, t), 'sorted(Comparator.comparing(Map.Entry::getKey, Comparator.reverseOrder()))', 'filter(e -> e.getKey() != null)', 'sorted((a, b) -> a.getKey().compareTo(b.getKey()))', 'sorted(Map.Entry.comparingByKey(Comparator.reverseOrder()))']), value(t))
        if c == 27: return 'Stream.of(%s, %s).collect(Collectors.groupingBy(%s, TreeMap::new, Collectors.counting())).entrySet().stream().max(%s).map(%s).orElseThrow()' % (value(u), value(u), self.lam(u, k), pick(['Map.Entry.comparingByValue()', 'Map.Entry.<%s, Long>comparingByValue().thenComparing(Map.Entry.comparingByKey())' % k, 'Comparator.comparing(e -> e.getValue())', 'Comparator.comparingLong(Map.Entry::getValue)', 'Map.Entry.comparingByValue(Comparator.naturalOrder())']), pick(['e -> %s' % fn('e.getKey()', k, t), 'e -> %s' % fn('e.getValue()', 'Long', t)]))
        if c == 28: return 'Stream.of(%s, %s).collect(Collectors.teeing(%s, %s, (a, b) -> %s))' % (value(u), value(u), pick(['Collectors.counting()', 'Collectors.summingInt(%s)' % self.lam(u, 'Integer')]), 'Collectors.mapping(%s, Collectors.toList())' % self.lam(u, t), 'b.get(0)')
        if c == 29: return 'Stream.of(%s, %s).collect(Collectors.partitioningBy(%s, Collectors.mapping(%s, Collectors.toList()))).values().stream().flatMap(List::stream).findFirst().get()' % (value(u), value(u), self.lam(u, 'Boolean'), self.lam(u, t))
        if c == 30: return 'Stream.of(%s, %s).map(y -> Map.entry(%s, %s)).sorted(%s).map(%s).toList().get(0)' % (value(u), value(u), fn('y', u, k), fn('y', u, t), pick(['Map.Entry.comparingByKey()', 'Comparator.comparing(Map.Entry::getKey)', 'Map.Entry.comparingByKey(Comparator.reverseOrder())', 'Comparator.comparing(e -> e.getKey())']), pick(['Map.Entry::getValue', 'e -> e.getValue()']))
        if c == 31: return 'Result.of(() -> %s).map(%s).fold(Function.identity(), e -> %s)' % (self.expr(u, d - 1), self.f(u, t, 0), value(t))
        if c == 32: return 'G.retry(2, () -> %s).orElseGet(() -> %s)' % (self.expr(t, d - 1), value(t))
        if c == 33: return 'Stream.of(%s, %s).map(%s).reduce((a, b) -> b).map(%s -> %s).orElse(%s)' % (self.res(u, 0), self.res(u, 0), 'r -> r.map(%s)' % self.lam(u, t), x, '%s.orElse(%s)' % (x, value(t)), value(t))
        if c == 34: return '%s.toList().stream().map(%s).toList().get(0)' % (self.seq(u, d - 1), self.f(u, t, 0))
        if c == 35: return 'Seq.of(%s, %s).<%s>map(%s).first().get()' % (value(u), value(u), t, self.lam(u, t))
        return self.expr(t, d)
    def parser(self, t, d):
        x = self.v()
        if t == 'Integer' or d <= 0: return 'Parser.number().map(%s)' % self.lam('Integer', t)
        u = pick(T)
        return pick(['%s.map(%s)' % (self.parser(u, d - 1), self.lam(u, t)), 'Parser.number().then(n -> Parser.text(",").map(s -> %s))' % fn(pick(['n', 'n']), 'Integer', t), 'Parser.text("x").map(%s).or(Parser.number().map(%s))' % (self.lam('String', t), self.lam('Integer', t)),
                     'Parser.number().or(Parser.text("q").map(String::length)).many().map(l -> %s)' % fn('l.get(0)', 'Integer', t), 'Parser.number().and(Parser.text(",").and(Parser.text("a"), (a, b) -> b), (a, b) -> %s)' % pick([fn('a', 'Integer', t), fn('b', 'String', t)])])
    def body(self, d):
        t, u = pick(T), pick(T); c = R.randrange(14)
        if c < 9: return self.held(t, d) if c > 5 else '%s r = %s;\n        return "" + r;' % (t, self.own(t, d)) if c < 3 else 'var r = %s;\n        return "" + r;' % self.own(t, d)
        if c == 9: return 'var bus = new Bus();\n        bus.on(%s.class, %s).on(Object.class, o -> G.log("any"));\n        bus.publish(%s);\n        bus.publish(%s);\n        return "" + bus;' % (t.split('<')[0], pick(['a -> G.log(%s)' % (fn('a', t, 'Integer') if 'List' not in t else 'a.size()'), 'G::log']), value(t), value(u))
        if c == 10: return 'var v = Check.<Amount>of().that(a -> a.cents() > 2, "small").that(Amount::unit, %s, "unit").that(Amount::cents, n -> n %% 2 == 1, "even");\n        return v.test(%s).fold(a -> "ok" + a.cents(), l -> String.join("/", l));' % (pick(['s -> s.length() == 3', 'String::isEmpty', 'Predicate.not(String::isBlank)']), value('Amount'))
        if c == 11: return 'Result<%s, String> r = %s;\n        return r + "" + (r instanceof Result.Ok<%s, String>(var v) ? "v" + v : "none") + r.isOk();' % (t, self.res(t, d), t)
        if c == 12: return 'for (var x : %s) G.log(x);\n        return "";' % self.seq(t, d)
        return 'var f = %s;\n        var g = f.thenApply(%s);\n        return "" + f.join() + g.join() + g.isDone();' % (self.cf(t, d), self.lam(t, u))
SHARED = F.SHARED.replace('    interface Try<T>', '''    sealed interface Result<T, X> {
        record Ok<T, X>(T value) implements Result<T, X> { }
        record Err<T, X>(X error) implements Result<T, X> { }
        static <T, X> Result<T, X> ok(T t) { return new Ok<>(t); }
        static <T, X> Result<T, X> err(X x) { return new Err<>(x); }
        static <T> Result<T, String> of(Callable<? extends T> c) { try { return ok(c.call()); } catch (Exception e) { return err(e.getMessage()); } }
        static <T, X> Result<List<T>, X> all(List<Result<T, X>> l) { List<T> r = new ArrayList<>(); for (Result<T, X> x : l) { switch (x) { case Ok<T, X>(T v) -> r.add(v); case Err<T, X> e -> { return err(e.error()); } } } return ok(r); }
        default <R> Result<R, X> flatMap(Function<? super T, ? extends Result<? extends R, ? extends X>> f) { return switch (this) { case Ok<T, X>(var v) -> f.apply(v).fold(Result::ok, Result::err); case Err<T, X>(var e) -> err(e); }; }
        default <R> Result<R, X> map(Function<? super T, ? extends R> f) { return flatMap(t -> ok(f.apply(t))); }
        default <Y> Result<T, Y> mapErr(Function<? super X, ? extends Y> f) { return fold(Result::ok, e -> err(f.apply(e))); }
        default <R> R fold(Function<? super T, ? extends R> a, Function<? super X, ? extends R> b) { return switch (this) { case Ok<T, X> o -> a.apply(o.value); case Err<T, X> e -> b.apply(e.error); }; }
        default Result<T, X> filter(Predicate<? super T> p, Supplier<? extends X> x) { return flatMap(t -> p.test(t) ? ok(t) : err(x.get())); }
        default Result<T, X> recover(Function<? super X, ? extends T> f) { return fold(Result::ok, e -> ok(f.apply(e))); }
        default <U, R> Result<R, X> zip(Result<U, X> o, BiFunction<? super T, ? super U, ? extends R> f) { return flatMap(t -> o.map(u -> f.apply(t, u))); }
        default T orElse(T other) { return fold(t -> t, e -> other); }
        default T orElseGet(Function<? super X, ? extends T> f) { return fold(Function.identity(), f); }
        default T orElseThrow() { return fold(t -> t, e -> { throw new NoSuchElementException("" + e); }); }
        default boolean isOk() { return this instanceof Ok; }
    }
    interface Seq<T> extends Iterable<T> {
        @SafeVarargs static <T> Seq<T> of(T... ts) { return from(Arrays.asList(ts)); }
        static <T> Seq<T> from(Iterable<T> i) { return i::iterator; }
        static <T> Seq<T> empty() { return Collections::emptyIterator; }
        static <T> Seq<T> iterate(T seed, UnaryOperator<T> f) { return () -> new Iterator<>() { T at = seed; public boolean hasNext() { return true; } public T next() { T t = at; at = f.apply(at); return t; } }; }
        default <R> Seq<R> map(Function<? super T, ? extends R> f) { return () -> { var i = iterator(); return new Iterator<R>() { public boolean hasNext() { return i.hasNext(); } public R next() { return f.apply(i.next()); } }; }; }
        default <R> Seq<R> flatMap(Function<? super T, ? extends Iterable<? extends R>> f) { return () -> { List<R> l = new ArrayList<>(); for (T t : this) for (R r : f.apply(t)) l.add(r); return l.iterator(); }; }
        default Seq<T> filter(Predicate<? super T> p) { return () -> { List<T> l = new ArrayList<>(); forEach(t -> { if (p.test(t)) l.add(t); }); return l.iterator(); }; }
        default Seq<T> take(int n) { return () -> { List<T> l = new ArrayList<>(); for (var i = iterator(); l.size() < n && i.hasNext();) l.add(i.next()); return l.iterator(); }; }
        default <U, R> Seq<R> zip(Seq<U> o, BiFunction<? super T, ? super U, ? extends R> f) { return () -> { var a = iterator(); var b = o.iterator(); List<R> l = new ArrayList<>(); while (a.hasNext() && b.hasNext()) l.add(f.apply(a.next(), b.next())); return l.iterator(); }; }
        default Seq<T> sorted(Comparator<? super T> c) { return () -> { var l = new ArrayList<>(toList()); l.sort(c); return l.iterator(); }; }
        default <K> Map<K, List<T>> groupBy(Function<? super T, ? extends K> k) { Map<K, List<T>> m = new LinkedHashMap<>(); for (T t : this) m.computeIfAbsent(k.apply(t), x -> new ArrayList<>()).add(t); return m; }
        default <R> R fold(R z, BiFunction<? super R, ? super T, ? extends R> f) { R r = z; for (T t : this) r = f.apply(r, t); return r; }
        default Optional<T> first() { var i = iterator(); return i.hasNext() ? Optional.of(i.next()) : Optional.empty(); }
        default List<T> toList() { List<T> l = new ArrayList<>(); forEach(l::add); return l; }
    }
    record Tree<T>(T value, List<Tree<T>> under) {
        static <T> Tree<T> leaf(T t) { return new Tree<>(t, List.of()); }
        @SafeVarargs static <T> Tree<T> node(T t, Tree<T>... ts) { return new Tree<>(t, List.of(ts)); }
        static <T> Tree<T> build(T t, Function<? super T, ? extends List<? extends T>> f) { return new Tree<>(t, f.apply(t).stream().map(x -> Tree.<T>leaf(x)).toList()); }
        <R> Tree<R> map(Function<? super T, ? extends R> f) { return new Tree<>(f.apply(value), under.stream().map(t -> t.<R>map(f)).toList()); }
        <R> R fold(R z, BiFunction<R, ? super T, R> f) { R r = f.apply(z, value); for (Tree<T> t : under) r = t.fold(r, f); return r; }
        Tree<T> with(Tree<T> t) { var l = new ArrayList<>(under); l.add(t); return new Tree<>(value, l); }
    }
    interface Parser<T> {
        record At<T>(T value, String rest) { }
        Optional<At<T>> run(String s);
        static Parser<Integer> number() { return s -> { int i = 0; while (i < s.length() && Character.isDigit(s.charAt(i))) i++; return i == 0 ? Optional.empty() : Optional.of(new At<>(Integer.parseInt(s.substring(0, i)), s.substring(i))); }; }
        static Parser<String> text(String t) { return s -> s.startsWith(t) ? Optional.of(new At<>(t, s.substring(t.length()))) : Optional.empty(); }
        default <R> Parser<R> map(Function<? super T, ? extends R> f) { return s -> run(s).map(a -> new At<>(f.apply(a.value()), a.rest())); }
        default <R> Parser<R> then(Function<? super T, Parser<R>> f) { return s -> run(s).flatMap(a -> f.apply(a.value()).run(a.rest())); }
        default <U, R> Parser<R> and(Parser<U> o, BiFunction<? super T, ? super U, ? extends R> f) { return then(t -> o.map(u -> f.apply(t, u))); }
        default Parser<T> or(Parser<T> o) { return s -> run(s).or(() -> o.run(s)); }
        default Parser<List<T>> many() { return s -> { List<T> l = new ArrayList<>(); String r = s; for (var a = run(r); a.isPresent(); a = run(r)) { l.add(a.get().value()); r = a.get().rest(); } return Optional.of(new At<>(l, r)); }; }
        default Optional<T> parse(String s) { return run(s).map(At::value); }
    }
    record Lens<S, A>(Function<S, A> getter, BiFunction<S, A, S> setter) {
        static <S, A> Lens<S, A> of(Function<S, A> g, BiFunction<S, A, S> s) { return new Lens<>(g, s); }
        A get(S s) { return getter.apply(s); }
        UnaryOperator<S> modify(UnaryOperator<A> f) { return s -> setter.apply(s, f.apply(getter.apply(s))); }
        <B> Lens<S, B> then(Lens<A, B> o) { return new Lens<>(s -> o.get(get(s)), (s, b) -> setter.apply(s, o.setter().apply(get(s), b))); }
    }
    static class Store<S, A> {
        private S state; private final BiFunction<? super S, ? super A, ? extends S> reducer;
        Store(S state, BiFunction<? super S, ? super A, ? extends S> reducer) { this.state = state; this.reducer = reducer; }
        Store<S, A> dispatch(A a) { state = reducer.apply(state, a); return this; }
        S state() { return state; }
    }
    static class Pipe<I, O> {
        private final Function<I, O> f; private Pipe(Function<I, O> f) { this.f = f; }
        static <I> Pipe<I, I> start() { return new Pipe<>(Function.identity()); }
        static <I, O> Pipe<I, O> of(Function<I, O> f) { return new Pipe<>(f); }
        <R> Pipe<I, R> add(Function<? super O, ? extends R> g) { return new Pipe<>(f.andThen(g)); }
        O run(I i) { return f.apply(i); }
    }
    static class Cache<K, V> extends LinkedHashMap<K, V> {
        private final Function<? super K, ? extends V> load; Cache(Function<? super K, ? extends V> load) { super(4, 0.75f, true); this.load = load; }
        @SuppressWarnings("unchecked") @Override public V get(Object k) { return computeIfAbsent((K) k, load); }
        @Override protected boolean removeEldestEntry(Map.Entry<K, V> e) { return size() > 3; }
    }
    static class Bus {
        private final Map<Class<?>, List<Consumer<Object>>> on = new LinkedHashMap<>(); int n;
        <T> Bus on(Class<T> c, Consumer<? super T> f) { on.computeIfAbsent(c, k -> new ArrayList<>()).add(o -> f.accept(c.cast(o))); return this; }
        void publish(Object o) { on.forEach((c, l) -> { if (c.isInstance(o)) { n++; l.forEach(f -> f.accept(o)); } }); }
        public String toString() { return "bus" + n; }
    }
    static class Check<T> {
        private final List<Function<T, Optional<String>>> checks = new ArrayList<>();
        static <T> Check<T> of() { return new Check<>(); }
        Check<T> that(Predicate<? super T> p, String m) { checks.add(t -> p.test(t) ? Optional.empty() : Optional.of(m)); return this; }
        <A> Check<T> that(Function<? super T, ? extends A> f, Predicate<? super A> p, String m) { return that(t -> p.test(f.apply(t)), m); }
        Result<T, List<String>> test(T t) { var l = checks.stream().map(c -> c.apply(t)).flatMap(Optional::stream).toList(); return l.isEmpty() ? Result.ok(t) : Result.err(l); }
    }
    interface Try<T>''', 1).replace('        static <T> T id(T t) { return t; }', '        static <T> T id(T t) { return t; }\n        static <T> Optional<T> retry(int n, Callable<? extends T> c) { for (int i = 0; i < n; i++) try { return Optional.ofNullable(c.call()); } catch (Exception e) { log("retry" + i); } return Optional.empty(); }', 1).replace('static void log(Object o)', 'static synchronized void log(Object o)')
def program(n, tests):
    e = E(); name = 'Re%d' % n
    o = ['import java.util.*;', 'import java.util.concurrent.*;', 'import java.util.function.*;', 'import java.util.stream.*;', 'public class %s {' % name, SHARED]
    for i in range(tests): o += ['    //<<%d' % i, '    static String t%d() throws Exception {' % i, '        ' + e.body(pick([1, 1, 2, 2, 3])), '    }', '    //>>%d' % i]
    o += ['    public static void main(String[] args) {'] + ['        G.run(%d, %s::t%d); //==%d' % (i, name, i, i) for i in range(tests)] + ['    }', '}']
    return name, '\n'.join(o)
if __name__ == '__main__':
    seed, programs, tests, out = int(sys.argv[1]), int(sys.argv[2]), int(sys.argv[3]), sys.argv[4]
    R.seed(seed); F.R.seed(seed)
    with open(out, 'w') as f:
        for n in range(programs):
            name, src = program(n, tests)
            f.write('//// %s\n%s\n' % (name, src))
