# packages.py SEED PROGRAMS TESTS OUT: programs of several files and packages -- who sees, inherits, overrides and hides what across them (public, protected,
# package and private members and classes), single, on-demand and static imports, classes of one name, member classes, constants, enums, records and
# interfaces of other packages, the order classes are initialized in; a batch for Four.java ("//== path" before each file, -Dtidy=true)
import random, sys
R = random.Random(0)
def pick(a): return R.choice(a)
def chance(p): return R.random() < p
PK = ['app', 'lib', 'lib.core', 'app.model', 'geo']
RANK = {'private ': 0, '': 1, 'protected ': 2, 'public ': 3}
ACC = ['public ', 'public ', 'protected ', '', '', 'private ']
TWINS = ['Util', 'Node', 'Stack', 'Date', 'Queue', 'Objects', 'Entry', 'Item']
class K:
    def __init__(self, i, pkg, parent):
        self.i, self.pkg, self.parent, self.name = i, pkg, parent, 'K%d' % i
        self.m, self.f, self.inner, self.faces = {}, {}, {}, []
        self.hidden = False; self.ctor = 'public '
    def chain(self):
        k, r = self, []
        while k: r.append(k); k = k.parent
        return r
    def q(self): return self.pkg + '.' + self.name
    def inherits(self, n, what='m'):
        """the class declaring the member this class has, as JLS 8.2"""
        own = getattr(self, what)
        if n in own: return self
        if not self.parent: return None
        d = self.parent.inherits(n, what)
        if not d: return None
        a = getattr(d, what)[n][0]
        if a in ('public ', 'protected '): return d
        if a == 'private ': return None
        return d if d.pkg == self.pkg else None
    def over(self, n):
        """the methods above a method of this name here overrides or hides"""
        r = []
        for k in self.chain()[1:]:
            if n in k.m and (k.m[n][0] in ('public ', 'protected ') or k.m[n][0] == '' and k.pkg == self.pkg): r.append(k.m[n])
        return r
class World:
    def __init__(self, n, tests):
        self.n, self.tests = n, tests
        self.pk = ['app'] + R.sample(PK[1:], pick([2, 2, 3]))
        self.ks, self.faces, self.enums, self.recs = [], [], [], []
        self.files = {}; self.bodies = {}; self.runs = []
    def cls(self, k, at):
        """how a file of package `at` names a class"""
        return k.q() if at is None or chance(0.15) else k.name
def log(w, v): return 'lib0.Log.log("%s", %s)' % (w, v)
def make(w):
    # interfaces
    for j in range(pick([1, 2, 3])):
        pkg = pick(w.pk)
        w.faces.append((j, pkg, 'J%d' % j))
    for i in range(pick([5, 6, 7, 8])):
        pkg = pick(w.pk)
        ups = [k for k in w.ks if not k.hidden or k.pkg == pkg]
        k = K(i, pkg, pick(ups) if ups and chance(0.8) else None)
        k.hidden = chance(0.2)
        k.ctor = pick(['public ', 'public ', 'protected ', '']) if not (k.parent and k.parent.ctor == '' and k.parent.pkg != pkg) else None
        if k.ctor is None: k.parent = None; k.ctor = 'public '
        for n in ('m0', 'm1', 'm2', 'm3', 's0', 's1'):
            if k.parent is None and chance(0.9) or chance(0.45):
                up = k.over(n); stat = n[0] == 's'
                lo = max([RANK[a[0]] for a in up] + [0])
                a = pick([x for x in ACC if RANK[x] >= lo])
                k.m[n] = (a, stat)
        for n in ('f', 'g', 'c', 'sf'):
            if k.parent is None and chance(0.9) or chance(0.35): k.f[n] = (pick(ACC), n in ('sf', 'c'))
        for n in ('In', 'Inner', 'Pod'):
            if chance(0.3): k.inner[n] = (pick(ACC), n == 'In')
        k.faces = [f for f in w.faces if chance(0.25)]
        w.ks.append(k)
    for e in range(pick([1, 2])): w.enums.append((e, pick(w.pk), 'E%d' % e))
    for r in range(pick([1, 2])): w.recs.append((r, pick(w.pk), 'R%d' % r))
def member(w, k, n):
    a, stat = k.m[n]
    more = ''
    later = [x for x in ('m0', 'm1', 'm2', 'm3', 's0', 's1') if (x > n if x[0] == n[0] else n[0] == 'm') and k.inherits(x)]
    if later and chance(0.6):
        x = pick(later); d = k.inherits(x)
        call = '%s()' % x
        if x[0] == 'm' and chance(0.2): call = 'this.' + call
        if x[0] == 's' and chance(0.3): call = '%s.%s()' % (d.q(), x)
        more = ' + "(" + %s + ")"' % call
    if n[0] == 'm' and k.parent and chance(0.3):
        d = k.parent.inherits(n)
        if d and (d.m[n][0] in ('public ', 'protected ') or d.m[n][0] == '' and d.pkg == k.pkg): more += ' + "^" + super.%s()' % n
    if k.inherits('f', 'f') and n[0] == 'm' and chance(0.4): more += ' + f'
    if k.inherits('sf', 'f') and chance(0.3): more += ' + sf'
    return '    %s%sString %s() { return "%s.%s"%s; }' % (a, 'static ' if stat else '', n, k.name, n, more)
def klass(w, k):
    o = ['%sclass %s%s%s {' % ('' if k.hidden else 'public ', k.name, ' extends ' + k.parent.q() if k.parent else '', ' implements ' + ', '.join('%s.%s' % (f[1], f[2]) for f in k.faces) if k.faces else '')]
    for n, (a, stat) in k.f.items():
        if n == 'c': o.append('    %sstatic final int c = %d;' % (a, R.randrange(100)))
        elif stat: o.append('    %sstatic int sf = %s;' % (a, log(k.name + '.sf', R.randrange(9))))
        else: o.append('    %s%s %s = %s;' % (a, 'int' if n == 'f' else 'String', n, log(k.name + '.f', R.randrange(9)) if n == 'f' and chance(0.5) else str(R.randrange(9)) if n == 'f' else '"%s.g"' % k.name))
    if chance(0.4): o.append('    static { lib0.Log.say("%s static"); }' % k.name)
    sup = ''
    if k.parent: sup = 'super(%s);' % pick(['a', 'a + 1'])
    o.append('    %s%s(int a) { %s lib0.Log.say("%s(" + a + ")"%s); }' % (k.ctor, k.name, sup, k.name, ' + ' + pick(['m0()', 'm1()', 'm2()']) if all(k.inherits(x) for x in ('m0', 'm1', 'm2')) and chance(0.5) else ''))
    for n in k.m: o.append(member(w, k, n))
    for n, (a, stat) in k.inner.items():
        if n == 'In': o.append('    %sstatic class In { %sint v; %sIn(int v) { this.v = v; } %sString tell() { return "%s.In" + v; } static String name() { return "%s.In"; } public static final String TAG = "%s#"; }' % (a, pick(['', 'public ']), pick(['', 'public ', 'public ', 'protected ']), pick(['', 'public ', 'public ']), k.name, k.name, k.name))
        elif n == 'Inner': o.append('    %sclass Inner { %sString tell() { return "%s.Inner" + %s; } class Deep { public String all() { return tell() + %s.this.getClass().getSimpleName(); } } }' % (a, pick(['', 'public ', 'public ']), k.name, pick(['"-"'] + (['f'] if k.inherits('f', 'f') else []) + (['m1()'] if k.inherits('m1') else []) + (['%s.this.m0()' % k.name] if k.inherits('m0') else [])), k.name))
        else: o.append('    %srecord Pod(int x, String y) { %sString tell() { return "%s.Pod" + x + y; } }' % (a, pick(['', 'public ', 'public ']), k.name))
    if chance(0.5): o.append('    public static %s made(int a) { return new %s(a); }' % (k.name, k.name))
    if chance(0.3): o.append('    @Override public String toString() { return "%s!"%s; }' % (k.name, ' + m1()' if k.inherits('m1') else ''))
    return o
def face(w, j, pkg, name):
    up = [f for f in w.faces if f[0] < j and chance(0.4)]
    return ['public interface %s%s {' % (name, ' extends ' + ', '.join('%s.%s' % (f[1], f[2]) for f in up) if up else ''),
        '    int Q%d = %s;' % (j, pick([log(name + '.Q', R.randrange(9)), str(R.randrange(9))])), '    String NAME = "%s";' % name,
        '    default String d%d() { return "%s.d" + %s; }' % (j, name, pick(['pv()', 'Q%d' % j, 'getClass().getSimpleName()', 'this.pv() + NAME'])),
        '    private String pv() { return "%s.pv"; }' % name, '    static String st() { return "%s.st"; }' % name,
        '    %srecord Leaf(int n) implements %s { public String d%d() { return "leaf" + n + %s.super.d%d(); } }' % (pick(['', 'public ']), name, j, name, j)]
def enum(w, e, pkg, name):
    return ['public enum %s {' % name, '    A, B(2) { @Override public String tell() { return "b" + super.tell(); } }, C(3);', '    private final int n;', '    public static final %s FIRST = A;' % name,
        '    %s() { this(%d); }' % (name, R.randrange(9)), '    %s(int n) { this.n = n; }' % name, '    public String tell() { return name() + n; }', '    public %s next() { return values()[(ordinal() + 1) %% values().length]; }' % name,
        '    public static String all() { StringBuilder b = new StringBuilder(); for (%s e : values()) b.append(e.tell()); return b.toString(); }' % name]
def rec(w, r, pkg, name):
    return ['public record %s(int a, Object o) {' % name, '    public static final %s ZERO = new %s(0, null);' % (name, name), '    public %s { if (a < 0) throw new lib0.Bad("neg " + a); }' % name, '    public %s(int a) { this(a, "d"); }' % name,
        '    static int count = %s;' % log(name + '.count', 1), '    public static %s of(int a) { count++; return new %s(a, count); }' % (name, name), '    int twice() { return a * 2; }', '    public %s plus(int b) { return new %s(a + b, o); }' % (name, name)]
LOG = '''package lib0;
public final class Log {
    private static final StringBuilder TEXT = new StringBuilder();
    private Log() { }
    public static int log(String w, int v) { TEXT.append(w).append('=').append(v).append(' '); return v; }
    public static void say(Object w) { TEXT.append(w).append(' '); }
    public static String take() { String t = TEXT.toString(); TEXT.setLength(0); return t; }
    public interface Body { Object get() throws Exception; }
    public static void run(int n, Body b) { String r; try { r = "" + b.get(); } catch (Exception e) { r = e.getClass().getName() + (e instanceof NullPointerException || e instanceof ClassCastException ? "" : " " + e.getMessage()); } System.out.println("t" + n); System.out.println(r); String t = take(); if (!t.isEmpty()) System.out.println("  log " + t); }
}
'''
BAD = '''package lib0;
public class Bad extends RuntimeException {
    public final int code;
    public Bad(String m) { this(m, m.length()); }
    protected Bad(String m, int code) { super(m); this.code = code; }
    public static class Worse extends Bad { public Worse(String m) { super(m + "!", 99); } @Override public String getMessage() { return "worse " + super.getMessage(); } }
}
'''
BOX = '''package lib0;
import java.util.function.Function;
public class Box<T> {
    protected final T held;
    protected Box(T held) { this.held = held; }
    public static <T> Box<T> of(T t) { return new Box<>(t); }
    public T get() { return held; }
    public <R> Box<R> map(Function<? super T, ? extends R> f) { return of(f.apply(held)); }
    T quiet() { return held; }
    public String toString() { return "Box[" + quiet() + "]"; }
    public interface Visitor<R> { R visit(Box<?> b); default R twice(Box<?> b) { visit(b); return visit(b); } }
    public <R> R accept(Visitor<R> v) { return v.visit(this); }
}
'''
def twin(pkg, name, other):
    return 'package %s;\npublic class %s {\n    public static final String WHERE = "%s.%s";\n    public static String where() { return WHERE; }\n    public static String where(int i) { return WHERE + i; }\n    static String near() { return "near " + WHERE; }\n    public String toString() { return "a " + WHERE; }\n    public static class Part { public String toString() { return WHERE + ".Part"; } }\n    public enum Kind { X, Y; public String said() { return WHERE + name(); } }\n}\n' % (pkg, name, pkg, name)
def consts(pkg, n):
    return 'package %s;\npublic class C%d%s {\n    public static final int ONE = %d;\n    public static final String WORD = "w%d";\n    public static int live = %s;\n    public static String help(int i) { return "C%d.int" + i; }\n    %sstatic String help(%s s) { return "C%d.obj" + s; }\n    public static String only%d() { return "only%d" + live; }\n    public static <T extends Comparable<T>> T top(T a, T b) { return a.compareTo(b) > 0 ? a : b; }\n    public static class In { public String tell() { return "C%d.In"; } }\n    private static String secret() { return "x"; }\n}\n' % (pkg, n, ' extends %s' % C[0] if n and C else '', 10 + n, n, log('C%d.live' % n, n + 1), n, 'public ' if n else pick(['public ', '', 'protected ']), pick(['String', 'Object', 'long', 'Integer']), n, n, n, n)
C = []
def value(w, at, k=None):
    """an object of a class, (expression, class)"""
    k = k or pick(w.ks)
    return ('%s.made(%d)' % (w.cls(k, at), R.randrange(9)) if chance(0.4) else 'new %s(%d)' % (w.cls(k, at), R.randrange(9))), k
def test(w, at, here):
    """the statements of a test written in a file of package at, in class here or none"""
    x, k = value(w, at)
    t = pick(k.chain()); tn = w.cls(t, at)
    M = lambda: pick(['m0', 'm1', 'm2', 'm3'])
    S = lambda: pick(['s0', 's1'])
    F = lambda: pick(['f', 'g', 'c', 'sf'])
    fc = pick(w.faces); fn = pick([fc[2], fc[1] + '.' + fc[2]])
    en = pick(w.enums); es = pick([en[2], en[1] + '.' + en[2]])
    rc = pick(w.recs); rs = pick([rc[2], rc[1] + '.' + rc[2]])
    tw = pick(w.twins)
    c = R.randrange(46)
    if c < 5: return '%s x = %s;\n        return x.%s() + "|" + x.%s() + "|" + x.%s();' % (tn, x, M(), M(), M())
    if c < 7: return 'var x = %s;\n        return ((%s) x).%s() + "|" + ((%s) x).%s();' % (x, tn, M(), w.cls(pick(k.chain()), at), M())
    if c == 7: return '%s x = %s;\n        return x.%s + "|" + ((%s) x).%s;' % (tn, x, F(), w.cls(pick(k.chain()), at), F())
    if c == 8: return 'return %s.%s() + "|" + %s.%s;' % (w.cls(k, at), S(), w.cls(pick(w.ks), at), pick(['c', 'sf', 'c']))
    if c == 9: return '%s x = %s;\n        x.f += 3;\n        x.sf++;\n        return x.f + "|" + %s.sf + x.%s();' % (tn, x, tn, M())
    if c < 12: return 'return new %s(%d) { %sString %s() { return "anon" + %s; } }.%s();' % (w.cls(k, at), R.randrange(9), pick(['public ', 'protected ', '', '@Override public ']), *(lambda m: (m, pick(['1', 'super.%s()' % m, 'super.%s()' % m, 's0()', 'f'])))(M()), M())
    if c == 12: return 'int y = %d;\n        class Lo extends %s { Lo() { super(y); } %sString m1() { return "lo" + y; } public String ask() { return %s() + %s(); } }\n        return new Lo().ask() + ((%s) new Lo()).%s();' % (R.randrange(9), w.cls(k, at), pick(['public ', 'protected ', '']), M(), M(), tn, M())
    if c == 13: return 'return new %s.In(%d).%s + %s.In.name() + %s.In.TAG;' % (w.cls(k, at), R.randrange(9), pick(['tell()', 'v']), w.cls(k, at), tn)
    if c == 14: return '%s x = %s;\n        %s.Inner i = x.new Inner();\n        return i.tell() + i.new Deep().all();' % (w.cls(k, at), x, tn)
    if c == 15: return 'var p = new %s.Pod(%d, "y");\n        return p + p.tell() + p.equals(new %s.Pod(1, "y")) + (((Object) p) instanceof %s.Pod(int a, var b) ? a + b : "none");' % (w.cls(k, at), R.randrange(3), tn, w.cls(k, at))
    if c == 16: return 'return %s.class.getName() + %s.class.getSimpleName() + %s.getClass().getName() + %s.class.getPackageName();' % (tn, tn, pick(['new %s()' % tw[1], x, '%s.A' % es, '%s.B' % es]), fn)
    if c == 17: return '%s j = %s;\n        return j.d%d() + %s.st() + %s.Q%d + %s.NAME;' % (fn, pick([x, 'new %s.Leaf(3)' % fn, '(%s) (Object) %s' % (fn, x)]), fc[0], fn, pick([fn, w.cls(k, at)]), fc[0], pick([fn, fn, w.cls(k, at)]))
    if c == 18: return 'return %s.Q%d + "" + %s.all();' % (fn, fc[0], es)
    if c < 21: return '%s e = %s.%s;\n        return switch (e) { case %s -> "first" + e.tell(); case %s -> e.next().tell(); default -> "other" + e.ordinal(); } + %s.FIRST + %s.valueOf("C").tell();' % (es, es, pick('ABC'), *pick([('A', 'B'), ('C', 'A'), (es + '.A', es + '.C')]), es, es)
    if c == 21: return 'return new EnumMap<%s, Integer>(Map.of(%s.C, 1, %s.A, 2)) + "" + EnumSet.complementOf(EnumSet.of(%s.B));' % (es, es, es, es)
    if c < 24: return 'Object o = %s;\n        return switch (o) { case %s(int a, String b) when a > 1 -> "big" + a + b; case %s(var a, var b) -> "r" + a + b; default -> "none"; } + %s.ZERO;' % (pick(['new %s(%d)' % (rs, R.randrange(4)), '%s.of(%d).plus(1)' % (rs, R.randrange(4)), '"z"']), rs, rs, rs)
    if c == 24: return 'try {\n            return "" + new %s(%d).%s;\n        } catch (lib0.Bad%s e) {\n            return e.getMessage() + e.code;\n        }' % (rs, pick([-1, 2]), pick(['a()', 'twice()', 'a', 'plus(-9)']), pick(['', '', '.Worse']))
    if c < 28:  # static imports
        return 'return "" + %s;' % ' + "|" + '.join(pick(['help(1)', 'help("s")', 'help(2L)', 'help(Integer.valueOf(3))', 'ONE', 'WORD', 'live++', 'only0()', 'only1()', 'top(1, 2)', 'top("a", "b")', 'new In().tell()', 'A', 'B.tell()', 'where()', 'where(4)', 'WHERE', 'Kind.X.said()', 's0()', 'st()', 'FIRST', 'all()', 'of(3)', 'ZERO', 'max(1, 2)', 'PI > 3']) for _ in range(pick([1, 2, 2, 3])))
    if c < 32:  # the twins
        n = tw[1]
        return 'return %s.where() + %s + %s.Kind.Y.said()%s;' % (n, pick(['new %s()' % n, '%s.where(2)' % n, '%s.%s.where()' % (tw[0], n), '%s.%s.where(3)' % (tw[2], n), 'new %s.Part()' % n, '%s.near()' % n, '%s.class.getName()' % n]), pick([n, tw[0] + '.' + n, tw[2] + '.' + n]), pick(['', ' + %s.%s.WHERE' % (tw[0], n)]))
    if c == 32: return 'return Box.of(%s).map(%s).map(%s) + "";' % (x, pick(['%s::%s' % (tn, M()), 'y -> y.%s()' % M()]), pick(['String::length', 's -> s + "."', 'Box::of']))
    if c == 33: return 'return new Box<String>("h") { @Override public String get() { return held + "over"; } %s }.%s;' % (pick(['String quiet() { return "q"; }', 'public String quiet() { return "q"; }', '']), pick(['toString()', 'get()', 'map(String::length).get()', 'accept(b -> b.get() + "v")']))
    if c == 34: return 'Box.Visitor<String> v = b -> { Log.say("visit"); return "" + b.get(); };\n        return Box.of(%d).accept(v) + v.twice(Box.of("w"));' % R.randrange(9)
    if c == 35: return 'Function<Integer, %s> f = %s;\n        return f.apply(4).%s();' % (tn, pick(['%s::new' % w.cls(k, at), '%s::made' % w.cls(k, at)]), M())
    if c == 36: return 'Supplier<String> f = %s;\n        return f.get();' % pick(['%s::%s' % (w.cls(k, at), S()), '%s::%s' % (x, M()), '%s::tell' % ('%s.A' % es), '%s::st' % fn, '%s::where' % tw[1]])
    if c < 41 and here:
        h = here.name
        return 'return "" + %s;' % ' + "|" + '.join(pick(['%s()' % S(), '%s.%s()' % (h, S()), 'new %s(1).%s()' % (h, M()), 'new %s(2).%s' % (h, F()), '((%s) new %s(3)).%s()' % (w.cls(pick(here.chain()), at), h, M()), '((%s) new %s(3)).%s' % (w.cls(pick(here.chain()), at), h, F()), 'sf', 'c', '%s.%s' % (w.cls(pick(here.chain()), at), pick(['c', 'sf', 's0()', 's1()'])), 'new %s(0).ask()' % h, 'new In(5).tell()', 'In.name()', 'new Pod(1, "z")', '%s.In.TAG' % h]) for _ in range(pick([1, 1, 2])))
    if c == 41: return 'var l = new ArrayList<%s>(List.of(%s, %s));\n        l.sort(Comparator.comparing(%s::%s).reversed());\n        return l.stream().map(y -> y.%s()).collect(Collectors.joining(","));' % (tn, x, value(w, at, k)[0], tn, M(), M())
    if c == 42: return 'Object o = %s;\n        return (o instanceof %s) + "" + (o instanceof %s y ? y.%s() : "no") + (o instanceof %s);' % (x, w.cls(pick(w.ks), at), w.cls(pick(w.ks), at), M(), fn)
    if c == 43: return 'String %s = "local";\n        return %s%s;' % (pick(['lib', 'app', 'geo']), pick(['lib', 'app', 'geo']), pick(['.length()', ' + 1', '.core.Util.where()', '.toUpperCase()']))
    if c == 44: return 'throw new %s;' % pick(['lib0.Bad("b")', 'lib0.Bad.Worse("w")', 'Bad("c") { public String getMessage() { return "anon" + code + super.getMessage(); } }'])
    return 'int %s = %d;\n        return %s + "" + %s;' % (*(lambda n: (n, R.randrange(9), n))(pick(['ONE', 'live', 'f', 'A'])), pick(['help(ONE)', 'live', 'new int[] {ONE}.length', x + '.' + M() + '()']))
def imports(w, pkg):
    """the imports of a file: each class by itself, or on demand, or of its package"""
    o = []
    for k in w.ks:
        if k.pkg != pkg and not k.hidden: o.append('import %s;' % k.q() if chance(0.6) else 'import %s.*;' % k.pkg)
    for a in w.faces + w.enums + w.recs:
        if a[1] != pkg: o.append('import %s.%s;' % (a[1], a[2]) if chance(0.6) else 'import %s.*;' % a[1])
    for (p1, n, p2) in w.twins:
        r = R.random()
        if r < 0.5: o.append('import %s.%s;' % (pick([p1, p2]), n))
        elif r < 0.65 and not any('.Kind;' in x for x in o): o.append('import %s.%s.Kind;' % (p1, n))
    o += ['import java.util.*;', 'import java.util.function.*;', 'import java.util.stream.*;', 'import lib0.*;']
    if chance(0.3): o.append('import lib0.Bad.Worse;')
    return sorted(set(o), key=lambda x: R.random())
def statics(w, pkg):
    o = []
    for i, p in enumerate(w.cs):
        for m in ('help', 'ONE', 'WORD', 'live', 'only%d' % i, 'top', 'In'):
            if chance(0.25): o.append('import static %s.C%d.%s;' % (p, i, m))
        if chance(0.5): o.append('import static %s.C%d.*;' % (p, i))
    e = pick(w.enums); o.append(pick(['import static %s.%s.*;', 'import static %s.%s.A;', 'import static %s.%s.B;']) % (e[1], e[2]))
    t = pick(w.twins); o.append('import static %s.%s.%s;' % (pick([t[0], t[2]]), t[1], pick(['*', 'where', 'WHERE', '*', '*'])))
    ks = [k for k in w.ks if not k.hidden and any(x in k.m and k.m[x][0] == 'public ' for x in ('s0', 's1'))]
    if ks and chance(0.6): k = pick(ks); o.append('import static %s.%s;' % (k.q(), pick(['*'] + [x for x in ('s0', 's1') if x in k.m and k.m[x][0] == 'public '])))
    f = pick(w.faces)
    if chance(0.5): o.append('import static %s.%s.%s;' % (f[1], f[2], pick(['*', 'st'])))
    r = pick(w.recs)
    if chance(0.4): o.append('import static %s.%s.%s;' % (r[1], r[2], pick(['*', 'of', 'ZERO'])))
    if chance(0.5): o.append('import static java.lang.Math.*;')
    return o
def program(n, tests):
    w = World(n, tests); make(w)
    C.clear()
    w.twins = [(*R.sample(w.pk, 2), t) for t in R.sample(TWINS, 2)]
    w.twins = [(a, t, b) for a, b, t in w.twins]
    w.cs = []
    files = {'lib0/Log.java': LOG, 'lib0/Bad.java': BAD, 'lib0/Box.java': BOX}
    for i in range(2):
        p = pick(w.pk); w.cs.append(p); files['%s/C%d.java' % (p.replace('.', '/'), i)] = consts(p, i); C.append('%s.C0' % p)
    for a, t, b in w.twins:
        for p in (a, b): files['%s/%s.java' % (p.replace('.', '/'), t)] = twin(p, t, None)
    places = {}
    def add(pkg, name, lines): places[(pkg, name)] = lines
    for k in w.ks: add(k.pkg, k.name, klass(w, k))
    for f in w.faces: add(f[1], f[2], face(w, *f))
    for e in w.enums: add(e[1], e[2], enum(w, *e))
    for r in w.recs: add(r[1], r[2], rec(w, *r))
    for p in w.pk[1:]: add(p, 'Probe', ['public class Probe {'])
    add('app', 'Main%d' % n, ['public class Main%d {' % n])
    runs = []
    open_ = [(key, None) for key in places if key[1].startswith(('Probe', 'Main'))] * 3 + [((k.pkg, k.name), k) for k in w.ks if not k.hidden]
    for i in range(tests):
        key, here = pick(open_)
        places[key] += ['    //<<%d' % i, '    public static Object t%d() throws Exception {' % i, '        ' + test(w, key[0], here), '    }', '    //>>%d' % i]
        runs.append('        lib0.Log.run(%d, %s.%s::t%d); //==%d' % (i, key[0], key[1], i, i))
    places[('app', 'Main%d' % n)] += ['    public static void main(String[] args) {'] + runs + ['    }']
    # a class nothing but its package sees lies in a file of its own all the same
    for (pkg, name), lines in places.items():
        st = statics(w, pkg) if name.startswith(('Main', 'Probe')) and chance(0.9) else []
        files['%s/%s.java' % (pkg.replace('.', '/'), name)] = 'package %s;\n%s\n%s\n}\n' % (pkg, '\n'.join(imports(w, pkg) + st), '\n'.join(lines))
    main = 'app/Main%d.java' % n
    return 'Pk%d' % n, '//== %s\n%s' % (main, files.pop(main)) + ''.join('//== %s\n%s' % (p, t) for p, t in files.items())
if __name__ == '__main__':
    seed, programs, tests, out = int(sys.argv[1]), int(sys.argv[2]), int(sys.argv[3]), sys.argv[4]
    R.seed(seed)
    with open(out, 'w') as f:
        for n in range(programs):
            name, src = program(n, tests)
            f.write('//// %s\n%s' % (name, src))
