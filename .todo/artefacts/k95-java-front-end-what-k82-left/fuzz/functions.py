# functions.py SEED PROGRAMS TESTS OUT: functions as values -- the interfaces of java.util.function, of numbers too, and a program's own, held in locals,
# fields, lists, maps and arrays, chosen by a conditional or a switch, returned by a lambda, composed and curried; Optional's chains; a map's members
# taking functions; lambdas whose bodies throw -- with as few types written as javac takes; for tidy.py and Four.java
import random, sys
R = random.Random(0)
def pick(a): return R.choice(a)
def chance(p): return R.random() < p
T = ['Integer', 'String', 'Long', 'Boolean', 'Double', 'Amount', 'List<Integer>', 'List<String>', 'Character']
K = ['Integer', 'String', 'Long', 'Double', 'Amount', 'Character']
def value(t):
    if t == 'Integer': return str(pick([0, 1, 2, 3, 5, 7, 42, -4]))
    if t == 'String': return pick(['"a"', '"bb"', '"ccc"', '"zz"', '""'])
    if t == 'Double': return pick(['0.5', '2.0', '-1.25'])
    if t == 'Long': return pick(['3L', '-1L', '5000000000L'])
    if t == 'Character': return pick(["'a'", "'z'"])
    if t == 'Boolean': return pick(['true', 'false'])
    if t.startswith('List'): return 'List.of(%s)' % ', '.join(value(t[5:-1]) for _ in range(pick([1, 2, 3])))
    return 'new Amount(%d, "%s")' % (pick([1, 5, 9]), pick(['EUR', 'JPY']))
def fn(x, t, to):
    """an expression of type `to` out of x of type t"""
    if to == t and chance(0.3): return x
    if to == 'String': return pick(['"s" + %s', 'String.valueOf(%s)', '%s.toString()', '%s + "."']) % x
    if to == 'Boolean': return {'Boolean': '!' + x, 'String': x + '.isEmpty()', 'Integer': x + ' > 2'}.get(t, '%s.equals(%s)' % (x, value(t)))
    if to == 'Integer': return {'Integer': pick(['%s + 1', '%s * %s', '-%s', '%s %% 3']).replace('%%', '%').replace('%s', x), 'String': x + '.length()', 'Double': x + '.intValue()', 'Long': x + '.intValue()', 'Amount': x + '.cents()', 'Character': x + ' - 90', 'Boolean': '%s ? 1 : 0' % x}.get(t, pick(['%s.size()', '%s.get(0).hashCode()']) % x)
    if to == 'Double': return '(%s) / 2.0' % fn(x, t, 'Integer')
    if to == 'Long': return pick(['(long) (%s)', '(%s) * 3L']) % fn(x, t, 'Integer')
    if to == 'Character': return "(char) ('a' + ((%s) & 7))" % fn(x, t, 'Integer')
    if to == 'Amount': return 'new Amount(%s, "X")' % fn(x, t, 'Integer')
    return pick(['List.of(%s)', 'Arrays.asList(%s)', 'new ArrayList<>(List.of(%s))']) % fn(x, t, to[5:-1])
REFS = {('String', 'Integer'): ['String::length', 'Integer::parseInt', 'Object::hashCode'], ('Amount', 'Integer'): ['Amount::cents'], ('Integer', 'String'): ['String::valueOf', 'Integer::toHexString', '"abc"::repeat'], ('String', 'String'): ['String::trim', 'Function.identity()', 'String::toUpperCase', '"x"::concat'], ('Integer', 'Integer'): ['Math::abs', 'UnaryOperator.identity()', 'Integer::reverse'],
        ('Amount', 'String'): ['Amount::unit', 'Amount::toString', 'Object::toString'], ('Double', 'String'): ['Object::toString', 'String::valueOf'], ('Integer', 'Double'): ['Integer::doubleValue', 'Math::sqrt'], ('Integer', 'Amount'): ['Amount::new'], ('List<Integer>', 'Integer'): ['List::size', 'Collections::max'], ('List<String>', 'String'): ['List::getFirst', 'Object::toString'], ('String', 'Boolean'): ['String::isEmpty', '"a"::equals'],
        ('Integer', 'List<Integer>'): ['List::of', 'Collections::singletonList'], ('String', 'List<String>'): ['List::of', 'Arrays::asList'], ('List<Integer>', 'List<Integer>'): ['ArrayList::new', 'List::copyOf', 'List::reversed'], ('Long', 'Integer'): ['Long::intValue', 'Math::toIntExact'], ('Double', 'Long'): ['Math::round', 'Double::longValue'], ('Boolean', 'String'): ['String::valueOf', 'Object::toString']}
PRIM = {'Integer': 'Int', 'Long': 'Long', 'Double': 'Double'}
low = {'Integer': 'int', 'Long': 'long', 'Double': 'double', 'Boolean': 'boolean', 'Character': 'char'}
class E:
    k = 0
    def v(self, p='x'): self.k += 1; return p + str(self.k)
    def lam(self, t, to, d=0):
        """a lambda or a reference from t to `to`"""
        x = self.v()
        if (t, to) in REFS and chance(0.35): return pick(REFS[(t, to)])
        if chance(0.1): return '(%s %s) -> %s' % (t, x, fn(x, t, to))
        if chance(0.12): return '%s -> { %s return %s; }' % (x, pick(['G.log(%s);' % x, 'var y = %s;' % x, 'if (%s == null) throw new IllegalStateException("n");' % x, 'for (int i = 0; i < 2; i++) G.log(i);']), fn(x, t, to))
        if chance(0.06): return '%s -> G.boom(%s)' % (x, x)
        if chance(0.08): return '%s -> { if (%s.hashCode() %% 2 == 0) return %s; else return %s; }' % (x, x, fn(x, t, to), value(to))
        if chance(0.08) and d > 0: return '%s -> %s' % (x, self.expr(to, d - 1))
        if chance(0.1): return '%s -> %s ? %s : %s' % (x, fn(x, t, 'Boolean'), fn(x, t, to), value(to))
        if chance(0.06): return '%s -> switch (%s.hashCode() & 1) { case 0 -> %s; default -> %s; }' % (x, x, fn(x, t, to), value(to))
        return '%s -> %s' % (x, fn(x, t, to))
    def f(self, t, to, d):
        """an expression a Function<t, to> is wanted of"""
        if d <= 0: return self.lam(t, to)
        u = pick(T); c = R.randrange(17)
        if c < 5: return self.lam(t, to, d)
        if c == 5: return '%s ? %s : %s' % (value('Boolean'), self.f(t, to, d - 1), self.f(t, to, d - 1))
        if c == 6: return 'switch (%s) { case 1 -> %s; case 2, 3 -> { G.log("two"); yield %s; } default -> %s; }' % (value('Integer'), self.f(t, to, 0), self.f(t, to, 0), self.f(t, to, d - 1))
        if c == 7: return 'G.<%s, %s>fun(%s).andThen(%s)' % (t, u, self.f(t, u, d - 1), self.f(u, to, d - 1))
        if c == 8: return 'G.<%s, %s>fun(%s).compose(%s)' % (u, to, self.f(u, to, d - 1), self.f(t, u, d - 1))
        if c == 9: return 'G.then(%s, %s)' % ('(%s q) -> %s' % (t, fn('q', t, u)), self.f(u, to, d - 1))
        if c == 10: return 'G.curry((%s a, %s b) -> %s).apply(%s)' % (u, t, fn('b', t, to) if chance(0.6) else fn('a', u, to), value(u))
        if c == 11: return 'G.memo(%s)' % self.f(t, to, d - 1)
        if c == 12: return '((Function<%s, %s>) %s).andThen(%s)' % (t, u, self.lam(t, u), self.f(u, to, d - 1))
        if c == 13: return 'G.constant(%s)' % self.expr(to, d - 1)
        if c == 14: return 'G.table(%s, %s)' % (value(to), 'Map.of(%s, %s)' % (value(t), value(to)))
        if c == 15: return 'List.<Function<%s, %s>>of(%s, %s).get(%d)' % (t, to, self.f(t, to, 0), self.f(t, to, 0), pick([0, 1]))
        return 'G.lift(%s)::ap' % self.f(t, to, d - 1) if ' ? ' not in to else self.lam(t, to)
    def opt(self, t, d):
        """an Optional<t>"""
        if d <= 0: return pick(['Optional.of(%s)' % value(t), 'Optional.of(%s)' % value(t), 'Optional.<%s>empty()' % t, 'Optional.ofNullable(%s)' % value(t)])
        u = pick(T); c = R.randrange(11)
        if c < 4: return '%s.map(%s)' % (self.opt(u, d - 1), self.f(u, t, d - 1))
        if c == 4: return '%s.flatMap(%s -> %s)' % (self.opt(u, d - 1), 'o', 'Optional.of(%s)' % fn('o', u, t) if chance(0.5) else '%s ? Optional.of(%s) : Optional.empty()' % (fn('o', u, 'Boolean'), fn('o', u, t)))
        if c == 5: return '%s.filter(%s)' % (self.opt(t, d - 1), pick([self.lam(t, 'Boolean'), 'Predicate.not(%s)' % self.lam(t, 'Boolean'), 'Objects::nonNull', 'G.some(%s)' % self.lam(t, 'Boolean')]))
        if c == 6: return '%s.or(() -> %s)' % (self.opt(t, d - 1), self.opt(t, 0))
        if c == 7: return '%s.stream().map(%s).findFirst()' % (self.opt(u, d - 1), self.f(u, t, 0))
        if c == 8: return 'G.map2(%s, %s, (a, b) -> %s)' % (self.opt(u, d - 1), self.opt(t, 0), pick(['b', fn('a', u, t)]))
        if c == 9: return 'Stream.of(%s, %s).filter(Optional::isPresent).map(Optional::get).findFirst()' % (self.opt(t, d - 1), self.opt(t, 0))
        return 'List.of(%s, %s).stream().max(%s)' % (value(t), value(t), self.cmp(t))
    def cmp(self, t):
        a = pick(['Comparator.comparing(%s)' % self.lam(t, pick(['Integer', 'String', 'Long'])), 'Comparator.comparingInt(%s)' % self.lam(t, 'Integer'), '(a, b) -> a.toString().compareTo(b.toString())', 'Comparator.comparing(Object::toString)', 'G.by(%s)' % self.lam(t, 'String')])
        if a.startswith('(') or '->' in a.split('(')[1][:4]: return a
        return a + pick(['', '', '', '.reversed()', '.thenComparing(%s)' % self.lam(t, 'String'), '.thenComparing(Object::toString, Comparator.reverseOrder())'])
    def expr(self, t, d):
        """an expression of type t"""
        if d <= 0: return value(t)
        u, w = pick(T), pick(T); c = R.randrange(40)
        if c < 4: return 'G.with(%s, %s)' % (self.expr(u, d - 1), self.f(u, t, d - 1))
        if c < 6: return 'G.<%s, %s>fun(%s).apply(%s)' % (u, t, self.f(u, t, d - 1), self.expr(u, d - 1))
        if c == 6: return 'G.both(%s, %s, (a, b) -> %s)' % (self.expr(u, d - 1), value(w), pick([fn('a', u, t), fn('b', w, t)]))
        if c < 10: return self.opt(t, d) + pick(['.orElse(%s)' % value(t), '.orElseGet(() -> %s)' % self.expr(t, d - 1), '.orElseThrow()', '.orElseThrow(() -> new IllegalArgumentException("none"))', '.orElseThrow(IllegalStateException::new)', '.get()'])
        if c == 10: return 'G.lazy(() -> %s).get()' % self.expr(t, d - 1)
        if c == 11: return 'G.choose(%s, () -> %s, () -> %s)' % (value('Boolean'), self.expr(t, d - 1), value(t))
        if c == 12: return 'G.fold(List.of(%s, %s), %s, (acc, x) -> %s)' % (value(u), value(u), value(t), pick(['acc', fn('x', u, t), fn('acc', t, t)]))
        if c == 13: return 'G.attempt(() -> %s, %s)' % (self.expr(t, d - 1), pick(['e -> %s' % value(t), 'e -> { G.log(e.getMessage()); return %s; }' % value(t)]))
        if c == 14: return 'G.<%s>ops().get(%s).apply(%s, %s)' % (t, pick(['"l"', '"r"']), value(t), value(t))
        if c == 15: return 'G.first(%s, %s).apply(%s)' % (self.f(u, t, 0), '(%s z) -> %s' % (u, fn('z', u, t)), value(u))
        if c == 16: return 'G.twice(%s, %s)' % (self.f(t, t, d - 1), self.expr(t, d - 1))
        if c == 17: return 'G.<%s, %s, %s>flip((a, b) -> %s).apply(%s, %s)' % (u, w, t, pick([fn('a', u, t), fn('b', w, t)]), value(w), value(u))
        if c == 18: return 'G.<%s, %s>curried().apply(%s).apply(%s)' % (t, u, value(t), value(u))
        if c == 19: return 'Stream.iterate(%s, %s).skip(2).findFirst().get()' % (value(t), self.f(t, t, d - 1))
        if c == 20: return 'Stream.of(%s, %s).map(%s).reduce((a, b) -> %s).get()' % (value(u), value(u), self.f(u, t, d - 1), pick(['a', 'b']))
        if c == 21: return 'Stream.of(%s, %s).reduce(%s, (a, x) -> %s, (a, b) -> b)' % (value(u), value(u), value(t), fn('x', u, t))
        if c == 22: return 'new TreeMap<>(Map.of("k", %s)).computeIfAbsent(%s, %s)' % (value(t), pick(['"k"', '"n"']), self.f('String', t, d - 1))
        if c == 23: return 'new HashMap<>(Map.of(%s, %s)).merge(%s, %s, (a, b) -> %s)' % (value('Integer'), value(t), value('Integer'), value(t), pick(['a', 'b']))
        if c == 24: return 'new HashMap<Integer, %s>().compute(3, (k, v) -> v == null ? %s : v)' % (t, fn('k', 'Integer', t))
        if c == 25: return 'G.lift(%s).then(%s).ap(%s)' % ('(%s q) -> %s' % (u, fn('q', u, w)), self.f(w, t, 0), value(u))
        if c == 26: return 'Fn.<%s>id().then(%s).ap(%s)' % (u, self.f(u, t, d - 1), self.expr(u, d - 1))
        if c == 27: return '((Supplier<Supplier<%s>>) () -> () -> %s).get().get()' % (t, self.expr(t, d - 1))
        if c == 28: return 'List.of(%s, %s).stream().sorted(%s).toList().get(0)' % (value(t), value(t), self.cmp(t))
        if c == 29: return 'Stream.of(%s, %s).collect(Collectors.collectingAndThen(Collectors.toList(), l -> %s))' % (value(u), value(u), fn('l.get(0)', u, t))
        if c == 30: return 'Collections.max(List.of(%s, %s), %s)' % (value(t), value(t), self.cmp(t))
        if c == 31: return 'BinaryOperator.<%s>minBy(%s).apply(%s, %s)' % (t, self.cmp(t), value(t), value(t))
        if t == 'Integer': return pick(['G.twiceInt(%s, %s)' % (pick(['i -> i + 3', 'Math::abs', 'i -> { int z = i * 2; return z; }', 'IntUnaryOperator.identity().andThen(i -> i * 5)', '((IntUnaryOperator) i -> i - 1).compose(i -> i << 2)']), value('Integer')), 'IntStream.of(1, 2, 3).map(%s).sum()' % pick(['i -> i * i', 'Math::negateExact']), 'IntStream.range(0, 4).mapToObj(i -> %s).toList().size()' % fn('i', 'Integer', pick(['Integer', 'Long', 'Double'])),
                                        'G.<%s>key(%s).applyAsInt(%s)' % (u, self.lam(u, 'Integer'), value(u)), 'IntStream.of(3, 1).reduce(0, %s)' % pick(['Integer::sum', '(a, b) -> a * 31 + b', 'Math::max']), 'G.op(%s).applyAsInt(6, 3)' % pick(['"+"', '"-"', '"*"', '"?"'])])
        if t == 'Boolean': return pick(['G.<%s>some(%s).and(%s).negate().test(%s)' % (u, self.lam(u, 'Boolean'), self.lam(u, 'Boolean'), value(u)), 'Predicate.<%s>isEqual(%s).or(%s).test(%s)' % (u, value(u), self.lam(u, 'Boolean'), value(u)), 'Stream.of(%s, %s).%s(%s)' % (value(u), value(u), pick(['anyMatch', 'allMatch', 'noneMatch']), self.lam(u, 'Boolean')), 'G.<%s, %s>same().test(%s, %s)' % (u, u, value(u), value(u)), 'Optional.of(%s).isPresent()' % value(u), '((IntPredicate) i -> i > 2).or(i -> i < 0).test(%s)' % value('Integer')])
        if t == 'Double': return pick(['G.<%s>real(%s).applyAsDouble(%s)' % (u, self.lam(u, 'Double'), value(u)), 'DoubleStream.of(1.5, 2).map(%s).sum()' % pick(['x -> x * 2', 'Math::ceil']), 'Stream.of(%s, %s).mapToDouble(%s).max().getAsDouble()' % (value(u), value(u), self.lam(u, 'Integer')), 'Stream.of(%s).collect(Collectors.averagingInt(%s))' % (value(u), self.lam(u, 'Integer'))])
        if t == 'Long': return pick(['Stream.of(%s, %s).mapToLong(%s).sum()' % (value(u), value(u), self.lam(u, 'Integer')), 'G.<%s>wide(%s).applyAsLong(%s)' % (u, self.lam(u, 'Long'), value(u)), 'Stream.of(%s, %s).filter(%s).count()' % (value(u), value(u), self.lam(u, 'Boolean'))])
        if t.startswith('List'):
            e = t[5:-1]
            return pick(['Stream.of(%s, %s).map(%s).toList()' % (value(u), value(u), self.f(u, e, d - 1)), 'G.each(List.of(%s, %s), %s)' % (value(u), value(u), self.f(u, e, d - 1)), 'G.zip(List.of(%s), List.of(%s), (a, b) -> %s)' % (value(u), value(w), pick([fn('a', u, e), fn('b', w, e)])), 'G.gather(add -> { add.accept(%s); add.accept(%s); })' % (value(e), self.expr(e, d - 1)),
                         'Stream.of(%s, %s).collect(ArrayList::new, (l, x) -> l.add(%s), List::addAll)' % (value(u), value(u), fn('x', u, e)), 'Stream.generate(() -> %s).limit(2).toList()' % self.expr(e, d - 1), 'new ArrayList<>(Map.of(%s, %s).values())' % (value(u), self.expr(e, d - 1)), 'Stream.of(%s, %s).sorted(%s).toList()' % (value(e), value(e), self.cmp(e))])
        if t == 'String': return pick(['G.join(List.of(%s, %s), %s)' % (value(u), value(u), self.f(u, 'String', d - 1)), 'G.show(%s)' % self.expr(u, d - 1), 'Stream.of(%s, %s).map(%s).map(String::valueOf).collect(Collectors.joining(",", "[", "]"))' % (value(u), value(u), self.f(u, w, d - 1)), 'G.<%s>text(%s, %s)' % (u, value(u), self.f(u, 'String', d - 1)), '%s.map(Object::toString).orElse("none")' % self.opt(u, d - 1),
                                       'Stream.of(%s, %s).collect(Collectors.groupingBy(%s, TreeMap::new, Collectors.mapping(%s, Collectors.toList()))).toString()' % (value(u), value(u), self.lam(u, pick(['Integer', 'String', 'Boolean'])), self.lam(u, w)), 'Stream.of(%s, %s).collect(Collectors.toMap(%s, %s, (a, b) -> a, TreeMap::new)).toString()' % (value(u), value(u), self.lam(u, pick(['Integer', 'String'])), self.lam(u, w)), 'new StringBuilder(%s).reverse().toString()' % self.expr('String', d - 1)])
        return 'G.id(%s)' % self.expr(t, d - 1)
    def body(self, d):
        """a test's statements"""
        t, u, w = pick(T), pick(T), pick(T); c = R.randrange(20)
        if c < 8: return pick(['%s r = %s;\n        return "" + r;', 'var r = %s;\n        return "" + r;', 'return "" + (%s);', 'return String.valueOf((Object) %s);']).replace('%s', t, 1).replace('%s', '\0').replace('\0', self.expr(t, d)) if False else self.held(t, d)
        if c == 8: return 'Function<%s, %s> f = %s;\n        return "" + f.apply(%s) + f.apply(%s);' % (t, u, self.f(t, u, d), value(t), value(t))
        if c == 9: return 'BiFunction<%s, %s, %s> f = (a, b) -> %s;\n        var g = f.andThen(%s);\n        return "" + g.apply(%s, %s);' % (t, u, w, pick([fn('a', t, w), fn('b', u, w)]), self.f(w, u, d - 1), value(t), value(u))
        if c == 10: return 'Map<String, Function<%s, %s>> m = new LinkedHashMap<>();\n        m.put("a", %s);\n        m.put("b", %s);\n        var s = new StringBuilder();\n        m.forEach((k, f) -> s.append(k).append(f.apply(%s)));\n        return s + "" + m.getOrDefault("c", %s).apply(%s);' % (t, u, self.f(t, u, d - 1), self.f(t, u, 0), value(t), self.f(t, u, 0), value(t))
        if c == 11: return 'Map<String, BinaryOperator<%s>> m = Map.of("l", (a, b) -> a, "r", (a, b) -> b, "m", %s);\n        return "" + m.get("l").apply(%s, %s) + m.get("m").andThen(%s).apply(%s, %s);' % (t, pick(['(a, b) -> { G.log(a); return b; }', 'BinaryOperator.minBy(%s)' % self.cmp(t)]), value(t), value(t), self.f(t, u, 0), value(t), value(t))
        if c == 12: return 'List<Supplier<%s>> l = new ArrayList<>();\n        for (int i = 0; i < 3; i++) { int n = i; l.add(() -> %s); }\n        return l.stream().map(Supplier::get).map(%s).toList().toString();' % (t, fn('Integer.valueOf(n)', 'Integer', t), self.f(t, u, 0))
        if c == 13: return 'Function<%s, Function<%s, %s>> f = a -> b -> %s;\n        return "" + f.apply(%s).apply(%s) + f.andThen(g -> g.apply(%s)).apply(%s);' % (t, u, w, pick([fn('a', t, w), fn('b', u, w)]), value(t), value(u), value(u), value(t))
        if c == 14: return '%s[] held = { %s };\n        Consumer<%s> c = x -> held[0] = %s;\n        c.andThen(%s).accept(%s);\n        return "" + held[0];' % ('Object', value(t), u, fn('x', u, t), pick(['x -> G.log(x)', 'G::log']), value(u))
        if c == 15: return 'UnaryOperator<%s> f = %s;\n        List<%s> l = new ArrayList<>(List.of(%s, %s));\n        l.replaceAll(f);\n        l.removeIf(%s);\n        l.sort(%s);\n        l.forEach(%s);\n        return l.toString();' % (t, self.f(t, t, 0), t, value(t), value(t), self.lam(t, 'Boolean'), self.cmp(t), pick(['G::log', 'x -> { G.log(x); }']))
        if c == 16: return 'Runnable r = %s;\n        r.run();\n        Callable<%s> k = () -> %s;\n        try { return "" + k.call(); } catch (Exception e) { return "x" + e; }' % (pick(['() -> G.log("r")', 'G::nothing', '() -> { }']), t, self.expr(t, d - 1))
        if c == 17: return 'Optional<%s> o = %s;\n        o.ifPresentOrElse(%s, () -> G.log("none"));\n        return o.isPresent() + "" + o;' % (t, self.opt(t, d), pick(['G::log', 'x -> G.log(%s)' % fn('x', t, u)]))
        if c == 18: return 'Function<%s, %s>[] fs = G.array(%s, %s);\n        var s = "";\n        for (var f : fs) s += f.apply(%s);\n        return s;' % (t, u, self.lam(t, u), self.lam(t, u), value(t))
        return 'var m = new TreeMap<String, List<%s>>();\n        for (var x : List.of(%s, %s, %s)) m.computeIfAbsent(%s, k -> new ArrayList<>()).add(%s);\n        m.replaceAll((k, v) -> v.size() > 1 ? v.reversed() : v);\n        return m.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).collect(Collectors.joining(";"));' % (u, value(t), value(t), value(t), fn('x', t, 'String'), fn('x', t, u))
    def held(self, t, d):
        x = self.expr(t, d); c = R.randrange(5)
        return ['%s r = %s;\n        return "" + r;' % (t, x), 'var r = %s;\n        return "" + r;' % x, 'return "" + (%s);' % x, 'return G.show(%s);' % x, '%s r = %s;\n        return "" + r;' % (low.get(t, t), x)][c]
SHARED = '''    interface Body { String get() throws Exception; }
    record Amount(int cents, String unit) implements Comparable<Amount> { Amount(int c) { this(c, "Y"); } public int compareTo(Amount o) { return Integer.compare(cents, o.cents); } }
    interface Fn<A, B> { B ap(A a); default <C> Fn<A, C> then(Fn<? super B, ? extends C> g) { return a -> g.ap(ap(a)); } static <A> Fn<A, A> id() { return a -> a; } }
    interface Try<T> { T get() throws Exception; }
    static class G {
        static final StringBuilder LOG = new StringBuilder();
        static void log(Object o) { LOG.append(o).append(' '); }
        static void nothing() { }
        static <A, B> B boom(A a) { throw new IllegalStateException("boom " + a); }
        static <T> T id(T t) { return t; }
        static <A, B> Function<A, B> fun(Function<A, B> f) { return f; }
        static <A, B, C> Function<A, C> then(Function<A, B> f, Function<? super B, ? extends C> g) { return a -> g.apply(f.apply(a)); }
        static <A, B, C> Function<A, Function<B, C>> curry(BiFunction<A, B, C> f) { return a -> b -> f.apply(a, b); }
        static <A, B, C> BiFunction<B, A, C> flip(BiFunction<A, B, C> f) { return (b, a) -> f.apply(a, b); }
        static <A, B> Function<A, Function<B, A>> curried() { return a -> b -> a; }
        static <A, B> Function<A, B> memo(Function<A, B> f) { Map<A, B> m = new HashMap<>(); return a -> m.computeIfAbsent(a, f); }
        static <A, B> Function<A, B> constant(B b) { return a -> b; }
        static <A, B> Function<A, B> table(B other, Map<A, B> m) { return a -> m.getOrDefault(a, other); }
        static <A, B> Fn<A, B> lift(Function<? super A, ? extends B> f) { return f::apply; }
        static <A, R> R with(A a, Function<? super A, ? extends R> f) { return f.apply(a); }
        static <A, B, R> R both(A a, B b, BiFunction<? super A, ? super B, ? extends R> f) { return f.apply(a, b); }
        static <T> Predicate<T> some(Predicate<T> p) { return p; }
        static <A, B> BiPredicate<A, B> same() { return (a, b) -> a.equals(b); }
        static <A, B, C> Optional<C> map2(Optional<A> a, Optional<B> b, BiFunction<? super A, ? super B, ? extends C> f) { return a.flatMap(x -> b.map(y -> f.apply(x, y))); }
        static <T> Supplier<T> lazy(Supplier<? extends T> s) { return new Supplier<>() { T held; boolean done; @Override public T get() { if (!done) { held = s.get(); done = true; } return held; } }; }
        static <T> T choose(boolean b, Supplier<? extends T> x, Supplier<? extends T> y) { return (b ? x : y).get(); }
        static <A, R> R fold(List<A> l, R z, BiFunction<? super R, ? super A, ? extends R> f) { R r = z; for (A a : l) r = f.apply(r, a); return r; }
        static <T> T attempt(Try<? extends T> t, Function<? super Exception, ? extends T> other) { try { return t.get(); } catch (Exception e) { return other.apply(e); } }
        static <T> Map<String, BinaryOperator<T>> ops() { return Map.of("l", (a, b) -> a, "r", (a, b) -> b); }
        @SafeVarargs static <T> T first(T... ts) { return ts[0]; }
        @SafeVarargs static <A, B> Function<A, B>[] array(Function<A, B>... fs) { return fs; }
        static <T> T twice(Function<T, T> f, T t) { return f.andThen(f).apply(t); }
        static int twiceInt(IntUnaryOperator f, int i) { return f.applyAsInt(f.applyAsInt(i)); }
        static <T> ToIntFunction<T> key(ToIntFunction<T> f) { return f; }
        static <T> ToDoubleFunction<T> real(ToDoubleFunction<T> f) { return f; }
        static <T> ToLongFunction<T> wide(ToLongFunction<T> f) { return f; }
        static IntBinaryOperator op(String s) { return switch (s) { case "+" -> Integer::sum; case "-" -> (a, b) -> a - b; case "*" -> { log("times"); yield (a, b) -> a * b; } default -> (a, b) -> 0; }; }
        static <A, B> List<B> each(List<? extends A> l, Function<? super A, ? extends B> f) { List<B> r = new ArrayList<>(); l.forEach(a -> r.add(f.apply(a))); return r; }
        static <A, B, C> List<C> zip(List<A> a, List<B> b, BiFunction<A, B, C> f) { return IntStream.range(0, Math.min(a.size(), b.size())).mapToObj(i -> f.apply(a.get(i), b.get(i))).toList(); }
        static <T> List<T> gather(Consumer<Consumer<T>> c) { List<T> l = new ArrayList<>(); c.accept(l::add); return l; }
        static <T> String join(List<T> l, Function<? super T, String> f) { return l.stream().map(f).collect(Collectors.joining("+")); }
        static <T> String text(T t, Function<T, String> f) { return f.apply(t); }
        static <T, K extends Comparable<? super K>> Comparator<T> by(Function<? super T, ? extends K> k) { return (a, b) -> k.apply(a).compareTo(k.apply(b)); }
        static String show(Object o) { return "o" + o; }
        static String show(int i) { return "i" + i; }
        static String show(long i) { return "j" + i; }
        static String show(String s) { return "s" + s; }
        static String show(List<?> l) { return "l" + l.size(); }
        static void run(int n, Body t) { LOG.setLength(0); String r; try { r = t.get(); } catch (Exception e) { r = e.getClass().getName() + (e instanceof NullPointerException || e instanceof ClassCastException ? "" : " " + e.getMessage()); } System.out.println("t" + n + " " + r + (LOG.length() > 0 ? " log " + LOG : "")); }
    }'''
def program(n, tests):
    e = E(); name = 'Fn%d' % n
    o = ['import java.util.*;', 'import java.util.concurrent.Callable;', 'import java.util.function.*;', 'import java.util.stream.*;', 'public class %s {' % name, SHARED.replace('interface Fn<', 'interface Fn<')]
    for i in range(tests): o += ['    //<<%d' % i, '    static String t%d() throws Exception {' % i, '        ' + e.body(pick([1, 2, 2, 3])), '    }', '    //>>%d' % i]
    o += ['    public static void main(String[] args) {'] + ['        G.run(%d, %s::t%d); //==%d' % (i, name, i, i) for i in range(tests)] + ['    }', '}']
    return name, '\n'.join(o)
if __name__ == '__main__':
    seed, programs, tests, out = int(sys.argv[1]), int(sys.argv[2]), int(sys.argv[3]), sys.argv[4]
    R.seed(seed)
    with open(out, 'w') as f:
        for n in range(programs):
            name, src = program(n, tests)
            f.write('//// %s\n%s\n' % (name, src))
