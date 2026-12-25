# classes.py SEED PROGRAMS OUT: random class hierarchies -- initializers, constructors that call overridden members, hidden fields, overloads, defaults, inner, local, anonymous classes, enums, records -- every step printed; a batch for Four.java
import random, sys
seed, programs, out = int(sys.argv[1]), int(sys.argv[2]), sys.argv[3]
R = random.Random(seed)
def pick(a): return R.choice(a)
def chance(p): return R.random() < p
OVER = ['int', 'long', 'double', 'Object', 'Integer', 'String', 'char', 'int...', 'Number', 'CharSequence', 'short', 'Comparable<?>x']
ARGS = ['1', '1L', "'c'", '(short) 3', 'Integer.valueOf(4)', '"s"', '2.5f', '2.5', '(byte) 7', 'Long.valueOf(9)', 'Character.valueOf(\'q\')', 'new StringBuilder("sb")', 'new int[] {1, 2}']
class Klass:
    def __init__(self, i, parent):
        self.i, self.parent, self.name = i, parent, 'K%d' % i
        self.abstract = chance(0.2)
        self.faces = R.sample(range(3), pick([0, 0, 1, 1, 2]))
        self.fields = {'f': parent is None or chance(0.4), 's': parent is None or chance(0.3), 'c': chance(0.5), 'e': chance(0.4)}
        self.methods = {m: parent is None or chance(0.5) for m in ('m0', 'm1', 'm2')}
        self.overs = R.sample(OVER[:11], pick([1, 2, 3])) + (['Object', 'double'] if parent is None else [])
        self.overs = list(dict.fromkeys(self.overs))
        self.noarg = chance(0.6)
        self.inner = chance(0.5)
    def chain(self):
        k, r = self, []
        while k: r.append(k); k = k.parent
        return r
    def allfaces(self): return sorted({f for k in self.chain() for f in k.faces})
    def fieldowner(self, n):
        for k in self.chain():
            if k.fields[n]: return k
def num(k, depth=0):
    """an int expression inside class k's instance code"""
    c = R.randrange(14)
    if c < 3 or depth > 1: return str(pick([1, 2, 3, 5, 7]))
    if c == 3: return 'f'
    if c == 4 and k.parent: return 'super.f'
    if c == 5: return '((%s) this).f' % pick(k.chain()).name
    if c == 6: return 'G.log("%s.%d", %s)' % (k.name, R.randrange(99), num(k, depth + 1))
    if c == 7: return 's.length()'
    if c == 8: return '%s.t' % pick(k.chain()).name
    if c == 9: return '(%s %s %s)' % (num(k, depth + 1), pick(['+', '-', '*', '^']), num(k, depth + 1))
    if c == 10 and k.fieldowner('c'): return 'c'
    if c == 11 and k.fieldowner('e'): return 'e'
    if c == 12: return 'f++'
    return 'm0()' if c == 13 else str(R.randrange(20))
def stmt(k, where):
    c = R.randrange(13)
    if c == 0: return 'f += %s;' % num(k)
    if c == 1: return 's = s + "%s";' % pick('abcxyz')
    if c == 2: return 'G.out("%s.%s f=" + f + " s=" + s);' % (k.name, where)
    if c == 3: return 'G.out("%s.%s " + over(%s));' % (k.name, where, pick(ARGS))
    if c == 4: return 'm1(%s);' % num(k)
    if c == 5 and k.parent: return 'super.m1(%s);' % num(k)
    if c == 6 and k.parent: return 'G.out("super " + super.m2("%s"));' % pick(['u', 'v'])
    if c == 7: return 't += %s;' % num(k)
    if c == 8 and k.allfaces(): return 'd%d();' % pick(k.allfaces())
    if c == 9 and k.inner: return 'G.out("in " + new In%d(%s).go());' % (k.i, num(k))
    if c == 10:
        v = 'v%d' % R.randrange(1000)
        return 'int %s = %s; class Lo%s { int go(int x) { f += x; return %s + f; } } G.out("local " + new Lo%s().go(%s));' % (v, num(k), v, v, v, num(k))
    if c == 11:
        v = 'r%d' % R.randrange(1000)
        return 'java.util.function.IntUnaryOperator %s = z -> { f++; return z + f + %s; }; G.out("lambda " + %s.applyAsInt(%s));' % (v, num(k), v, num(k))
    return 'for (int i%d = 0; i%d < 2; i%d++) { G.log("loop", f + i%d); }' % ((R.randrange(9),) * 1 * 4) if False else 'if (f %% 2 == 0) { G.out("even"); } else { f--; }' % ()
def guarded(body, ret, dflt):
    return '{ if (G.deep > 4) { return %s; } G.deep++; try { %s return %s; } finally { G.deep--; } }' % (dflt, body, ret)
def klass(k):
    n = k.name
    o = ['%sclass %s%s%s {' % ('abstract ' if k.abstract else '', n, ' extends ' + k.parent.name if k.parent else '', ' implements ' + ', '.join('J%d' % f for f in k.faces) if k.faces else '')]
    parts = ['static int t = G.log("%s.t", %d);' % (n, R.randrange(9))]
    if chance(0.5): parts.append('static { G.out("%s static " + t); t += %d; }' % (n, R.randrange(5)))
    if chance(0.3): parts.append('static final int CONST = %d;' % R.randrange(9))
    if k.fields['f']: parts.append('int f = G.log("%s.f", %d);' % (n, R.randrange(9)))
    if k.fields['s']: parts.append('String s = G.text("%s.s", "%s");' % (n, pick(['p', 'qq', ''])))
    if k.fields['c']: parts.append('final int c = %d;' % R.randrange(50, 60))
    if k.fields['e']: parts.append('final int e; { e = G.log("%s.e", %d); }' % (n, R.randrange(60, 70)))
    if chance(0.5): parts.append('{ %s %s }' % (stmt(k, 'init'), stmt(k, 'init')))
    head = parts[:]
    # a field an initializer reads is declared before it: only calls may come first
    if k.parent and chance(0.3): head = parts[:1] + parts[1:]
    o += ['    ' + p for p in head]
    call = 'super(G.log("%s.super", a + %d));' % (n, R.randrange(4)) if k.parent else ''
    if k.parent and k.parent.noarg and chance(0.3): call = pick(['', 'super();'])
    o.append('    %s(int a) { %s G.out("%s(" + a + ")"); %s %s }' % (n, call, n, stmt(k, 'ctor'), stmt(k, 'ctor')))
    if k.noarg: o.append('    %s() { this(G.log("%s.this", %d)); %s }' % (n, n, R.randrange(9), stmt(k, 'ctor0')))
    if k.methods['m0']: o.append('    int m0() ' + guarded('G.out("%s.m0"); %s' % (n, stmt(k, 'm0')), num(k), '0'))
    if k.methods['m1']: o.append('    int m1(int x) ' + guarded('G.out("%s.m1 " + x); %s' % (n, stmt(k, 'm1')), 'x + ' + num(k), 'x'))
    if k.methods['m2']: o.append('    %s m2(Object o) ' % ('String' if any(True for _ in [0]) else 'Object') + guarded('G.out("%s.m2 " + o); %s' % (n, stmt(k, 'm2')), 'o + s + "%s"' % n, '"-"'))
    for t in k.overs: o.append('    String over(%s x) { return "%s.%s"; }' % (t, n, t))
    if chance(0.4): o.append('    private int priv() { return %d; } int asksPriv() { return priv() + f; }' % R.randrange(100))
    if chance(0.4): o.append('    static String who() { return "%s.who"; } String asksWho() { return who(); }' % n)
    for i in range(3):
        if i in k.allfaces() and chance(0.3):
            sup = 'J%d.super.d%d()' % (i, i) if i in k.faces and not (k.parent and i in k.parent.allfaces()) else 'super.d%d()' % i if k.parent and i in k.parent.allfaces() else '1'
            o.append('    public int d%d() ' % i + guarded('G.out("%s.d%d");' % (n, i), '%s + f' % sup, '0'))
    if k.inner: o.append('    class In%d { int g = f + %d; In%d(int x) { g += x; G.out("In%d " + g + " " + %s.this.f); } int go() { f++; g = g * 2 + f; return g; } class Deep { int all() { return g + f + %s.this.f; } } }' % (k.i, R.randrange(9), k.i, k.i, n, n))
    if chance(0.3): o.append('    public String toString() { return "%s:" + f + s; }' % n)
    else: k.plain = True
    o.append('}')
    return '\n'.join(o)
def program(i):
    ks = []
    for j in range(pick([3, 4, 5, 6])):
        ks.append(Klass(j, pick(ks) if ks and chance(0.85) else None))
    if all(k.abstract for k in ks): ks[-1].abstract = False
    # who() is static and may be hidden, toString of one with none is not printed
    src = ['import java.util.*;', 'public class Kl%d {' % i]
    src.append('''    static class G { static int deep; static int lines;
        static int log(String w, int v) { if (++lines < 900) System.out.println(w + "=" + v); return v; }
        static String text(String w, String v) { if (++lines < 900) System.out.println(w + "=" + v); return v; }
        static void out(String w) { if (++lines < 900) System.out.println(w); }
    }''')
    for j in range(3):
        src.append('interface J%d { int Q%d = G.log("J%d.Q", %d); default int d%d() { return G.log("J%d.d", %s); } static int st() { return %d; } }' % (j, j, j, R.randrange(9), j, j, pick(['Q%d' % j, '4']), j + 70))
    texts = {}
    for k in ks: k.plain = False; texts[k] = klass(k)
    src += [texts[k].replace('class ' + k.name, 'static class ' + k.name, 1).replace('abstract static class', 'static abstract class') for k in ks]
    en = '''enum E%d { A(%d) { int v(int x) { return super.v(x) * 2 + n; } }, B, C(%d) { { G.out("C body"); } public String toString() { return "see"; } };
        static int made = G.log("E.made", 3); final int n; int k = G.log("E.k", 1);
        static { G.out("E static " + made); }
        E%d(int n) { this.n = n; G.out("E(" + n + ")" + ordinal() + name()); } E%d() { this(%d); G.out("E()"); }
        int v(int x) { made++; return x + n + k; } }''' % (i, R.randrange(9), R.randrange(9), i, i, R.randrange(9))
    src.append(en)
    src.append('''record Re%d(int a, String b, long[] c) implements Comparable<Re%d> { static int n = G.log("Re.n", 5);
        Re%d { G.out("Re " + a + b); a = a + n; if (b == null) { b = "none"; } } Re%d(int a) { this(a, null, new long[] {a}); n++; }
        public String b() { return b + "!"; } public int compareTo(Re%d o) { return Integer.compare(a, o.a); } Re%d with(int x) { return new Re%d(x, b, c); } }''' % ((i,) * 7))
    body = []
    vars_ = []
    solid = [k for k in ks if not k.abstract]
    for q in range(pick([3, 4, 5, 6])):
        k = pick(solid); up = pick(k.chain()); v = 'o%d' % q
        make = 'new %s(%s)' % (k.name, '' if k.noarg and chance(0.4) else 'G.log("arg", %d)' % R.randrange(9))
        if chance(0.3): make += ' { { G.out("anon " + f); } int m0() { G.out("anon.m0"); return super.m0() + f; } }'
        body.append('%s %s = %s;' % (up.name, v, make)); vars_.append((v, up, k))
        for _ in range(pick([2, 3, 4])):
            v, up, k = pick(vars_)
            c = R.randrange(13)
            body.append({0: 'G.out("m0 " + %s.m0());' % v, 1: 'G.out("m1 " + %s.m1(%d));' % (v, R.randrange(9)), 2: 'G.out("m2 " + %s.m2(%s));' % (v, pick(['"z"', '4', 'null'])),
                3: 'G.out("over " + %s.over(%s));' % (v, pick(ARGS)), 4: 'G.out("f " + %s.f + " " + ((%s) %s).f);' % (v, pick(up.chain()).name, v), 5: 'G.out("s " + %s.s);' % v,
                6: 'G.out("t " + %s.t);' % pick(ks).name, 7: '%s.f = %s.f + 1;' % (v, pick(vars_)[0]), 8: 'G.out("is " + (%s));' % ', " " + '.join('((Object) %s instanceof %s)' % (v, x.name) for x in ks[:1]) ,
                9: 'G.out("E " + E%d.%s.v(%d) + " " + E%d.%s + " " + E%d.made + " " + E%d.valueOf("%s").getClass().isAnonymousClass() + E%d.C.getDeclaringClass().getSimpleName());' % (i, pick('ABC'), R.randrange(9), i, pick('ABC'), i, i, pick('ABC'), i),
                10: 'Re%d re%d = new Re%d(%s); G.out(re%d.a() + re%d.b() + " " + re%d.equals(re%d.with(re%d.a() - Re%d.n)) + " " + re%d.compareTo(new Re%d(2)) + " " + re%d.toString().startsWith("Re%d[a="));' % (i, len(body), i, pick(['3', '4, "k", null', '5, null, null']), len(body), len(body), len(body), len(body), len(body), i, len(body), i, len(body), i),
                11: 'G.out("inner " + ((%s) %s).new In%d(%d).new Deep().all());' % ((lambda x: (x.name, v, x.i, R.randrange(9)))(next((x for x in up.chain() if x.inner), ks[0]))) if any(x.inner for x in up.chain()) else 'G.out("J " + J%d.st() + J%d.Q%d);' % ((lambda z: (z, z, z))(R.randrange(3))),
                12: 'G.out("face " + (%s instanceof J%d j%d ? j%d.d%d() : -1));' % ((lambda z: (v, z, len(body), len(body), z))(R.randrange(3)))}[c])
    # a member's local of a pattern has a name of its own already
    cut = []
    src.append('    public static void main(String[] args) {')
    for b in body: src.append('        try { %s } catch (RuntimeException e) { G.out(e.toString()); }' % b if not (b.startswith('K') and ' o' in b.split('=')[0]) else '        ' + b)
    src.append('    }')
    src.append('}')
    return 'Kl%d' % i, '\n'.join(src)
with open(out, 'w') as f:
    for i in range(programs):
        name, text = program(i)
        f.write('//// %s\n%s\n' % (name, text))
