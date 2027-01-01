#!/usr/bin/env python3
"""Random Java programs of functions a thread is suspended in. usage: suspending.py SEED TESTS OUT [nulls]

Each test is a method of random statements over its locals, its instance's fields or its class's
static ones, volatile or not: what an expression reads ahead of a call that sleeps and sets what it
can, and what runs on the way out of loops, try, try-with-resources (a close that throws, or
sleeps) and synchronized. One thread runs them; another was started, so that on wasm the program is
one whose threads take turns. `nulls` adds null receivers, indices out of range and divisions by
zero. OUT is one Main.java, its output a JDK's to compare."""
import random, sys

seed = int(sys.argv[1]); tests = int(sys.argv[2]); out = sys.argv[3]
nulls = 'nulls' in sys.argv[4:]
def IX():
    return '7' if nulls and R.random() < .15 else '3'
R = random.Random(seed)

DIV = ['+', '-', '*', '^', '+', '-', '*', '^', '/', '%', '<<', '>>'] if nulls else ['+', '-', '*', '^', '<<', '>>>']

class Ctx:
    def __init__(self):
        self.loops = []      # labels of loops around
        self.k = 0
        self.ro = []         # read only ints (loop counters, pattern bindings)
        self.depth = 0
        self.intry = 0
        self.label = 0
        self.switching = 0
        self.helping = False

def pick(*alts):
    """weighted choice of thunks: (weight, thunk)"""
    total = sum(w for w, _ in alts)
    x = R.random() * total
    for w, f in alts:
        x -= w
        if x < 0:
            return f()
    return alts[-1][1]()

def I(c, d):
    if d <= 0:
        return pick((2, lambda: str(R.randint(-9, 9)) if R.random() < .6 else str(R.choice([100, 1000, -70000, 3]))),
                    (4, lambda: R.choice(['i', 'j'])), (2, lambda: R.choice(['si', 'vi', 'n.v', 'm.v', 'sn.v', 'FN.v'])),
                    (1, lambda: R.choice(c.ro) if c.ro else 'i'), (1, lambda: 'bi'), (1, lambda: 'a[%d]' % R.randint(0, 3)),
                    (1, lambda: 'sa[%d]' % R.randint(0, 3)), (1, lambda: 'late(%d)' % R.randint(0, 9)))
    e = d - 1
    return pick(
        (6, lambda: '(%s %s %s)' % (I(c, e), R.choice(['+', '-', '*', '^', '+']), I(c, e))),
        (1, lambda: '(%s %% %s)' % (I(c, e), R.choice(['7', '(%s | 1)' % I(c, e - 1)]))),
        (1, lambda: '(%s << (%s & 3))' % (I(c, e), I(c, e - 1))),
        (5, lambda: 'late(%s)' % I(c, e)),
        (2, lambda: 'quick(%s)' % I(c, e)),
        (4, lambda: '(%s = %s)' % (R.choice(['i', 'j']), I(c, e))),
        (2, lambda: '(%s = %s)' % (R.choice(['si', 'vi', 'n.v', 'sn.v', 'm.v', 'm.w', 'bi']), I(c, e))),
        (2, lambda: '(%s %s= %s)' % (R.choice(['i', 'j', 'si', 'vi', 'n.v', 'sn.v', 'm.w', 'bi']), R.choice('+-*^'), I(c, e))),
        (1, lambda: R.choice(['i++', '++j', 'si--', '--vi', 'n.v++', '++sn.v', 'm.w--', 'bi++'])),
        (2, lambda: '%s[%s & %s]' % (A(c, e), I(c, e), IX())),
        (2, lambda: '(%s[%s & %s] = %s)' % (A(c, e - 1), I(c, e - 1), IX(), I(c, e))),
        (2, lambda: '(%s[%s & %s] %s= %s)' % (A(c, e - 1), I(c, e - 1), IX(), R.choice(DIV), I(c, e))),
        (1, lambda: '%s[%s & 3]%s' % (A(c, e - 1), I(c, e - 1), R.choice(['++', '--']))),
        (2, lambda: '(%s ? %s : %s)' % (B(c, e), I(c, e), I(c, e))),
        (3, lambda: '%s.link(%s, %s)' % (N(c, e), I(c, e), N(c, e))),
        (2, lambda: '%s.slow(%s)' % (N(c, e), I(c, e))),
        (1, lambda: '%s.v' % N(c, e)),
        (1, lambda: '(%s.v = %s)' % (N(c, e), I(c, e))),
        (1, lambda: '(%s.w %s= %s)' % (N(c, e), R.choice('+-*^'), I(c, e))),
        (2, lambda: 'add3(%s, %s, %s)' % (I(c, e), I(c, e), I(c, e))),
        (1, lambda: 'sum(%s, %s, %s)' % (I(c, e), I(c, e), I(c, e))),
        (1, lambda: '%s.length()' % S(c, e)),
        (1, lambda: '(int) %s' % L(c, e)),
        (1, lambda: '(int) %s' % D(c, e)),
        (2, lambda: '%s.apply(%s, %s)' % (O(c, e), I(c, e), I(c, e))),
        (1, lambda: '%s.get(%s & 1)' % (Q(c, e), I(c, e))),
        (1, lambda: '%s.set(%s & 1, %s)' % (Q(c, e), I(c, e), I(c, e))),
        (1, lambda: switch(c, e, I)),
        (1, lambda: inst(c, e)),
        (1, lambda: 'Math.max(%s, %s)' % (I(c, e), I(c, e))),
        (2, lambda: '(int) (%s %s= %s)' % (R.choice(['i', 'j', 'si', 'vi', 'n.v', 'sn.v', 'm.w', 'sh', 'by', 'ch']), R.choice(DIV), I(c, e))),
        (2, lambda: '(%s[%s & 1][%s & 3] %s %s)' % (R.choice(['g', 'sg', '(g = sg)', 'lateg(g)']), I(c, e - 1), I(c, e - 1), R.choice(['=', '+=', '*=']), I(c, e))),
        (1, lambda: 'g[%s & 1][%s & 3]' % (I(c, e), I(c, e))),
        (1, lambda: '(switch (%s) { case "p", "s" -> %s; case "sp" -> %s; default -> %s; })' % (S(c, e - 1), I(c, e - 1), I(c, e - 1), I(c, e - 1))),
        (1, lambda: 'help%d(%s, %s, %s, %s)' % (R.randint(0, HELP - 1), I(c, e), I(c, e), S(c, e), N(c, e)) if HELP and not c.helping else 'late(%s)' % I(c, e)),
        (1, lambda: '%s.size()' % Q(c, e)),
        (1, lambda: '(int) ((char) (int) %s)' % I(c, e)),
        (1, lambda: 'map.getOrDefault(%s & 3, (int) %s)' % (I(c, e), I(c, e))),
        (1, lambda: 'map.merge(%s & 3, (int) %s, (x, y) -> x - y)' % (I(c, e), I(c, e))),
        (2, lambda: guarded(c, e)),
        (1, lambda: yielded(c, e)),
        (1, lambda: '%s.locked(%s)' % (N(c, e), I(c, e))),
        (1, lambda: 'new Made(%s).total(%s)' % (I(c, e), I(c, e))),
        (1, lambda: 'Stream.of(%s, %s, %s).map(x -> lateu(x) * 2).reduce(%s, (x, y) -> x - lateu(y))' % (I(c, e), I(c, e), I(c, e), I(c, e))),
        (1, lambda: 'maybe(%s)' % I(c, e)),
    )

def guarded(c, d):
    c.k += 1
    x = 'x%d' % c.k
    o = pick((2, lambda: 'box(%s)' % I(c, d)), (1, lambda: 'box(%s)' % S(c, d)), (1, lambda: '(Object) %s' % N(c, d)))
    c.ro.append(x)
    # a guard reads no local that is assigned, and assigns nothing itself
    than = R.choice(['si', 'vi', 'sn.v', 'FN.v', 'late(3)', 'late(si)', 'quick(vi)'])
    guard = R.choice(['lateb(%s > %s)' % (x, than), '%s > %s' % (x, than), '(%s & 1) == 0 && lateb(%s != 2)' % (than, x)])
    then = I(c, d)
    c.ro.pop()
    return '(switch (%s) { case Integer %s when %s -> %s; case Integer %s -> %s + 1; case Node %s when lateb(%s.v > 3) -> %s; default -> %s; })' % (
        o, x, guard, then, x, x, x, x, I(c, d - 1), I(c, d - 1))

def yielded(c, d):
    def given():
        x = I(c, d)
        return '0 + ' + x if x.startswith('(') else x      # yield (x) is a call
    return '(switch (%s & 1) { case 0 -> { log("y" + %s); yield %s; } default -> { try { yield %s; } finally { log("f" + %s); } } })' % (
        I(c, d - 1), I(c, d - 1), given(), given(), I(c, d - 1))

def inst(c, d):
    c.k += 1
    x = 'x%d' % c.k
    o = pick((2, lambda: 'box(%s)' % I(c, d)), (1, lambda: 'box(%s)' % S(c, d)), (1, lambda: '(Object) %s' % N(c, d)))
    c.ro.append(x)
    then = I(c, d)
    c.ro.pop()
    return '(%s instanceof Integer %s ? %s : %s)' % (o, x, then, I(c, d))

def switch(c, d, G):
    arms = ''.join('case %d -> %s; ' % (k, G(c, d - 1)) for k in range(R.randint(1, 3)))
    return '(switch (%s & 3) { %sdefault -> %s; })' % (I(c, d - 1), arms, G(c, d - 1))

def L(c, d):
    if d <= 0:
        return pick((1, lambda: '%dL' % R.randint(-5, 5)), (3, lambda: 'l'), (1, lambda: 'sl'), (1, lambda: 'latel(%dL)' % R.randint(0, 9)))
    e = d - 1
    return pick((3, lambda: '(%s %s %s)' % (L(c, e), R.choice('+-*'), L(c, e))), (2, lambda: '(%s + %s)' % (L(c, e), I(c, e))),
                (3, lambda: '(l = %s)' % L(c, e)), (1, lambda: '(sl = %s)' % L(c, e)), (1, lambda: '(%s += %s)' % (R.choice(['l', 'sl']), L(c, e))),
                (3, lambda: 'latel(%s)' % L(c, e)), (1, lambda: 'l++'), (1, lambda: '(long) %s' % I(c, e)),
                (1, lambda: '(%s ? %s : %s)' % (B(c, e), L(c, e), L(c, e))))

def D(c, d):
    if d <= 0:
        return pick((1, lambda: '%d.5' % R.randint(-5, 5)), (3, lambda: 'd'), (1, lambda: 'sd'), (1, lambda: 'lated(%d.25)' % R.randint(0, 9)))
    e = d - 1
    return pick((3, lambda: '(%s %s %s)' % (D(c, e), R.choice('+-*'), D(c, e))), (2, lambda: '(%s + %s)' % (D(c, e), I(c, e))),
                (3, lambda: '(d = %s)' % D(c, e)), (1, lambda: '(sd = %s)' % D(c, e)), (1, lambda: '(%s += %s)' % (R.choice(['d', 'sd']), D(c, e))),
                (3, lambda: 'lated(%s)' % D(c, e)), (1, lambda: 'd++'), (1, lambda: '(%s ? %s : %s)' % (B(c, e), D(c, e), D(c, e))))

def S(c, d):
    if d <= 0:
        return pick((2, lambda: '"%s"' % R.choice('pqrxyz')), (4, lambda: R.choice(['s', 't'])), (2, lambda: R.choice(['ss', 'n.s', 'sn.s', 'm.s'])),
                    (1, lambda: 'lates("%s")' % R.choice('abc')))
    e = d - 1
    return pick(
        (4, lambda: '(%s + %s)' % (S(c, e), S(c, e))),
        (3, lambda: '(%s + "," + %s)' % (S(c, e), I(c, e))),
        (2, lambda: '(%s + %s + %s)' % (I(c, e), S(c, e), I(c, e))),
        (1, lambda: '(%s + %s + %s + %s)' % (S(c, e - 1), L(c, e - 1), D(c, e - 1), B(c, e - 1))),
        (1, lambda: '(%s + %s)' % (S(c, e), N(c, e))),
        (3, lambda: 'lates(%s)' % S(c, e)),
        (4, lambda: '(%s = %s)' % (R.choice(['s', 't']), S(c, e))),
        (2, lambda: '(%s = %s)' % (R.choice(['ss', 'n.s', 'sn.s', 'm.s']), S(c, e))),
        (2, lambda: '(%s += %s)' % (R.choice(['s', 't', 'ss', 'n.s', 'sn.s']), pick((1, lambda: S(c, e)), (1, lambda: I(c, e))))),
        (1, lambda: '(%s ? %s : %s)' % (B(c, e), S(c, e), S(c, e))),
        (1, lambda: 'String.valueOf((int) %s)' % I(c, e)),
        (1, lambda: '%s.concat(%s)' % (S(c, e), S(c, e))),
        (1, lambda: 'new StringBuilder(%s).append((int) %s).append(%s).toString()' % (S(c, e), I(c, e), S(c, e))),
        (1, lambda: 'String.format("%%d/%%s/%%d", %s, %s, %s)' % (I(c, e), S(c, e), I(c, e))),
        (1, lambda: 'new T3(%s, %s, %s).toString()' % (I(c, e), S(c, e), N(c, e))),
        (1, lambda: 'text(%s, %s, %s)' % (S(c, e), I(c, e), S(c, e))),
        (1, lambda: '%s.name(%s)' % (N(c, e), S(c, e))),
        (1, lambda: 'Arrays.toString(%s)' % A(c, e)),
        (1, lambda: switch(c, e, S)),
    )

def N(c, d):
    if d <= 0:
        return pick((4, lambda: R.choice(['n', 'm'])), (2, lambda: 'sn'), (1, lambda: 'FN'), (1 if nulls else 0, lambda: R.choice(['n.next', 'sn.next', 'm.next'])), (1, lambda: 'laten(n)'))
    e = d - 1
    return pick(
        (3, lambda: 'new Node(%s, %s)' % (I(c, e), S(c, e))),
        (1, lambda: 'new Sub(%s, %s)' % (I(c, e), S(c, e))),
        (4, lambda: '(%s = %s)' % (R.choice(['n', 'm']), N(c, e))),
        (2, lambda: '(%s = %s)' % (R.choice(['sn', 'n.next', 'sn.next'] if nulls else ['sn']), N(c, e))),
        (3, lambda: 'laten(%s)' % N(c, e)),
        (1, lambda: '(%s ? %s : %s)' % (B(c, e), N(c, e), N(c, e))),
        (1, lambda: '%s.self(%s)' % (N(c, e), I(c, e))),
        (1 if nulls else 0, lambda: '%s.next' % N(c, e)),
        (1 if nulls else 0, lambda: '((Node) null)'),
    )

def A(c, d):
    if d <= 0:
        return pick((4, lambda: R.choice(['a', 'b'])), (2, lambda: 'sa'), (1, lambda: R.choice(['n.cells', 'sn.cells'])), (1, lambda: 'latea(a)'))
    e = d - 1
    return pick(
        (2, lambda: 'new int[] {%s, %s, %s, %s}' % (I(c, e), I(c, e), I(c, e), I(c, e))),
        (4, lambda: '(%s = %s)' % (R.choice(['a', 'b']), A(c, e))),
        (1, lambda: '(sa = %s)' % A(c, e)),
        (2, lambda: 'latea(%s)' % A(c, e)),
        (1, lambda: '%s.cells' % N(c, e)),
        (1, lambda: '%s.clone()' % A(c, e)),
        (1, lambda: '(%s ? %s : %s)' % (B(c, e), A(c, e), A(c, e))),
    )

def Q(c, d):
    if d <= 0:
        return pick((3, lambda: 'q'), (1, lambda: 'sq'))
    e = d - 1
    return pick((1, lambda: '(q = %s)' % Q(c, e)), (1, lambda: '(sq = %s)' % Q(c, e)),
                (2, lambda: 'new ArrayList<>(List.of(%s, %s))' % (I(c, e), I(c, e))))

def O(c, d):
    if d <= 0:
        return pick((3, lambda: 'op'), (1, lambda: 'sop'))
    e = d - 1
    return pick((2, lambda: '(op = %s)' % O(c, e)), (1, lambda: 'ops(%s)' % I(c, e)), (1, lambda: 'op'), (1, lambda: '(sop = %s)' % O(c, e)))

def B(c, d):
    if d <= 0:
        return pick((1, lambda: '(i < j)'), (1, lambda: 'z'), (1, lambda: '(si > i)'), (1, lambda: 'lateb(z)'))
    e = d - 1
    return pick(
        (4, lambda: '(%s %s %s)' % (I(c, e), R.choice(['<', '<=', '==', '!=', '>']), I(c, e))),
        (1, lambda: '(%s && %s)' % (B(c, e), B(c, e))),
        (1, lambda: '(%s || %s)' % (B(c, e), B(c, e))),
        (1, lambda: '(%s %s %s)' % (B(c, e), R.choice('&|^'), B(c, e))),
        (1, lambda: '!%s' % B(c, e)) ,
        (1, lambda: '(z = %s)' % B(c, e)),
        (1, lambda: '%s.equals(%s)' % (S(c, e), S(c, e))),
        (1, lambda: '(%s == %s)' % (N(c, e), N(c, e))),
        (2, lambda: 'lateb(%s)' % B(c, e)),
    ) if d > 0 else 'z'

def block(c, d, ind, n=None):
    lines = []
    for _ in range(n if n is not None else R.randint(1, 3)):
        lines += stmt(c, d, ind)
    if R.random() < .35:
        lines += jump(c, ind)
    return lines

def jump(c, ind):
    p = '    ' * ind
    alts = [(1, lambda: 'return "ret " + %s;' % S(c, 1)), (1, lambda: 'throw new IllegalStateException("thrown " + %s);' % I(c, 1))]
    if c.loops:
        lab = R.choice(c.loops)
        alts += [(2, lambda: 'break %s;' % lab), (2, lambda: 'continue %s;' % lab)]
    j = pick(*alts)
    return [p + 'if (%s) {' % B(c, 1), p + '    ' + j, p + '}']

def stmt(c, d, ind):
    p = '    ' * ind
    e = d
    if d <= 0:
        return pick(
            (3, lambda: [p + '%s = %s;' % (R.choice(['i', 'j', 'si', 'n.v']), I(c, 3))]),
            (3, lambda: [p + '%s = %s;' % (R.choice(['s', 't', 'ss', 'n.s']), S(c, 3))]),
            (1, lambda: [p + '%s = %s;' % (R.choice(['n', 'm', 'sn']), N(c, 2))]),
            (1, lambda: [p + '%s = %s;' % (R.choice(['a', 'b', 'sa']), A(c, 2))]),
            (1, lambda: [p + 'l = %s;' % L(c, 2)]), (1, lambda: [p + 'd = %s;' % D(c, 2)]),
            (2, lambda: [p + '%s[%s & 3] = %s;' % (A(c, 1), I(c, 2), I(c, 2))]),
            (1, lambda: [p + '%s %s= %s;' % (R.choice(['i', 'j', 'si', 'vi', 'n.v', 'sn.w']), R.choice('+-*^'), I(c, 3))]),
            (1, lambda: [p + 'log(%s);' % S(c, 2)]),
            (1, lambda: [p + 'q.add(%s);' % I(c, 2)]),
            (1, lambda: [p + 'pause();']),
        )
    def loop():
        c.label += 1; c.k += 1
        lab = 'L%d' % c.label; k = 'k%d' % c.k
        c.loops.append(lab); c.ro.append(k)
        body = block(c, d - 1, ind + 1)
        c.loops.pop(); c.ro.pop()
        return [p + '%s: for (int %s = 0; %s < %d; %s++) {' % (lab, k, k, R.randint(1, 3), k)] + body + [p + '}']
    def whil():
        c.label += 1; c.k += 1
        lab = 'L%d' % c.label; k = 'k%d' % c.k
        c.loops.append(lab); c.ro.append(k)
        body = block(c, d - 1, ind + 2)
        c.loops.pop(); c.ro.pop()
        return [p + '{', p + '    int %s = 0;' % k, p + '    %s: while (%s++ < 3 && %s) {' % (lab, k, B(c, 1))] + body + [p + '    }', p + '}']
    def each():
        c.label += 1; c.k += 1
        lab = 'L%d' % c.label; k = 'v%d' % c.k
        c.loops.append(lab); c.ro.append(k)
        body = block(c, d - 1, ind + 1)
        c.loops.pop(); c.ro.pop()
        over = pick((2, lambda: 'new int[] {%s, %s}' % (I(c, 1), I(c, 1))), (1, lambda: 'List.copyOf(q)'), (1, lambda: 'List.of(%s, %s, %s)' % (I(c, 1), I(c, 1), I(c, 1))), (1, lambda: 'new ArrayList<>(%s)' % Q(c, 1)), (2, lambda: 'new Slow(%s & 3)' % I(c, 1)))
        return [p + '%s: for (int %s : %s) {' % (lab, k, over)] + body + [p + '}']
    def dow():
        c.label += 1; c.k += 1
        lab = 'L%d' % c.label; k = 'k%d' % c.k
        c.loops.append(lab); c.ro.append(k)
        body = block(c, d - 1, ind + 2)
        c.loops.pop(); c.ro.pop()
        return [p + '{', p + '    int %s = 0;' % k, p + '    %s: do {' % lab] + body + [p + '    } while (%s++ < 2 && %s);' % (k, B(c, 1)), p + '}']
    def iff():
        r = [p + 'if (%s) {' % B(c, 2)] + block(c, d - 1, ind + 1) + [p + '}']
        if R.random() < .5:
            r += [p + 'else {'] + block(c, d - 1, ind + 1) + [p + '}']
        return r
    def tried():
        c.k += 1
        x = 'e%d' % c.k
        r = [p + 'try {'] + block(c, d - 1, ind + 1) + [p + '}']
        kind = R.randint(0, 2)
        if kind != 1:
            r += [p + 'catch (%s %s) {' % (R.choice(['IllegalStateException', 'RuntimeException', 'Exception']), x), p + '    log("caught " + told(%s));' % x] + block(c, d - 1, ind + 1, 1) + [p + '}']
        if kind != 0:
            if R.random() < .7:
                r += [p + 'finally {', p + '    log("finally " + %s);' % I(c, 1)] + stmt(c, 0, ind + 1) + (jump(c, ind + 1) if R.random() < .25 else []) + [p + '}']
            else:
                r += [p + 'finally {', p + '    log("finally " + i);', p + '}']
        return r
    def resources():
        c.k += 1
        names = ['r%d' % c.k] + (['r%db' % c.k] if R.random() < .5 else [])
        heads = '; '.join('R %s = new R(%s, %s, %s)' % (x, S(c, 1) if R.random() < .5 else '"%s"' % x, R.choice(['true', 'false', B(c, 1)]), R.choice(['true', 'false', 'false'])) for x in names)
        r = [p + 'try (%s) {' % heads] + block(c, d - 1, ind + 1) + [p + '}']
        if R.random() < .4:
            r += [p + 'catch (%s e%d) {' % (R.choice(['IllegalStateException', 'RuntimeException']), c.k), p + '    log("caught " + told(e%d));' % c.k, p + '}']
        if R.random() < .3:
            r += [p + 'finally {', p + '    log("fin " + %s);' % I(c, 1), p + '}']
        return r
    def sync():
        return [p + 'synchronized (%s) {' % R.choice(['FN', 'n', 'LOCK', 'sn'])] + block(c, d - 1, ind + 1) + [p + '}']
    def sw():
        r = [p + 'switch (%s & 3) {' % I(c, 1)]
        for k in range(R.randint(1, 3)):
            r += [p + '    case %d -> {' % k] + block(c, d - 1, ind + 2, 1) + [p + '    }']
        return r + [p + '    default -> {'] + block(c, 0, ind + 2, 1) + [p + '    }', p + '}']
    return pick((3, lambda: stmt(c, 0, ind)), (2, loop), (1, whil), (1, each), (1, dow), (2, iff), (3, tried), (4, resources), (1, sync), (1, sw))

HEAD = '''import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class Main {
    interface Op {
        int apply(int a, int b) throws Exception;
    }

    record T3(Object a, Object b, Object c) {
    }

    static class Node {
        int v;
        volatile int w = 2;
        String s;
        Node next;
        int[] cells = {1, 2, 3, 4};

        Node(int v, String s) {
            this.v = v;
            this.s = s;
        }

        int link(int a, Node o) {
            return v * 3 + a * 5 + o.v;
        }

        int slow(int a) throws Exception {
            return v + (v = late(a)) * 2 + w;
        }

        synchronized int locked(int a) throws Exception {
            return v + (v = late(a)) * 2 + w + (w = a);
        }

        Node self(int a) {
            v ^= a;
            return this;
        }

        String name(String x) {
            return s + "." + x;
        }

        @Override
        public String toString() {
            return "<" + v + " " + w + " " + s + " " + Arrays.toString(cells) + ">";
        }
    }

    static final class Sub extends Node {
        final int kept;

        Sub(int v, String s) throws Exception {
            super(v + late(v) * 2, s + lates(s));
            this.kept = this.v + late(1) + this.v;
        }

        @Override
        int slow(int a) throws Exception {
            return kept + a;
        }

        @Override
        int link(int a, Node o) {
            return kept - a + o.v;
        }
    }

    static final class Made {
        int p = late(3) + si;
        int q;

        {
            q = p + late(4) + (p = late(5)) + p;
        }

        Made(int r) throws Exception {
            q += r + late(q) + p;
        }

        int total(int x) throws Exception {
            return p * 2 + q + late(x) + (q = x);
        }
    }

    static final class Slow implements Iterable<Integer> {
        final int count;

        Slow(int count) {
            this.count = count;
        }

        @Override
        public Iterator<Integer> iterator() {
            return new Iterator<>() {
                int at;

                @Override
                public boolean hasNext() {
                    return at < count;
                }

                @Override
                public Integer next() {
                    return at + (at = lateu(at + 1)) * 10;
                }
            };
        }
    }

    static final class R implements AutoCloseable {
        final String name;
        final boolean fails;
        final boolean naps;

        R(String name, boolean fails, boolean naps) {
            this.name = name;
            this.fails = fails;
            this.naps = naps;
            log("open " + name);
        }

        @Override
        public void close() {
            log("close " + name);
            if (naps) {
                lateu(1);
                log("closed " + name);
            }
            if (fails) {
                throw new IllegalStateException("close " + name);
            }
        }
    }

    static final Object LOCK = new Object();
    static final Node FN = new Node(40, "fn");
    static int si;
    static volatile int vi;
    static long sl;
    static double sd;
    static String ss;
    static Node sn;
    static int[] sa;
    static List<Integer> sq;
    static int[][] sg;
    static Op sop;
    static int c;
    static final StringBuilder out = new StringBuilder();

    static void log(String x) {
        if (x != null && x.length() > 200) {
            x = x.substring(0, 200) + "#" + x.hashCode();
        }
        out.append(x).append(';');
    }

    static String told(Throwable e) {
        String m = e instanceof NullPointerException ? "" : String.valueOf(e.getMessage());
        if (m.length() > 200) {
            m = m.substring(0, 200) + "#" + m.hashCode();
        }
        StringBuilder b = new StringBuilder(e.getClass().getSimpleName() + " " + m);
        for (Throwable x : e.getSuppressed()) {
            b.append(" +").append(x == e ? "ITSELF" : told(x));
        }
        return b.toString();
    }

    static void tick() {
        c++;
        si += c;
        vi = c;
        sl -= c;
        sd += 0.5;
        ss = "s" + c;
        sn = new Node(c, "t" + c);
        sa = new int[] {c, c + 1, c + 2, c + 3};
        sq = new ArrayList<>(List.of(c, -c));
        sg = new int[][] {{c, c, c, c}, {1, 2, 3, c}};
        FN.v = c;
        if ((c & 1) == 0) {
            sop = (a, b) -> a - b;
        }
        else {
            sop = (a, b) -> late(a) + b;
        }
    }

    static void pause() throws InterruptedException {
        if (c % 3 != 2) {
            Thread.sleep(1);
        }
        tick();
    }

    static int late(int x) throws InterruptedException {
        pause();
        return x;
    }

    static int lateu(int x) {
        try {
            pause();
        }
        catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
        return x;
    }

    static int maybe(int x) throws InterruptedException {
        pause();
        if ((x & 7) == 5) {
            throw new IllegalStateException("maybe " + x);
        }
        return x;
    }

    static long latel(long x) throws InterruptedException {
        pause();
        return x;
    }

    static double lated(double x) throws InterruptedException {
        pause();
        return x;
    }

    static boolean lateb(boolean x) throws InterruptedException {
        pause();
        return x;
    }

    static String lates(String x) throws InterruptedException {
        pause();
        return x;
    }

    static Node laten(Node x) throws InterruptedException {
        pause();
        return x;
    }

    static int[] latea(int[] x) throws InterruptedException {
        pause();
        return x;
    }

    static int[][] lateg(int[][] x) throws InterruptedException {
        pause();
        return x;
    }

    static int quick(int x) {
        tick();
        return x + 1;
    }

    static int add3(int a, int b, int c) {
        return a * 7 + b * 3 - c;
    }

    static int sum(int... xs) {
        int r = 0;
        for (int x : xs) {
            r = r * 2 + x;
        }
        return r;
    }

    static String text(Object a, Object b, Object c) {
        return a + "|" + b + "|" + c;
    }

    static Object box(Object o) {
        return o;
    }

    static Op ops(int k) {
        return (k & 1) == 0 ? (a, b) -> a * b : (a, b) -> late(b) - a;
    }

    static void reset() {
        c = 0;
        si = 11;
        vi = 12;
        sl = 13;
        sd = 1.5;
        ss = "ss";
        sn = new Node(5, "sn");
        sa = new int[] {9, 8, 7, 6};
        sq = new ArrayList<>(List.of(21, 22));
        sg = new int[][] {{1, 2, 3, 4}, {5, 6, 7, 8}};
        FN.v = 40;
        FN.w = 2;
        FN.s = "fn";
        FN.next = null;
        FN.cells = new int[] {1, 2, 3, 4};
        sop = (a, b) -> a + b;
        out.setLength(0);
    }

    static String shown(String x) {
        return x != null && x.length() > 300 ? x.substring(0, 300) + "#" + x.hashCode() : x;
    }

    interface Test {
        String run() throws Exception;
    }

    static void run(int k, Test test) {
        reset();
        String r;
        try {
            r = test.run();
        }
        catch (Exception e) {
            r = "threw " + told(e);
        }
        System.out.println(k + ": " + shown(r));
        System.out.println("  " + shown(out.toString()) + " | " + c + " " + si + " " + vi + " " + sl + " " + sd + " " + shown(ss) + " " + shown(String.valueOf(sn)) + " " + Arrays.toString(sa) + " " + sq + " " + shown(FN.toString()));
    }
'''

HELP = 0
DECL = [('int', 'i', '1'), ('int', 'j', '2'), ('long', 'l', '3'), ('double', 'd', '0.5'), ('boolean', 'z', 'false'), ('Integer', 'bi', '6'),
        ('String', 's', '"s"'), ('String', 't', '"t"'), ('Node', 'n', 'new Node(7, "n")'), ('Node', 'm', 'new Node(8, "m")'),
        ('int[]', 'a', '{1, 2, 3, 4}'), ('int[]', 'b', '{5, 6, 7, 8}'), ('int[][]', 'g', '{{1, 2, 3, 4}, {5, 6, 7, 8}}'),
        ('List<Integer>', 'q', 'new ArrayList<>(List.of(31, 32))'), ('Op', 'op', '(x, y) -> x * 2 + y'), ('short', 'sh', '5'), ('byte', 'by', '6'), ('char', 'ch', "'c'"),
        ('Map<Integer, Integer>', 'map', 'new TreeMap<>(Map.of(1, 10, 2, 20))')]
SHOW = 'i + " " + j + " " + l + " " + d + " " + z + " " + bi + " " + s + " " + t + " " + n + " " + m + " " + Arrays.toString(a) + Arrays.toString(b) + Arrays.deepToString(g) + q + sh + " " + by + " " + (int) ch + map'

def body(c, ind, lo, hi):
    lines = []
    for _ in range(R.randint(lo, hi)):
        lines += stmt(c, R.choice([0, 1, 2, 2, 3]), ind)
    return lines

def method(k):
    c = Ctx()
    mode = R.choice(['local', 'local', 'instance', 'static', 'volatile'])
    lines = []
    if mode == 'local':
        lines.append('    static String test%d() throws Exception {' % k)
        for t, v, e in DECL:
            lines.append('        %s %s = %s;' % (t, v, e))
        if nulls:
            lines.append('        n.next = m;')
        lines += body(c, 2, 2, 4)
        lines.append('        return %s;' % SHOW)
        lines.append('    }')
    else:
        st = 'static ' if mode == 'static' else ''
        lines.append('    static class In%d {' % k)
        for t, v, e in DECL:
            lines.append('        %s%s%s %s = %s;' % (st, 'volatile ' if mode == 'volatile' and R.random() < .5 else '', t, v, e))
        lines.append('')
        lines.append('        %sString run() throws Exception {' % st)
        if nulls:
            lines.append('            n.next = m;')
        lines += body(c, 3, 2, 4)
        lines.append('            return %s;' % SHOW)
        lines.append('        }')
        lines.append('    }')
        lines.append('')
        lines.append('    static String test%d() throws Exception {' % k)
        lines.append('        return new In%d().run();' % k)
        lines.append('    }')
    return '\n'.join(lines)

def helper(k):
    c = Ctx()
    c.helping = True
    lines = ['    static int help%d(int i, int j, String s, Node n) throws Exception {' % k]
    for t, v, e in DECL:
        if v not in ('i', 'j', 's', 'n'):
            lines.append('        %s %s = %s;' % (t, v, e))
    # a helper returns a number
    for line in body(c, 2, 1, 2):
        lines.append(line.replace('return "ret " + ', 'return ("" + ')[:-1] + ').length();' if 'return "ret " + ' in line else line)
    lines.append('        return i * 3 + j + si;')
    lines.append('    }')
    return '\n'.join(lines)

HEAD = HEAD.replace('import java.util.List;', 'import java.util.Iterator;\nimport java.util.List;\nimport java.util.Map;\nimport java.util.TreeMap;\nimport java.util.stream.Stream;')
with open(out, 'w') as f:
    f.write(HEAD)
    n = 6
    for k in range(n):
        f.write('\n' + helper(k) + '\n')
    HELP = n
    for k in range(tests):
        f.write('\n' + method(k) + '\n')
    f.write('\n    public static void main(String[] args) throws Exception {\n')
    f.write('        Thread started = new Thread(() -> System.out.println("thread"));\n        started.start();\n        started.join();\n')
    for k in range(tests):
        f.write('        run(%d, Main::test%d);\n' % (k, k))
    f.write('    }\n}\n')
