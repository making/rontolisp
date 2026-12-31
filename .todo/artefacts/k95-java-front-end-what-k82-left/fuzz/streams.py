# streams.py SEED PROGRAMS TESTS OUT: random typed stream pipelines -- sources, stages, terminal operations, nested collectors, comparators -- with
# lambdas and method references of no written type; some functions note what they are given, some throw; a batch for tidy.py and Four.java
import random, sys
R = random.Random(0)
def pick(a): return R.choice(a)
def chance(p): return R.random() < p
def text(t):
    if isinstance(t, str): return t
    return {'Entry': 'Map.Entry'}.get(t[0], t[0]) + '<' + ', '.join(text(x) for x in t[1:]) + '>'
NUM = {'IntStream': 'int', 'LongStream': 'long', 'DoubleStream': 'double'}
BOXED = {'int': 'Integer', 'long': 'Long', 'double': 'Double'}
def stable(t):
    """whether a value's hash code is the same in every run"""
    return t not in ('City', 'P') if isinstance(t, str) else all(stable(x) for x in t[1:])
COMPARABLE = ('Integer', 'String', 'Long', 'Double', 'Boolean', 'City', 'Character')
class Gen:
    def __init__(self): self.k = 0; self.log = False
    def v(self, p='x'):
        self.k += 1
        return '%s%d' % (p, self.k)
    # ---- functions: an expression of type `to` out of x of type `t`
    def expr(self, x, t, to, d=0):
        if to == 'String':
            if t == 'String': return pick(['%s', '%s.toUpperCase()', '%s + "!"', '%s.trim()', '%s.isEmpty() ? "-" : %s.substring(0, 1)', '%s.repeat(2)', '%s.replace(\'a\', \'o\')', '"<" + %s + ">"']).replace('%s', x)
            if t == 'P': return pick(['%s.name()', '%s.city()', '%s.name() + %s.age()', '%s.town().name()']).replace('%s', x)
            if t == 'Integer': return pick(['"n" + %s', 'String.valueOf(%s)', 'Integer.toString(%s)', '%s %% 2 == 0 ? "even" : "odd"', 'Integer.toHexString(%s)']).replace('%s', x).replace('%%', '%')
            if isinstance(t, tuple) and t[0] == 'Entry': return pick(['%s.getKey() + "=" + %s.getValue()', '%s.toString()', 'String.valueOf(%s.getValue())']).replace('%s', x)
            if isinstance(t, tuple) and t[0] == 'List': return pick(['%s.toString()', '%s.isEmpty() ? "none" : String.valueOf(%s.get(0))', '"l" + %s.size()']).replace('%s', x)
            return pick(['String.valueOf(%s)', '"" + %s', '%s.toString()']).replace('%s', x)
        if to == 'Integer':
            if t == 'String': return pick(['%s.length()', '%s.length() * 2', '%s.indexOf(\'a\')', '%s.isEmpty() ? 0 : %s.charAt(0) - \'a\'', '%s.compareTo("b")']).replace('%s', x)
            if t == 'P': return pick(['%s.age()', '%s.age() / 10', '%s.name().length()', '%s.town().ordinal()']).replace('%s', x)
            if t == 'Integer': return pick(['%s', '%s + 1', '%s * %s', '-%s', '%s % 3', '%s / 2', 'Math.abs(%s)', '%s > 2 ? %s : 0', '%s ^ 1']).replace('%s', x)
            if t in ('Long', 'Double'): return '%s.intValue()' % x
            if t == 'Boolean': return '%s ? 1 : 0' % x
            if t == 'City': return '%s.ordinal()' % x
            if isinstance(t, tuple) and t[0] == 'List': return '%s.size()' % x
            if isinstance(t, tuple) and t[0] == 'Entry': return self.expr('%s.getValue()' % x, t[2], to) if chance(0.5) else self.expr('%s.getKey()' % x, t[1], to)
            return '%s.hashCode() & 7' % x if t in ('Character',) else '1'
        if to == 'Long': return pick(['(long) %s', '%s * 1000000L']) % ('(%s)' % self.expr(x, t, 'Integer'))
        if to == 'Double': return pick(['%s / 2.0', '%s * 0.1', '(double) %s']) % ('(%s)' % self.expr(x, t, 'Integer')) if t != 'P' else x + '.pay()'
        if to == 'Boolean': return self.test(x, t)
        if to == 'City': return x + '.town()' if t == 'P' else x if t == 'City' else 'City.values()[Math.floorMod(%s, 3)]' % self.expr(x, t, 'Integer')
        if to == 'Character': return "(char) ('a' + Math.floorMod(%s, 26))" % self.expr(x, t, 'Integer')
        if to == 'P': return x if t == 'P' else 'new P(%s, %s, City.OSAKA, 1.5)' % (self.expr(x, t, 'String'), self.expr(x, t, 'Integer'))
        if to[0] == 'List': return pick(['List.of(%s, %s)' % (self.expr(x, t, to[1]), self.expr(x, t, to[1])), 'List.of(%s)' % self.expr(x, t, to[1])] + (['List.<%s>of()' % text(to[1])] if d else []) + (['Arrays.asList(%s)' % self.expr(x, t, to[1])]))
        if to[0] == 'Entry': return pick(['Map.entry(%s, %s)', 'Map.entry(%s, %s)', 'new AbstractMap.SimpleEntry<>(%s, %s)']) % (self.expr(x, t, to[1]), self.expr(x, t, to[2]))
        if to[0] == 'Optional': return 'Optional.of(%s)' % self.expr(x, t, to[1])
        raise Exception(str(to))
    def test(self, x, t):
        if t == 'String': return pick(['%s.length() > 1', '!%s.isEmpty()', '%s.contains("a")', '%s.startsWith("b")', '%s.compareTo("c") < 0', '%s.equals("a")']).replace('%s', x)
        if t == 'Integer': return pick(['%s > 2', '%s % 2 == 0', '%s != 3', '%s < 10', '%s >= 0', '%s == 1 || %s == 4']).replace('%s', x)
        if t == 'P': return pick(['%s.age() > 30', '%s.town() == City.TOKYO', '%s.name().length() < 4', '%s.pay() >= 2.5']).replace('%s', x)
        if t in ('Long', 'Double'): return pick(['%s > 2', '%s < 5', '%s != 0']) % x
        if t == 'Boolean': return pick(['%s', '!%s']) % x
        if t == 'City': return pick(['%s != City.KYOTO', '%s.ordinal() > 0']) % x
        if isinstance(t, tuple) and t[0] == 'List': return pick(['!%s.isEmpty()', '%s.size() > 1']) % x
        if isinstance(t, tuple) and t[0] == 'Entry': return self.test(x + '.getValue()', t[2]) if chance(0.5) else self.test(x + '.getKey()', t[1])
        return 'true'
    REFS = {('P', 'String'): ['P::name', 'P::city'], ('P', 'Integer'): ['P::age'], ('P', 'Double'): ['P::pay'], ('P', 'City'): ['P::town'], ('String', 'Integer'): ['String::length'], ('String', 'String'): ['String::toUpperCase', 'String::trim', 'String::strip', 'Function.identity()', 'String::toString'],
        ('Integer', 'String'): ['String::valueOf', 'Integer::toBinaryString', 'Object::toString'], ('Integer', 'Integer'): ['Math::abs', 'Function.identity()', 'Integer::valueOf'], ('Integer', 'Long'): ['Integer::longValue', 'Long::valueOf'], ('Integer', 'Double'): ['Integer::doubleValue']}
    def fn(self, t, to, refs=True):
        """a Function<t, to>"""
        key = (t, to)
        if refs and key in self.REFS and chance(0.4): return pick(self.REFS[key]) if key != ('Integer', 'Long') else 'Integer::longValue'
        if refs and isinstance(t, tuple) and t[0] == 'Entry' and to in t[1:] and chance(0.5): return 'Map.Entry::getKey' if t[1] == to else 'Map.Entry::getValue'
        x = self.v()
        e = self.expr(x, t, to)
        if self.log and chance(0.35): return '%s -> { G.log.append("f").append(%s); return %s; }' % (x, x, e)
        if chance(0.12): return '(%s %s) -> %s' % (text(t), x, e)
        if chance(0.1): return '%s -> { if (%s) { return %s; } return %s; }' % (x, self.test(x, t), e, self.expr(x, t, to))
        if chance(0.04): return '%s -> { if (%s) { throw new IllegalStateException("at " + %s); } return %s; }' % (x, self.test(x, t), x, e)
        return '%s -> %s' % (x, e)
    def pred(self, t):
        x = self.v()
        if t == 'String' and chance(0.15): return pick(['String::isEmpty', 'Predicate.not(String::isEmpty)', 'Predicate.not(String::isBlank)'])
        e = self.test(x, t)
        if self.log and chance(0.4): return '%s -> { G.log.append("t").append(%s); return %s; }' % (x, x, e)
        if t == 'Integer' and chance(0.1): return '((Predicate<Integer>) %s -> %s).and(y -> y < 9).negate()' % (x, e)
        return '%s -> %s' % (x, e)
    def comparator(self, t, d=0):
        c = R.randrange(8)
        simple = isinstance(t, str) and t in COMPARABLE
        if simple and c < 3: return pick(['Comparator.naturalOrder()', 'Comparator.reverseOrder()', 'Collections.reverseOrder()'] + (['String.CASE_INSENSITIVE_ORDER', 'Comparator.comparing(String::length).thenComparing(Comparator.naturalOrder())', 'String::compareTo'] if t == 'String' else ['Integer::compare', '(a, b) -> b - a', 'Integer::compareTo'] if t == 'Integer' else []))
        if isinstance(t, tuple) and t[0] == 'Entry' and t[1] in COMPARABLE and t[2] in COMPARABLE and c < 5:
            K, V = text(t[1]), text(t[2])
            return pick(['Map.Entry.comparingByKey()', 'Map.Entry.<%s, %s>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey())' % (K, V), 'Map.Entry.<%s, %s>comparingByValue().thenComparing(Map.Entry.comparingByKey(Comparator.reverseOrder()))' % (K, V),
                'Map.Entry.<%s, %s>comparingByKey().reversed()' % (K, V), 'Map.Entry.comparingByKey(Comparator.reverseOrder())', 'Comparator.comparing(Map.Entry<%s, %s>::getValue).thenComparing(Map.Entry::getKey)' % (K, V), 'Comparator.comparing((Map.Entry<%s, %s> e) -> e.getValue(), Comparator.reverseOrder()).thenComparing(e -> e.getKey())' % (K, V)])
        a, b = self.v('a'), self.v('b')
        key = pick(['String', 'Integer', 'String'] if t != 'P' else ['String', 'Integer', 'City', 'Double'])
        if c == 5 and d == 0: return '(%s, %s) -> { int c = Integer.compare(%s, %s); return c != 0 ? c : String.valueOf(%s).compareTo(String.valueOf(%s)); }' % (a, b, self.expr(a, t, 'Integer'), self.expr(b, t, 'Integer'), a, b)
        x = self.v()
        first = pick(['Comparator.comparing((%s %s) -> %s)' % (text(t), x, self.expr(x, t, key)), 'Comparator.comparing((%s %s) -> %s, Comparator.reverseOrder())' % (text(t), x, self.expr(x, t, key)), 'Comparator.comparingInt((%s %s) -> %s)' % (text(t), x, self.expr(x, t, 'Integer'))]
            + (['Comparator.comparing(P::age)', 'Comparator.comparing(P::town)', 'Comparator.comparingDouble(P::pay)', 'Comparator.comparing(P::town, Comparator.reverseOrder())', 'Comparator.comparingInt(P::age).reversed()'] if t == 'P' else []))
        y = self.v()
        then = pick(['.thenComparing(%s -> String.valueOf(%s))' % (y, y), '.thenComparing(Object::toString)', '.reversed()', '.thenComparing(%s -> %s, Comparator.reverseOrder()).thenComparing(Object::toString)' % (y, self.expr(y, t, 'String')), '.thenComparingInt(%s -> %s)' % (y, self.expr(y, t, 'Integer'))])
        return first + (then if chance(0.8) else '')
    # ---- sources: (text, element type or 'IntStream'..)
    def constant(self, t):
        if t == 'Integer': return str(pick([0, 1, 2, 3, 4, 5, 7, 9, 12, -3]))
        if t == 'String': return pick(['"a"', '"b"', '"bb"', '"abc"', '""', '" c "', '"Zoo"', '"banana"', '"d"'])
        if t == 'Double': return pick(['0.5', '1.25', '-2.0', '3.0'])
        if t == 'Long': return pick(['3L', '10000000000L', '-1L'])
        if t == 'P': return 'PEOPLE.get(%d)' % R.randrange(7)
        if t == 'City': return 'City.' + pick(['TOKYO', 'OSAKA', 'KYOTO'])
        if t[0] == 'List': return 'List.of(%s)' % ', '.join(self.constant(t[1]) for _ in range(pick([0, 1, 2, 3]))) if chance(0.8) else 'List.<%s>of()' % text(t[1])
        if t[0] == 'Entry': return 'Map.entry(%s, %s)' % (self.constant(t[1]), self.constant(t[2]))
    def source(self):
        c = R.randrange(24)
        if c < 6: return 'PEOPLE.stream()', 'P'
        if c < 9: return 'WORDS.stream()', 'String'
        if c < 11: return 'NUMS.stream()', 'Integer'
        if c == 11:
            t = pick(['Integer', 'String', 'Double', 'P', ('List', 'Integer'), 'Long']); n = pick([1, 2, 4, 6])
            return 'Stream.of(%s)' % ', '.join(self.constant(t) for _ in range(n)) if t != ('List', 'Integer') else 'Stream.<List<Integer>>of(%s)' % ', '.join(self.constant(t) for _ in range(n)), t
        if c == 12: return pick(['IntStream.range(%d, %d)', 'IntStream.rangeClosed(%d, %d)']) % (pick([0, 1, -2]), pick([3, 5, 8])), 'IntStream'
        if c == 13: return 'IntStream.of(%s)' % ', '.join(self.constant('Integer') for _ in range(5)), 'IntStream'
        if c == 14: return pick(['Stream.iterate(1, i -> i * 2).limit(%d)', 'Stream.iterate(1, i -> i < 50, i -> i * %d + 1)']) % pick([3, 5, 7]), 'Integer'
        if c == 15: return pick(['"hello world".chars()', '"banana".chars()', 'Arrays.stream(new int[] {4, 2, 4, 1})', 'IntStream.iterate(10, i -> i > 0, i -> i - 3)', 'BitSet.valueOf(new long[] {37L}).stream()']), 'IntStream'
        if c == 16: return 'COUNTS.entrySet().stream()', ('Entry', 'String', 'Integer')
        if c == 17: return pick(['Arrays.stream(new String[] {"x", "yy", "x", "zz"})', '"a,b,,c".lines()', '"one\\ntwo\\n\\nthree".lines()', 'Pattern.compile("[, ]+").splitAsStream("k, l m,n")', 'Stream.of("p q", "r").flatMap(s -> Arrays.stream(s.split(" ")))', 'COUNTS.keySet().stream()', 'new TreeSet<>(WORDS).stream()', 'new LinkedHashSet<>(WORDS).stream()', 'Stream.<String>builder().add("b1").add("b2").build()']), 'String'
        if c == 18: return pick(['Stream.concat(NUMS.stream(), Stream.of(100, 200))', 'Stream.concat(Stream.of(8, 8), NUMS.stream().filter(n -> n > 3))', 'COUNTS.values().stream()', 'Stream.ofNullable(5)', 'Stream.<Integer>empty()', 'Collections.nCopies(3, 6).stream()', 'new ArrayDeque<>(NUMS).stream()', 'new HashSet<>(NUMS).stream()', 'Optional.of(3).stream()']), 'Integer'
        if c == 19: return pick(['LongStream.rangeClosed(1, 5)', 'LongStream.of(5L, 3L, 9000000000L)', 'NUMS.stream().mapToLong(Integer::longValue)']), 'LongStream'
        if c == 20: return pick(['DoubleStream.of(1.5, 0.1, 2.25)', 'PEOPLE.stream().mapToDouble(P::pay)', 'Arrays.stream(new double[] {0.1, 0.2, 0.3})', 'DoubleStream.iterate(1, d -> d / 2).limit(4)']), 'DoubleStream'
        if c == 21: return 'Stream.of(City.values())', 'City'
        if c == 22: return 'List.of(List.of(1, 2), List.of(3), List.<Integer>of()).stream()', ('List', 'Integer')
        return 'Map.of("k", List.of(1, 2)).entrySet().stream()', ('Entry', 'String', ('List', 'Integer'))
    TO = ['String', 'String', 'Integer', 'Integer', 'City', 'Long', 'Double', 'P', ('List', 'Integer'), ('List', 'String'), ('Entry', 'String', 'Integer'), ('Entry', 'City', 'String')]
    def stage(self, s, t):
        """the stream s with one stage more"""
        c = R.randrange(26)
        if t in NUM:
            p = NUM[t]; x = self.v()
            if c < 4: return s + '.filter(%s -> %s)' % (x, pick(['%s > 2', '%s != 4', '%s % 2 == 0']).replace('%s', x)), t
            if c < 8: return s + '.map(%s -> %s)' % (x, pick(['%s * 2', '%s + 1', '-%s', '%s * %s']).replace('%s', x)), t
            if c < 11: return s + pick(['.boxed()', '.mapToObj(%s::valueOf)' % BOXED[p]]), BOXED[p]
            if c < 13:
                to = pick(['String', 'Integer', ('List', 'Integer')])
                return s + '.mapToObj(%s -> %s)' % (x, self.expr('(int) ' + x if t != 'IntStream' else x, 'Integer', to) if to != 'String' else pick(['"s" + %s', 'String.valueOf(%s)', 'Character.toString(%s)' if t == 'IntStream' else '"" + %s']) % x), to
            if c == 13 and t == 'IntStream': return s + pick(['.asLongStream()', '.asDoubleStream()', '.mapToLong(%s -> %s * 10000000000L)' % (x, x), '.mapToDouble(%s -> %s / 4.0)' % (x, x)]), None
            if c == 14: return s + '.sorted()', t
            if c == 15: return s + '.distinct()', t
            if c == 16: return s + '.limit(%d)' % pick([0, 1, 2, 3, 9]), t
            if c == 17: return s + '.skip(%d)' % pick([0, 1, 2, 9]), t
            if c == 18 and self.log: return s + '.peek(%s -> G.log.append("p").append(%s))' % (x, x), t
            if c == 19: return s + pick(['.takeWhile(%s -> %s < 5)', '.dropWhile(%s -> %s < 3)']) % (x, x), t
            if c == 20 and t == 'IntStream': return s + '.flatMap(%s -> IntStream.range(0, %s))' % (x, pick(['3', 'Math.min(4, Math.abs(%s))' % x])), t
            if c == 21: return s + '.map(%s -> %s)' % (x, 'Math.max(%s, 3)' % x), t
            return s, t
        if c < 4: return s + '.filter(%s)' % self.pred(t), t
        if c < 9: to = pick(self.TO); return s + '.map(%s)' % self.fn(t, to), to
        if c == 9: k = pick(['Int', 'Long', 'Double']); return s + '.mapTo%s(%s)' % (k, self.fn(t, {'Int': 'Integer', 'Long': 'Long', 'Double': 'Double'}[k], False)), k + 'Stream'
        if c == 10:
            x = self.v()
            if isinstance(t, tuple) and t[0] == 'List': return s + pick(['.flatMap(List::stream)', '.flatMap(%s -> %s.stream())' % (x, x), '.flatMap(Collection::stream)', '.<%s>mapMulti((l, sink) -> l.forEach(sink))' % text(t[1])]), t[1]
            to = pick(['String', 'Integer'])
            return s + '.flatMap(%s -> %s)' % (x, pick(['Stream.of(%s, %s)' % (self.expr(x, t, to), self.expr(x, t, to)), 'List.of(%s).stream()' % self.expr(x, t, to), '%s ? Stream.of(%s) : Stream.empty()' % (self.test(x, t), self.expr(x, t, to)), 'Optional.of(%s).stream()' % self.expr(x, t, to), 'NUMS.stream().filter(n -> n < 3).map(n -> n + %s)' % self.expr(x, t, 'Integer') if to == 'Integer' else 'WORDS.stream().limit(2).map(w -> w + %s)' % self.expr(x, t, 'String')])), to
        if c == 11: return s + '.distinct()', t
        if c == 12: return (s + '.sorted()', t) if isinstance(t, str) and t in COMPARABLE else (s + '.sorted(%s)' % self.comparator(t), t)
        if c in (13, 14): return s + '.sorted(%s)' % self.comparator(t), t
        if c == 15: return s + '.limit(%d)' % pick([0, 1, 2, 3, 9]), t
        if c == 16: return s + '.skip(%d)' % pick([0, 1, 2, 9]), t
        if c == 17 and self.log: x = self.v(); return s + pick(['.peek(%s -> G.log.append("p").append(%s))' % (x, x), '.peek(G.log::append)']), t
        if c == 18: return s + pick(['.takeWhile(%s)', '.dropWhile(%s)']) % self.pred(t), t
        if c == 19 and not self.log:
            to = pick(['String', 'Integer']); x = self.v()
            return s + '.<%s>mapMulti((%s, out) -> { if (%s) { out.accept(%s); } out.accept(%s); })' % (to, x, self.test(x, t), self.expr(x, t, to), self.expr(x, t, to)), to
        if c == 20 and not self.log:
            g = R.randrange(5)
            if g == 0: return s + '.gather(Gatherers.windowFixed(%d))' % pick([1, 2, 3]), ('List', t)
            if g == 1: return s + '.gather(Gatherers.windowSliding(%d))' % pick([1, 2, 3]), ('List', t)
            if g == 2: return s + '.gather(Gatherers.fold(() -> "", (a, b) -> a + b))', 'String'
            if g == 3: return s + '.gather(Gatherers.scan(() -> 0, (a, b) -> a + %s))' % self.expr('b', t, 'Integer'), 'Integer'
            return s + '.gather(Gatherer.ofSequential(() -> new int[1], (st, e, down) -> { st[0]++; return down.push(st[0] + ":" + e); }))', 'String'
        if c == 21 and t == 'Integer': return s + pick(['.flatMapToInt(n -> IntStream.range(0, Math.floorMod(n, 4)))', '.mapToInt(Integer::intValue)', '.mapToInt(n -> n)']), 'IntStream'
        if c == 22 and t == 'String': return s + pick(['.flatMapToInt(String::chars)', '.flatMap(w -> w.chars().mapToObj(ch -> (char) ch))', '.map(w -> w.split(""))']), None
        if c == 23: return s + '.map(%s)' % self.fn(t, t if isinstance(t, str) and t != 'Character' else 'String'), t if isinstance(t, str) and t != 'Character' else 'String'
        return s, t
    # ---- collectors: (text, result type or None where it is not needed)
    def collector(self, t, d=0):
        c = R.randrange(30)
        key = pick(['String', 'Integer', 'City', 'Boolean'])
        hashed = key if key != 'City' else 'String'
        if d > 2 or c < 3: return pick(['Collectors.toList()', 'Collectors.toList()', 'Collectors.toUnmodifiableList()', 'Collectors.toCollection(ArrayList::new)', 'Collectors.toCollection(LinkedList::new)']), ('List', t)
        if c == 3: return pick((['Collectors.toSet()', 'Collectors.toCollection(HashSet::new)'] if stable(t) else []) + ['Collectors.toCollection(LinkedHashSet::new)'] + (['Collectors.toCollection(TreeSet::new)', 'Collectors.toCollection(() -> new TreeSet<>(Comparator.reverseOrder()))'] if isinstance(t, str) and t in COMPARABLE else [])), ('Set', t)
        if c == 4: return 'Collectors.counting()', 'Long'
        if c == 5: return pick(['Collectors.summingInt(%s)' % self.fn(t, 'Integer', False)]), 'Integer'
        if c == 6: return pick(['Collectors.averagingInt(%s)' % self.fn(t, 'Integer', False), 'Collectors.averagingDouble(%s)' % self.fn(t, 'Double', False), 'Collectors.summingDouble(%s)' % self.fn(t, 'Double', False)]), 'Double'
        if c == 7: return 'Collectors.summingLong(%s)' % self.fn(t, 'Long', False), 'Long'
        if c == 8: return pick(['Collectors.maxBy(%s)', 'Collectors.minBy(%s)']) % self.comparator(t), ('Optional', t)
        if c in (9, 10):
            if t == 'String' or d == 0 and False: return pick(['Collectors.joining()', 'Collectors.joining(",")', 'Collectors.joining(", ", "[", "]")']), 'String'
            return 'Collectors.mapping(%s, %s)' % (self.fn(t, 'String'), pick(['Collectors.joining("/")', 'Collectors.joining(", ", "{", "}")'])), 'String'
        if c in (11, 12):
            to = pick(self.TO); s, r = self.collector(to, d + 1); return 'Collectors.mapping(%s, %s)' % (self.fn(t, to), s), r
        if c == 13: s, r = self.collector(t, d + 1); return 'Collectors.filtering(%s, %s)' % (self.pred(t), s), r
        if c == 14:
            to = pick(['String', 'Integer']); x = self.v(); s, r = self.collector(to, d + 1)
            return 'Collectors.flatMapping(%s -> Stream.of(%s, %s), %s)' % (x, self.expr(x, t, to), self.expr(x, t, to), s), r
        if c == 15:
            s, r = self.collector(t, d + 1)
            x = self.v()
            if isinstance(r, tuple) and r[0] in ('List', 'Set'): return 'Collectors.collectingAndThen(%s, %s)' % (s, pick(['%s -> %s.size()' % (x, x), 'l -> l.isEmpty() ? -1 : l.iterator().next().hashCode() & 1'] + (['List::size'] if r[0] == 'List' else ['Set::size']))), 'Integer'
            if isinstance(r, tuple) and r[0] == 'Optional': return 'Collectors.collectingAndThen(%s, %s)' % (s, pick(['o -> o.map(%s).orElse("none")' % self.fn(r[1], 'String'), 'Optional::isPresent'])), None
            return 'Collectors.collectingAndThen(%s, %s -> "=" + %s)' % (s, x, x), 'String'
        if c == 16:
            a, ra = self.collector(t, d + 1); b, rb = self.collector(t, d + 1)
            return 'Collectors.teeing(%s, %s, (a, b) -> %s)' % (a, b, pick(['a + "|" + b', '"" + b + a'])), 'String'
        if c == 17: return pick(['Collectors.reducing(0, %s, Integer::sum)' % self.fn(t, 'Integer', False), 'Collectors.reducing("", %s, String::concat)' % self.fn(t, 'String', False), 'Collectors.reducing(0, %s, (a, b) -> a * 2 + b)' % self.fn(t, 'Integer')]), None
        if c == 18: return pick(['Collectors.partitioningBy(%s)' % self.pred(t)]), ('Map', 'Boolean', ('List', t))
        if c == 19: s, r = self.collector(t, d + 1); return 'Collectors.partitioningBy(%s, %s)' % (self.pred(t), s), ('Map', 'Boolean', r) if r else None
        if c == 20: return 'Collectors.groupingBy(%s)' % self.fn(t, hashed), ('Map', hashed, ('List', t))
        if c in (21, 22, 23): s, r = self.collector(t, d + 1); return 'Collectors.groupingBy(%s, %s)' % (self.fn(t, hashed), s), ('Map', hashed, r) if r else None
        if c in (24, 25): s, r = self.collector(t, d + 1); return 'Collectors.groupingBy(%s, %s, %s)' % (self.fn(t, key), pick(['TreeMap::new', 'TreeMap::new', 'LinkedHashMap::new', '() -> new TreeMap<>(Comparator.reverseOrder())'] + (['() -> new EnumMap<>(City.class)'] if key == 'City' else [])), s), ('Map', key, r) if r else None
        v = pick(['String', 'Integer', 'Double'])
        if c == 26: return 'Collectors.toMap(%s, %s)' % (self.fn(t, pick(['String', hashed])), self.fn(t, v)), None
        if c == 27: return 'Collectors.toMap(%s, %s, %s)' % (self.fn(t, hashed), self.fn(t, v), pick(['(a, b) -> a', '(a, b) -> b', '(a, b) -> a + b'])), ('Map', hashed, v)
        if c == 28: return 'Collectors.toMap(%s, %s, %s, %s)' % (self.fn(t, key), self.fn(t, v), pick(['(a, b) -> b', '(a, b) -> a + b']), pick(['TreeMap::new', 'LinkedHashMap::new'])), ('Map', key, v)
        return 'Collectors.summarizingInt(%s)' % self.fn(t, 'Integer', False), 'IntSummaryStatistics'
    def follow(self, s, r):
        """something done with a collector's result"""
        if not isinstance(r, tuple) or r is None: return s, r
        if r[0] == 'Map' and chance(0.4):
            e = ('Entry', r[1], r[2])
            q, t = s + '.entrySet().stream()', e
            if chance(0.6) and r[1] in COMPARABLE: q += '.sorted(%s)' % self.comparator(e)
            x = self.v()
            return q + pick(['.map(%s -> %s.getKey() + ":" + %s.getValue()).collect(Collectors.joining(";"))' % (x, x, x), '.map(Map.Entry::getValue).toList()', '.map(Object::toString).collect(Collectors.joining())', '.toList()', '.filter(%s -> %s.getKey() != null).count()' % (x, x)]), None
        if r[0] in ('List', 'Set') and chance(0.3): return s + pick(['.size()', '.isEmpty()', '.stream().map(String::valueOf).collect(Collectors.joining("+"))', '.stream().limit(2).toList()']), None
        if r[0] == 'Optional' and chance(0.6): x = self.v(); return s + pick(['.isPresent()', '.map(%s).orElse("no")' % self.fn(r[1], 'String'), '.filter(%s).isEmpty()' % self.pred(r[1]), '.map(%s -> %s).orElseGet(() -> "none")' % (x, self.expr(x, r[1], 'String')), '.orElseThrow()']), None
        return s, r
    def terminal(self, s, t):
        c = R.randrange(24)
        if t is None: return s + pick(['.count()'] if '.split("")' in s[-20:] else ['.count()', '.limit(3).toArray().length']), None
        if t in NUM:
            return s + pick(['.sum()', '.average()', '.max()', '.min()', '.count()', '.summaryStatistics()', '.boxed().toList()', '.boxed().collect(%s)' % self.collector(BOXED[NUM[t]])[0], '.reduce((a, b) -> a * 2 + b)', '.reduce(1, (a, b) -> a * 2 + b)', '.anyMatch(n -> n > 3)', '.allMatch(n -> n > 0)', '.noneMatch(n -> n == 2)', '.findFirst()',
                '.mapToObj(n -> "" + n).collect(Collectors.joining(","))', '.collect(StringBuilder::new, (b, n) -> b.append(n).append(\' \'), StringBuilder::append)', '.max().getAs%s()' % {'int': 'Int', 'long': 'Long', 'double': 'Double'}[NUM[t]], '.average().orElse(-1)']), None
        if c < 9: r, rt = self.collector(t); return self.follow(s + '.collect(%s)' % r, rt)
        if c < 12: return self.follow(s + '.toList()', ('List', t))
        if c == 12: return s + '.count()', None
        if c == 13: return s + pick(['.anyMatch(%s)', '.allMatch(%s)', '.noneMatch(%s)']) % self.pred(t), None
        if c == 14: return self.follow(s + pick(['.findFirst()', '.findAny()']), ('Optional', t))
        if c == 15: return self.follow(s + pick(['.max(%s)', '.min(%s)']) % self.comparator(t), ('Optional', t))
        if c == 16: return 'Arrays.toString(%s.toArray(%s))' % (s, pick(['', '%s[]::new' % t if isinstance(t, str) else '', 'Object[]::new'])), None
        if c == 17:
            x, a = self.v(), self.v('a')
            return s + pick(['.reduce(0, (%s, %s) -> %s + %s, Integer::sum)' % (a, x, a, self.expr(x, t, 'Integer')), '.reduce("", (%s, %s) -> %s + %s, String::concat)' % (a, x, a, self.expr(x, t, 'String')), '.map(%s).reduce((a, b) -> a + "," + b)' % self.fn(t, 'String'), '.map(%s).reduce(0, Integer::sum)' % self.fn(t, 'Integer'), '.map(%s).reduce(Integer::max)' % self.fn(t, 'Integer')]), None
        if c == 18: x = self.v(); return s + pick(['.mapToInt(%s -> %s).sum()' % (x, self.expr(x, t, 'Integer')), '.mapToDouble(%s -> %s).max()' % (x, self.expr(x, t, 'Double')), '.mapToInt(%s -> %s).summaryStatistics()' % (x, self.expr(x, t, 'Integer'))]), None
        if c == 19: return s + '.collect(ArrayList::new, ArrayList::add, ArrayList::addAll)', None
        if c == 20: return 'G.each(%s.iterator())' % s, None
        if c == 21: return 'G.all(%s)' % s, None
        r, rt = self.collector(t); return self.follow(s + '.collect(%s)' % r, rt)
    def one(self, i):
        self.log = chance(0.3)
        s, t = self.source()
        for _ in range(pick([0, 1, 1, 2, 2, 3, 4])):
            if t is None: break
            s, t = self.stage(s, t)
        e, r = self.terminal(s, t)
        form = R.randrange(4)
        if form == 0 and r and 'IntSummary' not in str(r): body = '%s r = %s;\n        return "" + r;' % (text(r), e)
        elif form == 1: body = 'return "" + %s;' % e
        elif form == 2: body = 'return String.valueOf(%s);' % e
        else: body = 'var r = %s;\n        return r + "";' % e
        return '    //<<%d\n    static String t%d() {\n        %s\n    }\n    //>>%d' % (i, i, body, i)
def program(n, tests):
    g = Gen()
    names = R.sample(['Ann', 'Bob', 'Cy', 'Dee', 'Eve', 'Flo', 'Gus', 'Hal', 'Ann', 'bob'], 7)
    people = ', '.join('new P("%s", %d, City.%s, %s)' % (m, pick([19, 25, 30, 31, 42, 42, 58]), pick(['TOKYO', 'OSAKA', 'KYOTO']), pick(['1.5', '2.5', '10.0', '0.1'])) for m in names)
    o = ['import java.util.*;', 'import java.util.function.*;', 'import java.util.regex.*;', 'import java.util.stream.*;', 'public class St%d {' % n,
        '    enum City { TOKYO, OSAKA, KYOTO }', '    record P(String name, int age, City town, double pay) { String city() { return town.name().toLowerCase(); } }',
        '    static final List<P> PEOPLE = List.of(%s);' % people,
        '    static final List<String> WORDS = List.of(%s);' % ', '.join('"%s"' % w for w in R.sample(['banana', 'apple', 'kiwi', 'fig', 'Apple', 'cherry', 'fig', 'date', '', 'b', 'aa', ' x '], 7)),
        '    static final List<Integer> NUMS = List.of(%s);' % ', '.join(str(pick([0, 1, 2, 3, 3, 4, 5, 8, 13, -1, 21])) for _ in range(7)),
        '    static final Map<String, Integer> COUNTS = new TreeMap<>(Map.of("one", 1, "two", 2, "three", 3, "deux", 2));',
        '    static class G { static StringBuilder log = new StringBuilder();',
        '        static String each(Iterator<?> it) { String s = "it"; while (it.hasNext()) s += " " + it.next(); return s; }',
        '        static String all(Stream<?> st) { StringBuilder sb = new StringBuilder("all"); st.forEachOrdered(x -> sb.append(\' \').append(x)); return sb.toString(); }',
        '        static void run(int n, Supplier<String> t) { log.setLength(0); String r; try { r = t.get(); } catch (RuntimeException e) { r = e.getClass().getName() + (e instanceof NullPointerException ? "" : " " + e.getMessage()); } System.out.println("t" + n + " " + r + (log.length() > 0 ? " log " + log : "")); }',
        '    }']
    for i in range(tests): o.append(g.one(i))
    o.append('    public static void main(String[] args) {')
    o += ['        G.run(%d, St%d::t%d); //==%d' % (i, n, i, i) for i in range(tests)]
    o += ['    }', '}']
    return 'St%d' % n, '\n'.join(o)
if __name__ == '__main__':
    seed, programs, tests, out = int(sys.argv[1]), int(sys.argv[2]), int(sys.argv[3]), sys.argv[4]
    R.seed(seed)
    with open(out, 'w') as f:
        for n in range(programs):
            name, src = program(n, tests)
            f.write('//// %s\n%s\n' % (name, src))
