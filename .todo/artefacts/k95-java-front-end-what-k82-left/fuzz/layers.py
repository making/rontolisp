# layers.py SEED PROGRAMS TESTS OUT: small frameworks of several packages -- generic abstract classes with hooks a class of another package fills in, calls through super
# and protected members from lambdas, method references, member, local and anonymous classes, builders of their own type, constants in switch labels, resources,
# sealed types, singletons and the order they are made in; a batch for Four.java ("//== path" before each file, -Dtidy=true)
import random, sys
R = random.Random(0)
def pick(a): return R.choice(a)
def chance(p): return R.random() < p
TY = {'String': ['"s" + n', 'String.valueOf(n)', '"ab".repeat(n)', 'tag + n'], 'Integer': ['n', 'n * 7', 'count + n', 'tag.length()'], 'Pair': ['new Pair("p", n)', 'Pair.of(n)', 'new Pair(tag, count)'],
      'List<String>': ['List.of("l" + n)', 'new ArrayList<>(List.of(tag))', 'List.of()'], 'Long': ['n * 5000000000L', '(long) n'], 'int[]': ['new int[] {n, count}'], 'Shape': ['new Shape.Dot(n)', 'new Shape.Box(n, count)', 'Shape.NONE'], 'Mode': ['Mode.of(n)', 'Mode.FAST']}
FIX = {'String': ['t + "!"', 't.toUpperCase()', 't == null ? "none" : t', 't.substring(0, 1)'], 'Integer': ['t + 1', '-t', 't == null ? 0 : t', 't % 5'], 'Pair': ['t.with(t.n() + 1)', 'new Pair(t.k() + "x", 2)'], 'List<String>': ['t', 'new ArrayList<>(t)', 'List.of(t.toString(), "x")'],
       'Long': ['t / 3', '(long) t.intValue()'], 'int[]': ['t.clone()', 'new int[] {t.length}'], 'Shape': ['t.grow()', 't instanceof Shape.Dot d ? new Shape.Box(d.x(), 1) : t'], 'Mode': ['t.next()', 't']}
class B:
    pass
def base(i, others):
    """an abstract generic class of package core"""
    b = B(); b.i = i; b.n = 'Base%d' % i; b.k = chance(0.3)
    b.up = pick(others) if others and chance(0.4) else None
    b.acc = {m: pick(['protected ', 'protected ', 'public ']) for m in ('make', 'fix', 'before', 'after', 'label')}
    if b.up: b.acc = dict(b.up.acc); b.k = b.up.k
    b.ctor = pick(['protected', 'public', 'protected'])
    b.pre = pick(['init();', '', 'Log.say("%s" + label());' % b.n, 'this.count = first();'])
    P = '<T, K extends Comparable<K>>' if b.k else '<T>'; A = '<T, K>' if b.k else '<T>'
    b.P, b.A = P, A
    a = b.acc; o = ['package core;', 'import java.util.*;', 'import java.util.function.*;', 'import lib0.*;']
    if b.up:
        o += ['public abstract class %s%s extends %s%s {' % (b.n, P, b.up.n, b.up.A), '    %s %s(String tag) { super(tag + "%d"); %s }' % (b.ctor, b.n, i, b.pre)]
        if chance(0.6): o.append('    @Override %sT fix(T t) { Log.say("%s.fix"); return super.fix(t); }' % (a['fix'], b.n))
        if chance(0.4): o.append('    @Override %svoid before(int n) { super.before(n + 1); }' % a['before'])
        if chance(0.4): o.append('    @Override %sString label() { return "%s:" + super.label(); }' % (a['label'], b.n))
        if chance(0.3): o.append('    @Override String near(Object o) { return "%s.near" + o; }' % b.n)
        if chance(0.3): o.append('    @Override %sabstract T make(int n);' % a['make'])
    else:
        o += ['public abstract class %s%s implements Iterable<T>%s {' % (b.n, P, pick(['', ', AutoCloseable'])), '    protected final List<T> items = new ArrayList<>();', '    protected int count;', '    final String tag0;', '    protected String tag;',
            '    %s %s(String tag) { this.tag = tag; this.tag0 = tag; %s }' % (b.ctor, b.n, b.pre), '    void init() { Log.say("%s.init"); }' % b.n, '    protected int first() { return 1; }',
            '    %sabstract T make(int n);' % a['make'], '    %sT fix(T t) { return t; }' % a['fix'], '    %svoid before(int n) { count += n; }' % a['before'], '    %svoid after(T t) { Log.say("after " + %s); }' % (a['after'], pick(['show(t)', 'near(t)', 'items.size()'])),
            '    %sString label() { return tag + %s; }' % (a['label'], pick(['count', 'getClass().getSimpleName()', '"#"'])), '    public final T run(int n) { before(n); T t = fix(make(n)); items.add(t); after(t); return t; }',
            '    String near(Object o) { return "near" + Log.text(o); }', '    protected String show(Object o) { return "obj" + Log.text(o); }', '    public String show(String s) { return "str" + s; }', '    protected String show(Object... all) { return "all" + all.length; }', '    protected static String kind(int n) { return "kind" + n; }',
            '    public Iterator<T> iterator() { return new Cursor(); }', '    public void close() { Log.say("close " + label()); }',
            '    protected class Cursor implements Iterator<T> { protected int at; public boolean hasNext() { return at < items.size(); } public T next() { return items.get(at++); } protected int left() { return items.size() - at; } }',
            '    protected void fire(Hook<? super T> h) { for (T t : this) h.on(t); }', '    protected <R> List<R> all(Function<? super T, ? extends R> f) { List<R> l = new ArrayList<>(); for (T t : items) l.add(f.apply(t)); return l; }',
            '    protected interface Seen { String seen(); }', '    protected static class Note implements Seen { protected final String text; protected Note(String text) { this.text = text; } public String seen() { return "note" + text; } }']
        if b.k: o.append('    protected K key(T t) { return null; }\n    public Map<K, List<T>> groups() { Map<K, List<T>> m = new TreeMap<>(Comparator.nullsFirst(Comparator.<K>naturalOrder())); for (T t : items) m.computeIfAbsent(key(t), x -> new ArrayList<>()).add(t); return m; }')
    o.append('}')
    b.src = '\n'.join(o)
    return b
def impl(j, bases, pkg):
    """a class of another package filling one in"""
    c = B(); b = pick(bases); t = pick(list(TY)); c.b, c.t, c.n, c.pkg, c.j = b, t, 'Impl%d' % j, pkg, j
    a = b.acc; key = pick(['String', 'Integer']); c.key = key
    c.gen = chance(0.2) and '[]' not in t
    o = ['package %s;' % pkg, 'import core.*;', 'import core.%s;' % b.n, 'import java.util.*;', 'import java.util.function.*;', 'import java.util.stream.*;', 'import lib0.*;', 'import static lib0.Limits.*;' if chance(0.5) else 'import static lib0.Limits.MAX;']
    c.final = chance(0.3)
    o.append('public %sclass %s extends %s<%s%s>%s {' % ('final ' if c.final else '', c.n, b.n, t, ', ' + key if b.k else '', pick(['', ' implements Comparable<%s>' % c.n])))
    c.cmp = 'Comparable' in o[-1]
    f = chance(0.5)
    if f: o.append('    private final int step = %d;' % pick([1, 2, 3])); 
    if f: o.append('    private int seen = %s;' % pick(['5', 'Log.log("%s.seen", 4)' % c.n]))
    o.append('    public %s(String tag) { super(%s); %s }' % (c.n, pick(['tag', 'tag + "-"', 'kind(2) + tag']), pick(['', 'count++;', 'Log.say(label());', 'seen++;' if f else ''])))
    acc = lambda m: pick([a[m], 'public '])
    o.append('    @Override %s%s make(int n) { return %s; }' % (acc('make'), t, pick(TY[t])))
    if chance(0.6): o.append('    @Override %s%s fix(%s t) { %sreturn %s; }' % (acc('fix'), t, t, pick(['', 'Log.say("%s.fix"); ' % c.n, 't = super.fix(t); ']), pick(FIX[t])))
    if chance(0.4): o.append('    @Override %svoid before(int n) { %s }' % (acc('before'), pick(['super.before(n * 2);', 'count = n%s;' % (' + seen' if f else ''), 'super.before(n); Log.say("b" + count);', 'Runnable r = () -> super.before(n); r.run(); r.run();'])))
    if chance(0.4): o.append('    @Override %svoid after(%s t) { %s }' % (acc('after'), t, pick(['super.after(t);', 'Log.say(show(t) + show("x") + show(1) + show(1, 2));', 'Consumer<%s> k = super::after; k.accept(t);' % t, 'Consumer<%s> k = this::note; k.andThen(super::after).accept(t);' % t])))
    o.append('    private void note(Object o) { Log.say("note" + Log.text(o)); }')
    if chance(0.4): o.append('    @Override %sString label() { return %s; }' % (acc('label'), pick(['"%s" + super.label()' % c.n, '((Supplier<String>) super::label).get() + 1', 'tag + "/" + count'])))
    if chance(0.3): o.append('    String near(Object o) { return "%s.near"; }' % c.n)
    if chance(0.3): o.append('    void init() { Log.say("%s.init"); }' % c.n)
    if chance(0.3): o.append('    @Override protected int first() { return %s; }' % pick(['9', 'super.first() + 1', 'step' if f else '4']))
    if b.k: o.append('    @Override protected %s key(%s t) { return %s; }' % (key, t, pick({'String': ['Log.text(t).substring(0, 1)', '"k"', 'tag'], 'Integer': ['Log.text(t).length()', '1', 'count']}[key])))
    if c.cmp: o.append('    @Override public int compareTo(%s o) { return %s; }' % (c.n, pick(['Integer.compare(count, o.count)', 'tag.compareTo(o.tag)', 'items.size() - o.items.size()', 'Comparator.comparing((%s x) -> x.tag).thenComparing(x -> x.count).compare(this, o)' % c.n])))
    c.asks = []
    for q in range(pick([2, 3, 4])):
        body = pick(['StringBuilder s = new StringBuilder(); fire(t -> s.append(show(t)).append(count)); return s.toString();', 'return all(this::show).toString();', 'return all(super::show) + "" + all(x -> super.show(x));', 'class In extends Cursor { String go() { at++; return "" + left() + hasNext() + items.size(); } } return new In().go();',
            'return new Object() { String go() { count += 2; return tag + count + kind(3) + show("o"); } }.go();', 'Seen s = new Note("n") { public String seen() { return text + super.seen() + tag; } }; return s.seen();', 'Seen s = () -> tag + items.size(); return s.seen() + new Inner().told();', 'int before = count; IntStream.range(0, 2).forEach(i -> count += i); return before + "," + count;',
            'Hook<Object> h = t -> Log.say("h" + Log.text(t)); fire(h.and(t -> count++)); return "" + count;', 'String s = ""; for (%s t : this) s += Log.text(t); return s;' % t, 'return switch (count) { case MAX -> "max"; case Limits.MIN -> "min"; case Limits.MAX + 1 -> "past"; default -> "n" + count; };',
            'return switch (tag) { case Limits.NAME -> "name"; case "a", "b" -> "ab" + tag; default -> tag; };', 'return %s.super.label();' % c.n, 'return %s.this.count + new Inner().told();' % c.n, 'Function<Object, String> g = this::show; return g.apply(tag) + g.andThen(String::length).apply(count);', 'return stream().map(x -> show(x)).collect(Collectors.joining("+", kind(1), ""));',
            'try (%s o = new %s("r")) { o.count = 7; o.tag += "t"; return o.label(); }' % (c.n, c.n) if 'AutoCloseable' in b.src or b.up and 'AutoCloseable' in b.up.src else 'return tag;'])
        if 'super.label' in body and c.n + '.super' in body: body = 'return super.label();'
        o.append('    public String ask%d() { %s }' % (q, body))
    c.q = q + 1
    o.append('    private Stream<%s> stream() { return StreamSupport.stream(spliterator(), false); }' % t)
    o.append('    %sclass Inner { String told() { return "in" + %s; } }' % (pick(['', 'private ', 'public ']), pick(['count', 'tag', 'label()', 'items.size()', 'show(tag)', '%s.super.label()' % c.n if False else 'kind(count)'])))
    o.append('}'); c.src = '\n'.join(o)
    return c
FIX_FILES = {
'lib0/Log.java': '''package lib0;
import java.util.*;
public final class Log {
    private static final StringBuilder TEXT = new StringBuilder();
    private Log() { }
    public static int log(String w, int v) { TEXT.append(w).append('=').append(v).append(' '); return v; }
    public static void say(Object w) { TEXT.append(w).append(' '); }
    public static String text(Object o) { return o instanceof int[] a ? Arrays.toString(a) : o instanceof Object[] a ? Arrays.toString(a) : String.valueOf(o); }
    public static String take() { String t = TEXT.toString(); TEXT.setLength(0); return t; }
    public interface Body { Object get() throws Exception; }
    public static void run(int n, Body b) { String r; try { r = text(b.get()); } catch (Exception e) { r = e.getClass().getName() + (e instanceof NullPointerException || e instanceof ClassCastException ? "" : " " + e.getMessage()) + (e.getSuppressed().length > 0 ? " also " + e.getSuppressed()[0] : "") + (e.getCause() != null ? " of " + e.getCause() : ""); } System.out.println("t" + n); System.out.println(r); String t = take(); if (!t.isEmpty()) System.out.println("  log " + t); }
}
''',
'lib0/Limits.java': '''package lib0;
public interface Limits { int MAX = 10; int MIN = -MAX; String NAME = "li" + "mit"; long BIG = MAX * 1_000_000_000L; char MARK = 'm'; int LIVE = Log.log("LIVE", 3); }
''',
'lib0/Pair.java': '''package lib0;
public record Pair(String k, int n) implements Comparable<Pair> {
    public static Pair of(int n) { return new Pair("of", n); }
    public Pair with(int n) { return new Pair(k, n); }
    @Override public int compareTo(Pair o) { return Integer.compare(n, o.n); }
}
''',
'lib0/Hook.java': '''package lib0;
@FunctionalInterface public interface Hook<T> { void on(T t); default Hook<T> and(Hook<? super T> o) { return t -> { on(t); o.on(t); }; } }
''',
'lib0/Shape.java': '''package lib0;
public sealed interface Shape {
    Shape NONE = new None();
    Shape grow();
    default String info() { return switch (this) { case Dot d -> "dot" + d.x(); case Box(int a, int b) when a > 2 -> "big" + b; case Box b -> "box" + b.area(); case None n -> "none"; }; }
    record Dot(int x) implements Shape { public Shape grow() { return new Box(x, x); } }
    record Box(int a, int b) implements Shape { int area() { return a * b; } public Shape grow() { return new Box(a + 1, b + 1); } }
    final class None implements Shape { private None() { Log.say("none made"); } public Shape grow() { return this; } @Override public String toString() { return "None"; } }
}
''',
'lib0/Mode.java': '''package lib0;
import java.util.*;
public enum Mode {
    SLOW(1), FAST(2) { @Override public Mode next() { return SLOW; } @Override int weigh() { return super.weigh() * 10; } }, IDLE(0);
    private static final Map<Integer, Mode> BY = new HashMap<>();
    static { for (Mode m : values()) BY.put(m.w, m); }
    private final int w;
    Mode(int w) { this.w = w; Log.say("mode" + w); }
    public Mode next() { return values()[(ordinal() + 1) % values().length]; }
    int weigh() { return w; }
    public static Mode of(int n) { return BY.getOrDefault(n, IDLE); }
    public int total() { return weigh() + w; }
}
''',
'build/Spec.java': '''package build;
import java.util.*;
import java.util.function.*;
public class Spec {
    protected final Map<String, Object> parts;
    protected Spec(Builder<?> b) { this.parts = new TreeMap<>(b.parts); }
    public static Plain plain() { return new Plain(); }
    @Override public String toString() { return getClass().getSimpleName() + parts; }
    public abstract static class Builder<B extends Builder<B>> {
        private final Map<String, Object> parts = new LinkedHashMap<>();
        protected abstract B self();
        public B put(String k, Object v) { parts.put(k, v); return self(); }
        public B when(boolean c, UnaryOperator<B> f) { return c ? f.apply(self()) : self(); }
        protected final int size() { return parts.size(); }
        public Spec build() { return new Spec(this); }
    }
    public static final class Plain extends Builder<Plain> { @Override protected Plain self() { return this; } }
}
''',
'site/Page.java': '''package site;
import build.Spec;
public class Page extends Spec {
    public static final Page HOME = new Maker().title("home").build();
    private final int depth;
    private Page(Maker m) { super(m); depth = m.depth; }
    public int depth() { return depth + parts.size(); }
    public static Maker make() { return new Maker(); }
    public static class Maker extends Spec.Builder<Maker> {
        int depth;
        protected Maker self() { return this; }
        public Maker title(String t) { depth += size(); return put("title", t); }
        @Override public Page build() { return new Page(this); }
    }
}
'''}
def test(w, k):
    c = pick(w.cs); n = c.n; x = pick(w.cs); r = R.randrange(34); v = 'new %s("%s")' % (n, pick(['a', 'limit', 'q', '']))
    q = lambda: 'ask%d()' % R.randrange(c.q)
    if r < 8: return 'var x = %s;\n        x.run(%d);\n        %sreturn x.%s + "|" + x.%s;' % (v, R.randrange(5), 'x.run(%d);\n        ' % R.randrange(12) if chance(0.6) else '', q(), q())
    if r < 11: return 'var x = %s;\n        String s = "";\n        for (int i = 0; i < %d; i++) s += Log.text(x.run(i)) + ",";\n        return s;' % (v, pick([2, 3]))
    if r < 13: return '%s<%s%s> x = %s;\n        %s y = x.run(3);\n        return Log.text(y) + x.show("s");' % (c.b.n, c.t, ', ' + c.key if c.b.k else '', v, c.t)
    if r == 13: return '%s<?%s> x = %s;\n        x.run(1);\n        Object o = x.iterator().next();\n        return Log.text(o) + x.iterator().hasNext();' % (c.b.n, ', ?' if c.b.k else '', v)
    if r == 14 and c.b.k: return 'var x = %s;\n        x.run(1); x.run(12);\n        return x.groups().keySet() + "" + x.groups().values().stream().mapToInt(List::size).sum();' % v
    if r < 17 and not c.final: return 'return new %s("z") { @Override %s%s fix(%s t) { count++; return super.fix(t); } %s }.run(2)%s;' % (n, pick(['public ', c.b.acc['fix'] if 'public ' not in c.src.split(' fix(')[0].split('\n')[-1] else 'public ']), c.t, c.t, pick(['', '{ tag += "init"; }', '@Override public String show(String s) { return "anon" + s; }']), '' if '[]' in c.t else '.toString()')
    if r == 17: return 'return Spec.plain().put("a", 1).when(%s, b -> b.put("c", "d")).put("b", List.of()).build();' % pick(['true', 'false'])
    if r == 18: return 'return Page.make().title("t").put("x", %s).title("u").build()%s;' % (pick(['1', 'Mode.FAST', 'Shape.NONE']), pick(['', '.depth()', ' + "" + Page.HOME']))
    if r == 19: return 'Spec s = %s;\n        return s + "" + (s instanceof Page p ? p.depth() : -1);' % pick(['Page.HOME', 'Page.make().build()', 'Spec.plain().build()'])
    if r == 20: return 'Shape s = %s;\n        return s.info() + s.grow().info() + s;' % pick(['new Shape.Dot(4)', 'new Shape.Box(1, 2)', 'new Shape.Box(3, 2)', 'Shape.NONE'])
    if r == 21: return 'Mode m = Mode.%s;\n        return m.next() + "" + m.total() + m.getClass().getSimpleName() + m.getDeclaringClass().getSimpleName();' % pick(['SLOW', 'FAST', 'IDLE'])
    if r == 22: return 'return switch (%s) { case Limits.MAX -> "max"; case Limits.MIN -> "min"; case Limits.MARK -> "mark"; default -> "no" + Limits.LIVE; };' % pick(['10', '-10', '109', "'m'", '5'])
    if r == 23: return 'var l = new ArrayList<Supplier<String>>();\n        for (var x : List.of(%s, %s)) l.add(x::%s);\n        return l.stream().map(Supplier::get).toList();' % (v, v, q()[:-2])
    if r == 24 and c.cmp: return 'var a = %s;\n        var b = %s;\n        b.run(1);\n        return Integer.signum(a.compareTo(b)) + "" + Stream.of(b, a).sorted().map(z -> z.ask0()).toList();' % (v, v)
    if r == 25: return 'Hook<Object> h = o -> Log.say("1" + o);\n        h.and(o -> Log.say("2" + o)).and(Log::say).on(%s);\n        return "ok";' % pick(['"x"', '3', 'Mode.SLOW', 'Pair.of(2)'])
    if r == 26: return 'return %s;' % pick(['Limits.BIG + Limits.NAME + Limits.MARK', 'Limits.NAME == "limit"', 'Limits.MIN + Limits.LIVE'])
    if r == 27 and 'AutoCloseable' in w.src: return 'try (AutoCloseable a = () -> Log.say("a"); AutoCloseable b = () -> { throw new IllegalStateException("b"); }) {\n            %s\n        }' % pick(['return "in";', 'throw new java.io.IOException("x");'])
    if r == 28: return 'return %s.class.getSuperclass().getSimpleName() + %s.class.getGenericSuperclass();' % (n, n)
    if r == 29: return 'Function<String, %s<%s%s>> f = %s::new;\n        return Log.text(f.apply("f").run(1));' % (c.b.n, c.t, ', ' + c.key if c.b.k else '', n)
    if r == 30: return 'var m = new EnumMap<Mode, List<Pair>>(Mode.class);\n        for (int i = 0; i < 4; i++) m.computeIfAbsent(Mode.of(i), z -> new ArrayList<>()).add(Pair.of(i));\n        return m;'
    if r == 31: return 'return Stream.of(Pair.of(3), new Pair("z", 1)).%s;' % pick(['sorted().toList()', 'max(Comparator.naturalOrder()).get()', 'min(Comparator.comparing(Pair::k)).get()', 'collect(Collectors.toMap(Pair::k, Pair::n, Integer::sum, TreeMap::new))'])
    if r == 32: return 'var x = %s;\n        var y = %s;\n        x.run(1);\n        return x.ask0() + y.ask0() + x.equals(y);' % (v, v)
    return 'Object o = %s.run(2);\n        return switch (o) { case String s when s.isEmpty() -> "empty"; case String s -> "s" + s.length(); case Integer i -> "i" + i; case Pair(var k, int z) -> k + z; case List<?> l -> "l" + l.size(); case Shape s -> s.info(); case Mode m -> "m" + m.ordinal(); default -> o.getClass().getSimpleName(); };' % v
def program(n, tests):
    w = B(); w.bs = []
    for i in range(pick([1, 2, 3])): w.bs.append(base(i, list(w.bs)))
    w.cs = [impl(j, w.bs, pick(['store', 'app', 'store.sub'])) for j in range(pick([2, 3, 4]))]
    w.src = ''.join(b.src for b in w.bs)
    files = dict(FIX_FILES)
    for b in w.bs: files['core/%s.java' % b.n] = b.src + '\n'
    for c in w.cs: files['%s/%s.java' % (c.pkg.replace('.', '/'), c.n)] = c.src + '\n'
    main = ['package app;', 'import java.util.*;', 'import java.util.function.*;', 'import java.util.stream.*;', 'import lib0.*;', 'import core.*;', 'import build.*;', 'import site.Page;'] + ['import %s.%s;' % (c.pkg, c.n) for c in w.cs if c.pkg != 'app'] + ['public class Main%d {' % n]
    for i in range(tests): main += ['    //<<%d' % i, '    public static Object t%d() throws Exception {' % i, '        ' + test(w, i), '    }', '    //>>%d' % i]
    main += ['    public static void main(String[] args) {'] + ['        lib0.Log.run(%d, Main%d::t%d); //==%d' % (i, n, i, i) for i in range(tests)] + ['    }', '}']
    return 'La%d' % n, '//== app/Main%d.java\n%s\n' % (n, '\n'.join(main)) + ''.join('//== %s\n%s' % (p, t) for p, t in files.items())
if __name__ == '__main__':
    seed, programs, tests, out = int(sys.argv[1]), int(sys.argv[2]), int(sys.argv[3]), sys.argv[4]
    R.seed(seed)
    with open(out, 'w') as f:
        for n in range(programs):
            name, src = program(n, tests)
            f.write('//// %s\n%s' % (name, src))
