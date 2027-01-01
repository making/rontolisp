# patterns.py SEED PROGRAMS TESTS OUT: random sealed hierarchies, records (generic ones too), enums and classes; switches (expressions and
# statements, exhaustive with no default or with one), instanceof chains, guards, nested record patterns, `_`, `var`, null; every answer printed;
# a batch for Four.java. tidy.py drops the tests javac refuses.
import random, sys
R = random.Random(0)
def pick(a): return R.choice(a)
def chance(p): return R.random() < p
PRIM = ['int', 'long', 'double', 'char', 'boolean', 'byte', 'short', 'float']
BOX = {'int': 'Integer', 'long': 'Long', 'double': 'Double', 'char': 'Character', 'boolean': 'Boolean', 'byte': 'Byte', 'short': 'Short', 'float': 'Float'}
UNBOX = {v: k for k, v in BOX.items()}

class Universe:
    """the types of one program; a type is a string or a tuple (generic name, arguments)"""
    def __init__(self):
        self.sealed = {}      # name -> list of permitted
        self.above = {}       # name -> list of interfaces it implements
        self.records = {}     # name -> list of (component, type)
        self.enums = {}       # name -> constants
        self.classes = {}     # name -> kind ('final', 'open')
        self.generic = {'Box': (['T'], [('v', 'T')], None), 'Pair': (['A', 'B'], [('a', 'A'), ('b', 'B')], None),
            'Some': (['T'], [('v', 'T')], 'Opt'), 'None': (['T'], [], 'Opt'), 'Leaf': (['T'], [('v', 'T')], 'Tree'), 'Node': (['T'], [('l', ('Tree', ('T',))), ('r', ('Tree', ('T',)))], 'Tree')}
        self.gsealed = {'Opt': ['Some', 'None'], 'Tree': ['Leaf', 'Node']}
        n = pick([1, 2, 2, 3])
        names = ['S%d' % i for i in range(n)]
        for s in names: self.sealed[s] = []; self.above[s] = []
        for i, s in enumerate(names[1:], 1):
            if chance(0.75):
                up = pick(names[:i]); self.sealed[up].append(s); self.above[s].append(up)
        def place(x, least=1):
            ups = R.sample(names, min(len(names), pick([1, 1, 1, 2])))
            ups = [u for u in ups if not any(u != v and self.under(v, u) for v in ups)]
            self.above[x] = ups
            for u in ups: self.sealed[u].append(x)
        for i in range(pick([3, 4, 5, 6])): place('R%d' % i); self.records['R%d' % i] = None
        for i in range(pick([0, 1, 1, 2])): place('E%d' % i); self.enums['E%d' % i] = R.sample(['AA', 'BB', 'CC', 'DD'], pick([1, 2, 3]))
        for i in range(pick([0, 1, 1, 2])): place('C%d' % i); self.classes['C%d' % i] = pick(['final', 'open'])
        for s in names:
            if not self.sealed[s]:
                r = 'R%d' % len(self.records); self.records[r] = None; self.sealed[s].append(r); self.above[r] = [s]
        self.names = names
        for r in self.records:
            self.records[r] = [('c%d' % j, self.component()) for j in range(pick([0, 1, 1, 2, 2, 3]))]
        self.odd = {}
        for r, cs in self.records.items():
            for c, t in cs:
                if t in ('int', 'String', 'Integer') and chance(0.12): self.odd[(r, c)] = {'int': 'c + 100', 'String': '"<" + c + ">"', 'Integer': 'c == null ? -1 : c'}[t].replace('c', c)
    def under(self, a, b):
        """a is b or under it"""
        if a == b or b == 'Object': return True
        if isinstance(a, tuple) or isinstance(b, tuple):
            if isinstance(a, tuple) and isinstance(b, tuple):
                g = self.generic.get(a[0])
                return a[1] == b[1] and (a[0] == b[0] or bool(g) and g[2] == b[0])
            return isinstance(a, tuple) and b == 'Record' and a[0] in self.generic
        if b == 'Record': return a in self.records
        if b in ('Number',): return a in ('Integer', 'Long', 'Double', 'Byte', 'Short', 'Float', 'Number')
        if b == 'CharSequence': return a in ('String', 'CharSequence')
        if b == 'Comparable<?>': return a in ('String', 'Integer', 'Long', 'Double', 'Character', 'Boolean', 'Byte', 'Short', 'Float') or a in self.enums
        return any(self.under(u, b) for u in self.above.get(a, []))
    def component(self):
        c = R.randrange(12)
        if c < 3: return pick(['int', 'int', 'long', 'double', 'char', 'boolean', 'byte', 'short', 'float'])
        if c < 5: return pick(['String', 'String', 'Integer', 'Character', 'Long', 'Boolean'])
        if c < 6: return pick(['Object', 'Object', 'Number', 'CharSequence', 'Comparable<?>'])
        if c < 9: return pick(self.names)
        if c < 10: return pick(list(self.records))
        return self.generictype(1)
    def argument(self, d):
        return pick(['String', 'Integer', 'Object'] + self.names + list(self.records)[:2]) if d > 0 or chance(0.7) else self.generictype(d + 1)
    def generictype(self, d=0):
        n = pick(['Box', 'Pair', 'Opt', 'Tree', 'Opt', 'Some'])
        return (n, tuple(self.argument(d) for _ in range(2 if n == 'Pair' else 1)))
    def text(self, t):
        return t if isinstance(t, str) else '%s<%s>' % (t[0], ', '.join(self.text(x) for x in t[1]))
    def components(self, t):
        if isinstance(t, str): return self.records[t]
        params, comps, _ = self.generic[t[0]]
        m = dict(zip(params, t[1]))
        def sub(x): return m.get(x, x) if isinstance(x, str) else (x[0], tuple(sub(y) for y in x[1]))
        return [(c, sub(x)) for c, x in comps]
    def isrecord(self, t): return t in self.records if isinstance(t, str) else t[0] in self.generic
    def permitted(self, t):
        if isinstance(t, tuple): return [(n, t[1]) for n in self.gsealed[t[0]]] if t[0] in self.gsealed else None
        return self.sealed.get(t)
    def concrete(self, t):
        """the types a value of t may be of"""
        if t == 'Object': return ['String', 'Integer', 'Long', 'Double', 'Character', 'Boolean'] + list(self.records) + list(self.enums) + list(self.classes) + [('Box', ('String',)), ('Pair', ('Integer', self.names[0])), ('Some', ('String',)), ('Leaf', ('Integer',))]
        if t == 'Number': return ['Integer', 'Long', 'Double', 'Byte']
        if t == 'CharSequence': return ['String']
        if t == 'Comparable<?>': return ['String', 'Integer', 'Character'] + list(self.enums)
        p = self.permitted(t)
        if p: return [x for q in p for x in self.concrete(q)]
        return [t]

class Program:
    def __init__(self, n):
        self.n, self.u, self.k = n, Universe(), 0
    def fresh(self, p='x'):
        self.k += 1
        return '%s%d' % (p, self.k)
    def value(self, t, d=0):
        u = self.u
        if t in PRIM:
            return {'int': pick(['0', '1', '2', '3', '7', '-1', '42']), 'long': pick(['0L', '5L', '-9L', '10000000000L']), 'double': pick(['0.0', '1.5', '-2.25', '-0.0', 'Double.NaN']),
                'char': pick(["'a'", "'b'", "'Z'"]), 'boolean': pick(['true', 'false']), 'byte': '(byte) %d' % pick([1, -2, 127]), 'short': '(short) %d' % pick([3, -300]), 'float': pick(['0.5f', '3f'])}[t]
        if chance(0.12 if d else 0.03) : return 'null'
        if t in UNBOX: return self.value(UNBOX[t]) if t not in ('Byte', 'Short') else '(%s) %s' % (UNBOX[t], pick('1234'))
        if t == 'String': return pick(['""', '"a"', '"ab"', '"abc"', '"hello"', '"zz"'])
        cs = u.concrete(t)
        if d > 3: cs = [c for c in cs if not u.isrecord(c)] or ['null']
        c = pick(cs)
        if c == 'null': return 'null'
        if c != t: return self.value(c, d) if c in UNBOX or c == 'String' else self.made(c, d)
        return self.made(c, d)
    def made(self, c, d):
        u = self.u
        if isinstance(c, str) and c in u.enums: return '%s.%s' % (c, pick(u.enums[c]))
        if isinstance(c, str) and c in u.classes: return pick(['new %s(%d)', 'new %s(%d) {}'] if u.classes[c] == 'open' else ['new %s(%d)']) % (c, R.randrange(9))
        return 'new %s(%s)' % (u.text(c) if isinstance(c, tuple) else c, ', '.join(self.value(t, d + 1) for _, t in u.components(c)))
    # -- patterns: (text, bindings [(name, type)], total for the type asked)
    def whole(self, t, of, nested=True):
        """a pattern of type t, whole, where a value of type `of` stands"""
        if nested and chance(0.2): return '_', []
        x = self.fresh()
        if nested and chance(0.35): return 'var ' + x, [(x, of)]
        if chance(0.08): return '%s _' % self.u.text(t), []
        return '%s %s' % (self.u.text(t), x), [(x, t)]
    def cover(self, t, d=0):
        """patterns that together cover t, the most special first"""
        u = self.u
        if t in PRIM: return [self.whole(t, t)]
        p = u.permitted(t)
        if p and (d == 0 or chance(0.55)) and d < 4:
            r = []
            for q in p: r += self.cover(q, d + 1)
            if chance(0.5): R.shuffle(r)
            return r
        if u.isrecord(t) and chance(0.65) and d < 4 and u.components(t):
            cs = u.components(t)
            i = R.randrange(len(cs))
            r = []
            for q, b in self.cover(cs[i][1], d + 1):
                parts, binds = [], []
                for j, (_, ct) in enumerate(cs):
                    w, wb = (q, b) if i == j else self.whole(ct, ct)
                    parts.append(w); binds += wb
                r.append(('%s(%s)' % (self.recordname(t), ', '.join(parts)), binds))
            return r
        w = self.whole(t, t, d > 0)
        return [w]
    def recordname(self, t): return t if isinstance(t, str) else t[0] if chance(0.7) else self.u.text(t)
    def some(self, t, d=0):
        """a pattern some values of t match"""
        u = self.u
        if t in PRIM: return self.whole(t, t)
        cs = u.concrete(t)
        if d and chance(0.2): return self.whole(t, t)
        c = pick(cs)
        if isinstance(c, tuple) and not isinstance(t, tuple):
            # out of an Object only a wildcard's or the record's own form
            if chance(0.5): x = self.fresh(); return '%s<%s> %s' % (c[0], ', '.join('?' * len(c[1])), x), [(x, 'Object')]
            parts = [('_', []) if chance(0.3) else (lambda x: ('var ' + x, [(x, 'Object')]))(self.fresh()) for _ in u.components(c)]
            return '%s(%s)' % (c[0], ', '.join(p for p, _ in parts)), [b for _, bs in parts for b in bs]
        if u.isrecord(c) and chance(0.7) and d < 3:
            parts = [self.some(ct, d + 1) for _, ct in u.components(c)]
            return '%s(%s)' % (self.recordname(c), ', '.join(p for p, _ in parts)), [b for _, bs in parts for b in bs]
        if chance(0.2) and isinstance(c, str):
            ups = [s for s in ['Record', 'Number', 'CharSequence', 'Comparable<?>'] + u.names if u.under(c, s) and s != t]
            if ups: c = pick(ups)
        x = self.fresh()
        return '%s %s' % (u.text(c), x), [(x, c)]
    # -- what is said of the bindings
    def show(self, bs, tag):
        parts = ['"%s"' % tag]
        for x, t in bs:
            c = R.randrange(6)
            if t in ('int', 'long', 'byte', 'short', 'double', 'float') and c < 3: parts.append(pick(['(%s + 1)', '%s * 2', '(%s - 3)', '-%s']) % x)
            elif t == 'char' and c < 2: parts.append(pick(['(char) (%s + 1)', '(%s + 1)', 'Character.toUpperCase(%s)']) % x)
            elif t == 'String' and c == 0: parts.append('%s.length()' % x)
            elif t == 'Integer' and c == 0: parts.append('(%s + 1)' % x)
            elif isinstance(t, str) and t in self.u.enums and c < 2: parts.append(pick(['%s.name()', '%s.ordinal()']) % x)
            elif self.u.isrecord(t) and c < 2 and self.u.components(t): parts.append('%s.%s()' % (x, pick(self.u.components(t))[0]))
            elif c == 5 and t not in PRIM: parts.append('(%s == null ? "none" : %s)' % (x, x))
            else: parts.append(x)
        return ' + ":" + '.join(parts)
    def test(self, bs, d=0):
        """a boolean of the bindings"""
        if not bs: return pick(['LIMIT > %d', '(hits + 1) %% 2 == %d']) % R.randrange(2)
        x, t = pick(bs)
        if chance(0.12) and d < 2: return '(%s %s %s)' % (self.test(bs, d + 1), pick(['&&', '||']), self.test(bs, d + 1))
        if chance(0.08) and d < 2: return '!(%s)' % self.test(bs, d + 1)
        if t in ('int', 'long', 'byte', 'short', 'double', 'float'): return '%s %s %d' % (x, pick(['>', '<', '==', '!=', '>=']), pick([0, 1, 2, 3]))
        if t == 'char': return "%s %s 'b'" % (x, pick(['>', '<', '==']))
        if t == 'boolean': return pick(['%s', '!%s']) % x
        if t == 'String': return pick(['%s != null && %s.length() > 1', '"a".equals(%s)', '%s == null', '%s instanceof String']).replace('%s', x)
        if t == 'Integer': return pick(['%s != null && %s > 1', '%s == null', 'java.util.Objects.equals(%s, 2)']).replace('%s', x)
        if t in ('Boolean', 'Character', 'Long', 'Double', 'Byte', 'Short', 'Float'): return '%s != null' % x
        if t in ('Record', 'Number', 'CharSequence', 'Comparable<?>'): return '%s != null && %s.hashCode() != 7' % (x, x)
        p, b = self.some(t, 1)
        if p == '_' or p.startswith('var ') or p.endswith(' _') : return '%s != null' % x
        if b and chance(0.5): return '%s instanceof %s && %s' % (x, p, self.test(b, d + 1))
        return '%s instanceof %s' % (x, p)
    def labels(self, t, exhaustive):
        """[(label, bindings, guarded)] of a switch over t"""
        r = []
        for _ in range(pick([0, 1, 1, 2, 3, 4])):
            if isinstance(t, str) and t in self.u.sealed and self.u.enums and chance(0.15):
                e = pick(list(self.u.enums))
                if self.u.under(e, t):
                    r.append(('%s.%s' % (e, pick(self.u.enums[e])), [], None)); continue
            p, b = self.some(t)
            if p == '_' or p.startswith('var '): continue
            r.append((p, b, self.test(b) if chance(0.6) else None))
        if exhaustive:
            c = self.cover(t)
            if len(c) == 1 and (c[0][0] == '_'): c = [self.whole(t, t, False)]
            mixed = []
            for p, b in c:
                if chance(0.15): mixed.append((p.replace('_', '_'), b, self.test(b)))   # guarded, so the next must cover: added below
                mixed.append((p, b, None)) if not (mixed and mixed[-1][0] == p) else mixed.append((self.again(p), None, None))
            r += mixed
        # two cases of no bindings may share a body
        return r
    def again(self, p): return p
    def switch(self, t, v, form):
        u = self.u
        exhaustive = t != 'Object' and chance(0.6)
        ls = self.labels(t, exhaustive)
        used, cases = set(), []
        for p, b, g in ls:
            if b is None: continue
            key = p if not b else None
            if key and key in used and not g: continue
            if key and not g: used.add(key)
            cases.append(('case ' + p + (' when ' + g if g else ''), b))
        null = pick([None, None, None, 'null', 'default'])
        dflt = 'case null, default' if null == 'default' and not exhaustive else 'default'
        if null == 'null': cases.insert(R.randrange(len(cases) + 1), ('case null', []))
        if not exhaustive:
            at = len(cases) if chance(0.8) or True else 0
            cases.insert(at, (dflt, []))
        body = []
        for i, (l, b) in enumerate(cases):
            s = self.show(b, 'k%d' % i)
            if form == 'arrow':
                c = R.randrange(9)
                if c < 6: body.append('%s -> %s;' % (l, s))
                elif c == 6: body.append('%s -> { String w = %s; yield w + "!"; }' % (l, s))
                elif c == 7: body.append('%s -> { hits++; if (hits %% 3 == 0) { yield "third"; } yield %s; }' % (l, s))
                else: body.append('%s -> throw new IllegalStateException(%s);' % (l, s))
            elif form == 'colon':
                if chance(0.7): body.append('%s: yield %s;' % (l, s))
                else: body.append('%s: { hits += 2; yield %s; }' % (l, s))
            elif form == 'stmt':
                c = R.randrange(5)
                if c < 3: body.append('%s -> r = %s;' % (l, s))
                elif c == 3: body.append('%s -> { r = %s; if (r.length() > 4) break; r += "short"; }' % (l, s))
                else: body.append('%s -> { return %s; }' % (l, s))
            else:
                c = R.randrange(4)
                if c < 2: body.append('%s: r = %s; break;' % (l, s))
                elif c == 2: body.append('%s: return %s;' % (l, s))
                else: body.append('%s: r += %s; if (r.isEmpty()) { break; } r += "."; break;' % (l, s))
        return '\n            '.join(body)
    def one(self, i):
        u = self.u
        t = pick(u.names * 3 + ['Object', 'Object'] + list(u.records)[:3] + [u.generictype(), u.generictype()] + ['Number', 'CharSequence', 'Comparable<?>'][:pick([0, 0, 1, 3])])
        T = u.text(t)
        form = R.randrange(12)
        if form < 4: src = 'static String t%d(%s v) {\n        return switch (v) {\n            %s\n        };\n    }' % (i, T, self.switch(t, 'v', pick(['arrow', 'arrow', 'colon'])))
        elif form < 6: src = 'static String t%d(%s v) {\n        String r = "";\n        switch (v) {\n            %s\n        }\n        return r + "after";\n    }' % (i, T, self.switch(t, 'v', pick(['stmt', 'old'])))
        elif form == 6:
            parts = []
            for j in range(pick([2, 3, 4])):
                p, b = self.some(t)
                if p == '_' or p.startswith('var '): p, b = ((lambda x: ('Object ' + x, [(x, 'Object')]))(self.fresh()))
                g = ' && ' + self.test(b) if chance(0.4) else ''
                parts.append('if (v instanceof %s%s) { return %s; }' % (p, g, self.show(b, 'i%d' % j)))
            src = 'static String t%d(%s v) {\n        %s\n        return "no " + v;\n    }' % (i, T, '\n        '.join(parts) if chance(0.5) else '\n        else '.join(parts))
        elif form == 7:
            p, b = self.some(t)
            if p == '_' or p.startswith('var '): p, b = ((lambda x: ('Object ' + x, [(x, 'Object')]))(self.fresh()))
            q, c = self.some(t)
            if q == '_' or q.startswith('var '): q, c = ((lambda x: ('Object ' + x, [(x, 'Object')]))(self.fresh()))
            src = ('static String t%d(%s v) {\n        if (!(v instanceof %s%s)) {\n            return "not " + (v instanceof %s ? %s : "either");\n        }\n        return %s;\n    }'
                % (i, T, p, ' && ' + self.test(b) if chance(0.5) else '', q, self.show(c, 'q'), self.show(b, 'n')))
        elif form == 8:
            p, b = self.some(t)
            if p == '_' or p.startswith('var '): p, b = ((lambda x: ('Object ' + x, [(x, 'Object')]))(self.fresh()))
            src = ('static String t%d(%s v) {\n        String r = "";\n        for (Object o : new Object[] {v, "s", 4, null, v}) {\n            if (!(o instanceof %s)) { r += "-"; continue; }\n            r += %s;\n        }\n        return r;\n    }'
                % (i, T, (lambda x: x)(p), self.show(b, 'l')))
            if isinstance(t, tuple): src = src.replace('Object o : new Object[] {v, "s", 4, null, v}', '%s o : java.util.Arrays.asList(v, null, v)' % T)
        elif form == 9:
            f = pick(['java.util.function.Function<%s, String>' % T])
            src = 'static String t%d(%s v) {\n        int base = hits;\n        %s f = z -> switch (z) {\n            %s\n        };\n        return f.apply(v) + (hits - base);\n    }' % (i, T, f, self.switch(t, 'z', 'arrow'))
        elif form == 10:
            p, b = self.some(t)
            if p == '_' or p.startswith('var '): p, b = ((lambda x: ('Object ' + x, [(x, 'Object')]))(self.fresh()))
            src = 'static String t%d(%s v) {\n        boolean b = v instanceof %s%s;\n        String s = v instanceof %s ? %s : "no";\n        return b + s;\n    }' % (i, T, p, ' && ' + self.test(b) if chance(0.6) else '', (lambda q: q[0])(self.renamed(p, b)), self.show(self.renamed(p, b, True)[1], 'c'))
        else:
            src = ('static String t%d(%s v) {\n        StringBuilder sb = new StringBuilder();\n        sb.append("a").append(switch (v) {\n            %s\n        }).append(v == null);\n        return sb.toString();\n    }'
                % (i, T, self.switch(t, 'v', pick(['arrow', 'colon']))))
        vals = [self.value(t) for _ in range(9)] + ['null']
        call = '\n'.join('        try { G.out("t%d.%d " + t%d(%s)); } catch (RuntimeException e) { G.out("t%d.%d " + G.said(e)); }' % (i, j, i, x if x != 'null' else '(%s) null' % T, i, j) for j, x in enumerate(vals))
        return '    //<<%d\n    %s\n    static void r%d() {\n%s\n    }\n    //>>%d' % (i, src, i, call, i)
    def renamed(self, p, b, keep=False):
        import re
        q = p
        c = []
        for x, t in b:
            q = re.sub(r'\b%s\b' % x, x + 'b', q); c.append((x + 'b', t))
        return q, c
    def source(self, tests):
        u = self.u
        name = 'Pt%d' % self.n
        o = ['import java.util.*;', 'public class %s {' % name, '''    static int hits; static final int LIMIT = 1;
    static class G {
        static void out(String s) { System.out.println(s); }
        static String said(RuntimeException e) { return e.getClass().getName() + (e instanceof NullPointerException ? "" : " " + e.getMessage()) + (e.getCause() == null ? "" : " by " + e.getCause().getClass()); }
    }
    record Box<T>(T v) { }
    record Pair<A, B>(A a, B b) { }
    sealed interface Opt<T> permits Some, None { }
    record Some<T>(T v) implements Opt<T> { }
    record None<T>() implements Opt<T> { }
    sealed interface Tree<T> permits Leaf, Node { }
    record Leaf<T>(T v) implements Tree<T> { }
    record Node<T>(Tree<T> l, Tree<T> r) implements Tree<T> { }''']
        for s in u.names:
            o.append('    sealed interface %s%s permits %s { }' % (s, ' extends ' + ', '.join(u.above[s]) if u.above[s] else '', ', '.join(u.sealed[s])))
        for r, cs in u.records.items():
            body = []
            for c, t in cs:
                if (r, c) in u.odd: body.append('public %s %s() { return %s; }' % (u.text(t), c, u.odd[(r, c)]))
            if cs and cs[0][1] == 'int' and chance(0.2): body.append('%s { if (%s < 0) { %s = 9; } }' % (r, cs[0][0], cs[0][0]))
            o.append('    record %s(%s) implements %s { %s }' % (r, ', '.join('%s %s' % (u.text(t), c) for c, t in cs), ', '.join(u.above[r]), ' '.join(body)))
        for e, cs in u.enums.items():
            o.append('    enum %s implements %s { %s }' % (e, ', '.join(u.above[e]), ', '.join(c if chance(0.8) else c + ' { }' for c in cs)))
        for c, k in u.classes.items():
            o.append('    static %s class %s implements %s { final int n; %s(int n) { this.n = n; } public String toString() { return "%s" + n; } }' % ('final' if k == 'final' else 'non-sealed', c, ', '.join(u.above[c]), c, c))
        for i in range(tests): o.append(self.one(i))
        o.append('    public static void main(String[] args) {')
        o += ['        r%d(); //==%d' % (i, i) for i in range(tests)]
        o += ['    }', '}']
        return name, '\n'.join(o)

if __name__ == '__main__':
    seed, programs, tests, out = int(sys.argv[1]), int(sys.argv[2]), int(sys.argv[3]), sys.argv[4]
    R.seed(seed)
    with open(out, 'w') as f:
        for n in range(programs):
            name, text = Program(n).source(tests)
            f.write('//// %s\n%s\n' % (name, text))
