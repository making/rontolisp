# matching.py SEED PROGRAMS TESTS OUT: what is written around patterns -- constants beside patterns, scopes a test leaves behind, bindings captured
# and assigned, generic methods, arrays and collections, exceptions, records' own members, nested switches -- over the types of patterns.py
import sys
import patterns
from patterns import R, pick, chance, Program, PRIM, BOX
class Around(Program):
    def values(self, t, n): return [self.value(t) for _ in range(n)]
    def calls(self, i, T, vals):
        return '\n'.join('        try { G.out("t%d.%d " + t%d(%s)); } catch (RuntimeException e) { G.out("t%d.%d " + G.said(e)); }' % (i, j, i, x if x != 'null' else '(%s) null' % T, i, j) for j, x in enumerate(vals))
    def pattern(self, t):
        p, b = self.some(t)
        if p == '_' or p.startswith('var ') : x = self.fresh(); return '%s %s' % (self.u.text(t) if isinstance(t, str) else self.u.text(t), x), [(x, t)]
        return p, b
    def one(self, i):
        u = self.u
        f = R.randrange(22)
        s0 = pick(u.names); S = u.text(s0)
        if f == 0:
            t = pick(['String', 'Integer', 'Character'] + list(u.enums) * 2)
            const = {'String': ['"a"', '"ab"', '"abc"', '""', '"zz"'], 'Integer': ['0', '1', '2', '-1', '42'], 'Character': ["'a'", "'b'", "'Z'"]}.get(t) or u.enums[t]
            const = R.sample(const, len(const))
            cases = []
            while const and chance(0.8):
                k = min(len(const), pick([1, 1, 2, 3])); cases.append('case ' + ', '.join((t + '.' if t in u.enums and chance(0.3) else '') + c for c in const[:k])); const = const[k:]
                if chance(0.5): x = self.fresh(); cases.append('case %s %s when %s' % (t, x, self.test([(x, t)])))
            x = self.fresh()
            cases.append(pick(['case %s %s' % (t, x), 'default', 'case null, default']))
            if chance(0.3) and 'null' not in cases[-1]: cases.insert(R.randrange(len(cases) + 1), 'case null')
            colon = chance(0.4)
            src = 'static String t%d(%s v) {\n        %sswitch (v) {\n            %s\n        }%s\n    }' % (i, t, 'return ' if not colon else 'String r = "";\n        ',
                '\n            '.join('%s%s' % (c, ' -> "k%d" + v;' % j if not colon else ': r += "k%d"; %s' % (j, pick(['break;', 'break;', 'return r + v;', ''] if not c.startswith('case ' + t + ' ') and not (j + 1 < len(cases) and cases[j + 1].startswith('case ' + t + ' ')) else ['break;']))) for j, c in enumerate(cases)), ';' if not colon else '\n        return r + "after";')
            T = t; vals = self.values(t, 7) + ['null']
        elif f == 1:
            p, b = self.pattern('Object')
            g = ' && ' + self.test(b) if chance(0.5) else ''
            src = 'static String t%d(Object... v) {\n        int i = 0;\n        Object o = v[0];\n        while (!(o instanceof %s%s)) {\n            i++;\n            if (i == v.length) { return "none"; }\n            o = v[i];\n        }\n        return i + %s;\n    }' % (i, p, g, self.show(b, 'w'))
            T = 'Object'; vals = [', '.join(self.values('Object', 5)) for _ in range(5)]
        elif f == 2:
            p, b = self.pattern('Object')
            src = 'static String t%d(Object... v) {\n        String r = "";\n        for (int i = 0; i < v.length && v[i] instanceof %s; i++) {\n            r += %s;\n        }\n        for (Object o : v) { r += o instanceof %s ? %s : "."; }\n        return r;\n    }' % (i, p, self.show(b, 'f'), self.renamed(p, b)[0], self.show(self.renamed(p, b)[1], 'c'))
            T = 'Object'; vals = [', '.join(self.values('Object', 5)) for _ in range(5)]
        elif f == 3:
            p, b = self.pattern(s0)
            src = 'static String t%d(%s v) {\n        if (!(v instanceof %s)) { throw new IllegalArgumentException("not " + v); }\n        java.util.function.Supplier<String> s = () -> %s;\n        Object o = new Object() { public String toString() { return "anon" + %s; } };\n        class Lo%d { String say(int n) { return n + %s; } }\n        return s.get() + o + new Lo%d().say(3);\n    }' % (i, S, p, self.show(b, 's'), self.show(b, 'a'), i, self.show(b, 'l'), i)
            T = S; vals = self.values(s0, 7)
        elif f == 4:
            t, change = pick([('Integer', '%s = %s + 1;'), ('String', '%s = %s + "!";'), ('Integer', '%s += 5; hits += %s;'), ('Character', '%s++; hits += %s;'), ('Long', '%s = -%s;')])
            x = self.fresh()
            src = 'static String t%d(Object v) {\n        if (v instanceof %s %s && %s != null) { %s return "" + %s + v; }\n        return switch (v) { case %s y -> { y = null; yield "never" + y; } case null -> "null"; default -> "other"; };\n    }' % (i, t, x, x, change.replace('%s', x), x, pick(['Double', 'Boolean', 'Number']))
            T = 'Object'; vals = self.values('Object', 8)
        elif f == 5:
            src = 'static <T extends %s> String t%d(T v) {\n        return switch (v) {\n            %s\n        };\n    }' % (S, i, self.switch(s0, 'v', pick(['arrow', 'colon'])))
            T = S; vals = self.values(s0, 8)
        elif f == 6:
            vals = ['new int[] {1, 2}', 'new int[0]', 'new String[] {"a", null}', 'new Object[] {1, "b"}', 'List.of(1, 2)', 'new ArrayList<>()', 'Map.of("k", 1)', 'new TreeMap<>()', 'Optional.of("o")', 'Optional.empty()', 'new StringBuilder("sb")', 'Set.of(3)', 'new long[] {5L}', 'new int[][] {{1}, {2, 3}}', 'null', '"text"', '7', "'c'", 'new double[] {1.5}']
            arms = ['int[] a when a.length > 1 -> "ints " + a[0] + a.length', 'int[] a -> "ints" + a.length', 'String[] a -> "strings" + String.join("-", Arrays.asList(a))', 'List<?> l when !l.isEmpty() -> "list " + l.get(0) + l.size()', 'Collection<?> c -> "collection " + c.size()', 'Map<?, ?> m when m.containsKey("k") -> "map " + m.get("k")', 'SortedMap<?, ?> m -> "sorted " + m.isEmpty()', 'Map<?, ?> m -> "map"', 'Optional<?> o when o.isPresent() -> "some " + o.get()', 'Optional<?> _ -> "optional"', 'CharSequence c -> "chars " + c.length()', 'int[][] a -> "table " + a[1].length', 'long[] a -> "longs " + a[0]', 'Number n when n.intValue() > 3 -> "big " + n', 'Object[] a -> "objects " + a.length', 'double[] a -> "doubles " + a[0]', 'Comparable<?> c -> "comparable " + c', 'Iterable<?> c -> "iterable"', 'Runnable r -> "runs"']
            arms = [a for a in arms if chance(0.7)]
            if chance(0.5): R.shuffle(arms)
            src = 'static String t%d(Object v) {\n        return switch (v) {\n            %s\n            %s\n        };\n    }' % (i, '\n            '.join('case ' + a + ';' for a in arms), pick(['case null, default -> "else";', 'default -> "else";', 'case Object o -> "object";']))
            T = 'Object'
        elif f == 7:
            kinds = ['IllegalArgumentException', 'NumberFormatException', 'IllegalStateException', 'ArithmeticException', 'IndexOutOfBoundsException', 'NullPointerException', 'ClassCastException', 'UnsupportedOperationException', 'RuntimeException', 'NoSuchElementException']
            acts = ['Integer.parseInt("x1")', '1 / (hits - hits)', 'new int[1][3].length + new int[1][1][hits < 0 ? 0 : 5 - 5].length + "abc".charAt(9)', '((String) (Object) 4).length()', 'List.of(1).get(0) + List.of().get(0).hashCode()', 'new ArrayDeque<Integer>().pop()', 'Optional.<Integer>empty().get()', 'Objects.requireNonNull((Integer) null, "asked")', 'new ArrayList<Integer>(List.of(1)).get(4)', 'Collections.<Integer>emptyList().iterator().next()', 'new int[3].length']
            ks = R.sample(kinds, pick([2, 3, 4]))
            src = 'static String t%d(int v) {\n        try {\n            int r = switch (v) { %s default -> 0; };\n            return "r" + r;\n        } catch (RuntimeException e) {\n            return switch (e) {\n                %s\n                default -> "other " + e.getClass().getSimpleName();\n            };\n        }\n    }' % (i, ' '.join('case %d -> %s;' % (j, a) for j, a in enumerate(acts)), '\n                '.join('case %s x%s -> "%s" + (x.getMessage() == null);' % (k, ' when x.getMessage() != null' if chance(0.3) else '', k) for k in ks))
            T = 'int'; vals = [str(j) for j in range(len(acts))]
        elif f in (8, 9):
            r = pick(list(u.records) + [u.generictype(), ('Pair', ('Integer', 'String')), ('Box', ('String',))])
            while not u.isrecord(r): r = pick(list(u.records))
            a, b, c = self.made(r, 1), self.made(r, 1), self.made(r, 1)
            T = u.text(r)
            src = 'static String t%d(%s v, %s w) {\n        Set<%s> s = new HashSet<>(Arrays.asList(v, w, v));\n        Map<Object, String> m = new HashMap<>();\n        m.put(v, "v"); m.put(w, "w");\n        return v + " " + v.equals(w) + (v.hashCode() == w.hashCode()) + " " + s.size() + s.contains(w) + m.get(v) + m.size() + " " + Objects.equals(v, null) + v.equals("s")%s;\n    }' % (i, T, T, T, ''.join(' + " " + v.%s()' % x for x, _ in u.components(r)))
            vals = ['%s, %s' % (x, y) for x in (a, b) for y in (a, b, c)]
        elif f == 10:
            p, b = self.pattern(s0)
            g = self.test(b)
            src = 'static String t%d(%s v) {\n        if (!(v instanceof %s) || %s) { return "early"; }\n        String r = %s;\n        if (v != null && !(v instanceof %s && !(%s))) { r += "never"; }\n        return r;\n    }' % (i, S, p, g, self.show(b, 'o'), self.renamed(p, b)[0], self.regard(g, b))
            T = S; vals = self.values(s0, 8)
        elif f == 11:
            p, b = self.pattern(s0)
            src = 'static String t%d(%s v) {\n        return switch (v) {\n            case %s when switch (hits %% 2) { case 0 -> %s; default -> true; } -> %s;\n            case null -> "null";\n            default -> switch (v) {\n            %s\n            };\n        };\n    }' % (i, S, p, self.test(b), self.show(b, 'g'), self.switch(s0, 'v', 'arrow'))
            T = S; vals = self.values(s0, 8)
        elif f == 12:
            t = ('Pair', (pick(u.names), pick(u.names)))
            T = u.text(t)
            ls = self.cover(t)
            for _ in range(20):
                if len(ls) < 2: ls = self.cover(t)
            src = 'static String t%d(%s v) {\n        return switch (v) {\n            %s\n        };\n    }' % (i, T, '\n            '.join('case %s -> %s;' % (p, self.show(b, 'p%d' % j)) for j, (p, b) in enumerate(ls)))
            vals = self.values(t, 9)
        elif f == 13:
            src = '''static String t%d(Object v) {
        record Num<N extends Number & Comparable<N>>(N n, int... rest) { Num { if (rest.length > 2) { throw new IllegalArgumentException("rest " + rest.length); } } int sum() { int s = n.intValue(); for (int r : rest) s += r; return s; } static Num<Integer> of(int n) { return new Num<>(n, n, n); } }
        record Fn(java.util.function.Function<Integer, Integer> f, String name) { Fn(java.util.function.Function<Integer, Integer> f) { this(f, "fn"); } @Override public String toString() { return name; } }
        enum Mode { ON { @Override String say() { return "on!"; } }, OFF; String say() { return name().toLowerCase(); } }
        Object o = v instanceof Integer n ? n %% 3 == 0 ? new Num<>(n, 1, 2) : n %% 3 == 1 ? new Fn(x -> x * n) : Mode.values()[n & 1] : v instanceof String s ? new Num<Double>((double) s.length()) : Num.of(4);
        return switch (o) {
            case Num<?>(Integer n, int[] rest) when rest.length > 1 -> "num" + (n + rest[1]);
            case Num<?>(var n, int[] rest) -> "n" + n.doubleValue() + rest.length + %s;
            case Fn(var f, var name) when name.length() == 2 -> name + f.apply(3) + o;
            case Mode m -> m.say() + m;
            default -> "d";
        };
    }''' % (i, pick(['((Num<?>) o).sum()', 'n.intValue()', 'o.equals(o)']))
            T = 'Object'; vals = ['3', '0', '1', '4', '7', '2', '5', '"abc"', 'null', '1.5']
        elif f == 14:
            src = '''static String t%d(int v) {
        Map<String, Integer> m = new TreeMap<>(Map.of("a", v, "bb", v * 2, "ccc", 3));
        List<Pair<String, Integer>> ps = new ArrayList<>();
        for (Map.Entry<String, Integer> e : m.entrySet()) ps.add(new Pair<>(e.getKey(), e.getValue()));
        ps.add(new Pair<>(null, null));
        ps.add(null);
        String r = "";
        for (Pair<String, Integer> p : ps) {
            if (p instanceof Pair(String k, Integer n) && n != null && n %s %d) { r += k + n; continue; }
            if (p instanceof Pair<String, Integer>(var k, _) && k != null) { r += "[" + k.toUpperCase() + "]"; }
            else { r += p == null ? "-" : p; }
        }
        return r;
    }''' % (i, pick(['>', '<', '==']), R.randrange(5))
            T = 'int'; vals = ['0', '1', '2', '3']
        elif f == 15:
            n = i
            src = '''static abstract sealed class Ab%d permits Ax%d, Ay%d { final int id; protected String tag = "ab"; Ab%d(int id) { this.id = id; } abstract int size(); int twice() { return size() * 2; } }
    static final class Ax%d extends Ab%d { Ax%d(int id) { super(id); tag += "x"; } int size() { return id; } }
    static non-sealed static_ class Ay%d extends Ab%d { final List<Ab%d> parts = new ArrayList<>(); Ay%d(Ab%d... ps) { super(ps.length); parts.addAll(List.of(ps)); } int size() { int s = 0; for (Ab%d p : parts) s += p.size(); return s; } }
    static String t%d(Ab%d v) {
        return switch (v) {
            case Ax%d x when x.id > %d -> "big" + x.twice() + x.tag;
            case Ax%d x -> "x" + x.id;
            case Ay%d y when y.parts.isEmpty() -> "empty" + y.id;
            case Ay%d y -> { String s = "y("; for (Ab%d p : y.parts) s += t%d(p) + ","; yield s + ")" + y.size() + y.tag; }
        };
    }''' .replace('static_ ', '').replace('%d ->', '%d ->') % ((n,) * 16 + (R.randrange(4),) + (n,) * 5)
            T = 'Ab%d' % n; vals = [x.replace('#', str(n)) for x in ['new Ax#(1)', 'new Ax#(5)', 'new Ay#()', 'new Ay#(new Ax#(2), new Ay#(new Ax#(3)))', 'new Ay#(new Ax#(4)) { int size() { return 99; } }', 'null']]
        elif f == 16:
            p, b = self.pattern(s0); q, c = self.pattern(s0)
            src = 'static String t%d(%s v) {\n        boolean both = v instanceof %s && v instanceof %s;\n        var r = v instanceof %s ? %s : v instanceof %s ? %s : (Object) v;\n        return both + ":" + r;\n    }' % (i, S, p, q, self.renamed(p, b)[0], self.show(self.renamed(p, b)[1], 'r'), self.renamed(q, c)[0], self.show(self.renamed(q, c)[1], 'q'))
            T = S; vals = self.values(s0, 8)
        elif f == 17:
            src = '''static int depth%d(Tree<%s> t) { return switch (t) { case Leaf<%s> _ -> 1; case Node<%s>(var l, var r) -> 1 + Math.max(depth%d(l), depth%d(r)); }; }
    static String t%d(Tree<%s> v) {
        StringBuilder sb = new StringBuilder();
        Deque<Tree<%s>> todo = new ArrayDeque<>();
        if (v != null) todo.push(v);
        while (!todo.isEmpty()) {
            switch (todo.pop()) {
                case Leaf(var x) when x == null -> sb.append("null;");
                case Leaf(%s x) -> sb.append(x).append(';');
                case Node(Leaf<%s> l, var r) -> { sb.append('<'); if (r != null) todo.push(r); todo.push(l); }
                case Node(var l, var r) -> { sb.append('('); if (r != null) todo.push(r); if (l != null) todo.push(l); }
            }
        }
        return sb.toString() + depth%d(v);
    }'''
            e = pick(['Integer', 'String', s0]); src = src % (i, e, e, e, i, i, i, e, e, e, e, i)
            t = ('Tree', (e,)); T = u.text(t); vals = self.values(t, 7)
        elif f == 18:
            t = pick(u.names); q = pick(u.names)
            src = 'static String t%d(%s v) {\n        List<%s> l = new ArrayList<>(); l.add(v); l.add(%s); l.add(null);\n        return l.stream().map(z -> switch (z) {\n            %s\n        }).toList() + " " + l.stream().filter(z -> z instanceof %s).count() + l.stream().filter(%s.class::isInstance).map(%s.class::cast).toList();\n    }' % (i, t, t, self.value(t, 1), self.switch(t, 'z', 'arrow'), pick(list(u.records)), 'Object', t)
            T = t; vals = self.values(t, 7)
        elif f == 19:
            p, b = self.pattern(s0)
            x = self.fresh()
            src = 'static String t%d(%s v) {\n        String r = "";\n        do {\n            if (v instanceof %s) { r += %s; } else { r += "no"; break; }\n            if (r.length() > %d) { break; }\n            v = %s;\n        } while (v instanceof %s);\n        return r + v;\n    }' % (i, S, p, self.show(b, 'd'), pick([5, 20, 60]), self.value(s0, 1), pick(list(u.records) + ['Object ' + x]))
            T = S; vals = self.values(s0, 8)
        elif f == 20:
            src = 'static int t%d(%s v) {\n        int n = 0;\n        outer:\n        for (%s w : Arrays.asList(v, %s, v, null, %s)) {\n            switch (w) {\n                %s\n            }\n            n += 1000;\n        }\n        return n;\n    }'
            ls = [x for x in self.labels(s0, False)]
            arms = ['case %s%s -> %s' % (p, ' when ' + g if g else '', pick(['n++;', '{ n += 10; continue outer; }', '{ n += 100; break outer; }', '{ if (n > 5) break; n += 7; }', 'n += hits > 0 ? 1 : 2;', 'throw new IllegalStateException("n" + n);'])) for p, b, g in ls]
            src = src % (i, S, S, self.value(s0, 1), self.value(s0, 1), '\n                '.join(arms + [pick(['case null -> n += 3;\n                default -> { }', 'case null, default -> n--;', 'default -> { continue; }'])]))
            T = S; vals = self.values(s0, 7)
        else:
            r = pick(list(u.records)); cs = u.components(r)
            while not cs and any(u.records.values()): r = pick(list(u.records)); cs = u.components(r)
            nums = [c for c, t in cs if t in ('int', 'long', 'double', 'byte', 'short', 'float', 'char')]
            key = pick(['Comparator.comparing((%s x) -> String.valueOf(x))' % r] + ['Comparator.comparing(%s::%s)' % (r, c) for c in nums] + ['Comparator.comparing(%s::%s, Comparator.reverseOrder())' % (r, c) for c in nums])
            src = 'static String t%d(%s v, %s w) {\n        List<%s> l = new ArrayList<>(List.of(v, w, %s));\n        l.sort(%s.thenComparing(x -> x.toString()));\n        return l + " " + l.indexOf(w) + l.stream().distinct().count() + new TreeSet<>(Comparator.comparing(%s::toString)) {{ addAll(l); }}.size();\n    }' % (i, r, r, r, self.made(r, 1), key, r)
            T = r; vals = ['%s, %s' % (self.made(r, 1), self.made(r, 1)) for _ in range(5)]
        return '    //<<%d\n    %s\n    static void r%d() {\n%s\n    }\n    //>>%d' % (i, src, i, self.calls(i, T, vals), i)
    def regard(self, g, b):
        import re
        for x, _ in b: g = re.sub(r'\b%s\b' % x, x + 'b', g)
        return g
    def source(self, tests):
        name, text = super().source(tests)
        return name.replace('Pt', 'Mt'), text.replace('class Pt', 'class Mt', 1)
if __name__ == '__main__':
    seed, programs, tests, out = int(sys.argv[1]), int(sys.argv[2]), int(sys.argv[3]), sys.argv[4]
    R.seed(seed)
    with open(out, 'w') as f:
        for n in range(programs):
            name, text = Around(n).source(tests)
            f.write('//// %s\n%s\n' % (name, text))
