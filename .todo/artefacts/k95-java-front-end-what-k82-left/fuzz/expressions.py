# expressions.py SEED PROGRAMS TESTS OUT: random typed Java programs, every value printed, as a batch for Four.java
import random, sys
seed, programs, tests, out = int(sys.argv[1]), int(sys.argv[2]), int(sys.argv[3]), sys.argv[4]
R = random.Random(seed)
NUM = ['int', 'long', 'double', 'float', 'byte', 'short', 'char']
RANK = {'byte': 0, 'short': 1, 'char': 1, 'int': 2, 'long': 3, 'float': 4, 'double': 5}
BOX = {'int': 'Integer', 'long': 'Long', 'double': 'Double', 'float': 'Float', 'byte': 'Byte', 'short': 'Short', 'char': 'Character', 'boolean': 'Boolean'}
def pick(*a): return R.choice(a)
def promoted(a, b):
    for t in ('double', 'float', 'long'):
        if t in (a, b): return t
    return 'int'
def unary(a): return a if a in ('long', 'float', 'double') else 'int'

class Var:
    def __init__(s, name, type, final=False, const=False): s.name, s.type, s.final, s.const = name, type, final, const

class Gen:
    def __init__(g):
        g.vars, g.n, g.depth_loops, g.static, g.lines = [], 0, 0, True, []
        g.fields = [Var('sf_i', 'int'), Var('sf_l', 'long'), Var('sf_d', 'double'), Var('sf_b', 'byte'), Var('sf_s', 'String'), Var('sf_z', 'boolean'), Var('sf_c', 'char'), Var('sf_h', 'short'), Var('sf_f', 'float'), Var('sf_I', 'Integer'),
                    Var('box.i', 'int'), Var('box.l', 'long'), Var('box.d', 'double'), Var('box.s', 'String'), Var('box.b', 'byte'), Var('box.c', 'char'), Var('box.I', 'Integer'), Var('sf_L', 'Long'), Var('sf_C', 'Character'), Var('boxes[1].i', 'int'), Var('boxes[1].l', 'long'), Var('boxes[1].b', 'byte'), Var('boxes[1].next.i', 'int'), Var('boxes[1].next.s', 'String')]
        g.arrays = {'int': ['sa_i', 'box.ai'], 'long': ['sa_l'], 'double': ['sa_d'], 'byte': ['sa_b'], 'char': ['sa_c'], 'String': ['sa_s'], 'short': ['sa_h'], 'float': ['sa_f'], 'boolean': ['sa_z'], 'Integer': ['sa_I'], 'Long': ['sa_L'], 'Character': ['sa_C']}
        g.inlambda = False
    def fresh(g, p='v'):
        g.n += 1
        return '%s%d' % (p, g.n)
    def of(g, type, write=False):
        r = [v for v in g.vars if v.type == type and not (write and v.final) and not (g.inlambda and not v.final)]
        return r
    def place(g, type):
        """an assignable place of a type"""
        c = []
        vs = g.of(type, True)
        if vs and not g.inlambda: c += ['v'] * 4
        fs = [f for f in g.fields if f.type == type]
        if fs: c += ['f'] * 2
        if g.arrays.get(type): c += ['a'] * 2
        k = R.choice(c)
        if k == 'v': return R.choice(vs).name
        if k == 'f': return R.choice(fs).name
        if type in ('int', 'long', 'byte') and R.random() < .3: return '%s[%s][%s]' % ({'int': 'm_i', 'long': 'm_l', 'byte': 'm_b'}[type], g.index(), g.index())
        return '%s[%s]' % (R.choice(g.arrays[type]), g.index())
    def index(g):
        k = R.random()
        if k < .45: return str(R.randrange(4))
        if k < .5: return g.e('int', 1)
        return '(%s) & 3' % g.e('int', 1)
    def lit(g, t):
        if t == 'int': return pick('0', '1', '2', '3', '7', '10', '31', '32', '33', '100', '255', '256', '1000', '65535', '65536', '0x7fffffff', '-1', '-2', '-7', '-128', '-129', '0x80000000', '1_000_000', '46341', '123456789', "'a'", '0b1011', '017')
        if t == 'long': return pick('0L', '1L', '-1L', '2L', '5L', '-3L', '63L', '64L', '4294967296L', '2147483648L', '-2147483649L', '0x7fffffffffffffffL', '0x8000000000000000L', '1000000007L', '3037000500L')
        if t == 'double': return pick('0.0', '-0.0', '1.0', '0.5', '-1.5', '2.0', '3.7', '1e10', '1e300', '1e-300', '0.1', '100.25', 'Double.NaN', 'Double.POSITIVE_INFINITY', 'Double.MIN_VALUE', '2147483648.0', '9.3e18', '-2.5')
        if t == 'float': return pick('0f', '1f', '-1.5f', '0.1f', '3.3f', '1e10f', 'Float.NaN', '1e-40f', '16777217f', '2.5f', 'Float.MAX_VALUE')
        if t == 'boolean': return pick('true', 'false')
        if t == 'char': return pick("'a'", "'z'", "'0'", "'A'", "'\\n'", "' '", "'\\u00e9'", "'\\uffff'", "'\\0'")
        if t == 'byte': return '(byte) ' + str(R.choice([0, 1, -1, 127, 128, 200, -128, 5]))
        if t == 'short': return '(short) ' + str(R.choice([0, 1, -1, 32767, 32768, 40000, -5, 300]))
        if t == 'String': return pick('""', '"a"', '"b"', '"hello"', '"Hello World"', '"42"', '"-7"', '"3.5"', '"x,y,,z"', '"\\u00e9t\\u00e9"', '"aXbXc"')
        if t == 'Integer': return pick('5', '127', '128', '-1', '(Integer) null', '1000', 'Integer.valueOf(7)')
        if t == 'Long': return pick('5L', '-1L', '(Long) null', '4294967296L', 'Long.valueOf(7)')
        if t == 'Character': return pick("'q'", "'0'", '(Character) null', "Character.valueOf('u')")
    def num(g, d):
        t = pick('int', 'int', 'int', 'int', 'long', 'long', 'double', 'double', 'float', 'byte', 'short', 'char')
        return t, g.e(t, d)
    def e(g, t, d):
        if d <= 0 or R.random() < .12:
            if R.random() < .55:
                c = [v.name for v in g.of(t)] * 3 + [f.name for f in g.fields if f.type == t]
                if c: return R.choice(c)
            return g.lit(t)
        d -= 1
        return getattr(g, 'e_' + t)(d)
    def arith(g, t, d):
        """an expression whose type is t (int long float double) by binary promotion"""
        op = pick('+', '-', '*', '/', '%', '+', '-', '*')
        others = [x for x in NUM if promoted(x, t) == t and (t == 'int') == (promoted(x, x) == 'int')]
        a = t
        b = R.choice([x for x in NUM if promoted(t, x) == t]) if t != 'int' else R.choice(['int', 'int', 'byte', 'short', 'char'])
        x, y = g.e(a, d), g.e(b, d)
        if R.random() < .5: x, y = y, x
        if t in ('int', 'long') and op in '/%' and R.random() < .6: y = '(%s | 1)' % y
        return '(%s %s %s)' % (x, op, y)
    def assign(g, t, d):
        p = g.place(t)
        k = R.random()
        if k < .35: return '(%s = %s)' % (p, g.e(t, d))
        if t in NUM:
            if k < .55: return pick('(%s++)', '(++%s)', '(%s--)', '(--%s)') % p
            if t in ('float', 'double'): return '(%s %s= %s)' % (p, pick('+', '-', '*', '/', '%'), g.num(d)[1])
            if k < .85: return '(%s %s= %s)' % (p, pick('+', '-', '*'), g.num(d)[1])
            if k < .92: return '(%s %s= %s)' % (p, pick('&', '|', '^'), g.e(pick('int', 'byte', 'char') if t != 'long' else pick('int', 'long'), d))
            return '(%s %s= %s)' % (p, pick('<<', '>>', '>>>'), g.e(pick('int', 'long', 'byte'), d))
        if t == 'String': return '(%s += %s)' % (p, g.any(d))
        if t == 'boolean': return '(%s %s= %s)' % (p, pick('&', '|', '^'), g.e('boolean', d))
        if t == 'Integer' and k < .7: return pick('(%s += %s)' % (p, g.e(pick('int', 'byte', 'char'), d)), '(%s -= %s)' % (p, g.e('int', d)), '(%s++)' % p, '(--%s)' % p, '(%s <<= %s)' % (p, g.e('int', d)))
        if t == 'Long' and k < .7: return pick('(%s += %s)' % (p, g.e(pick('int', 'long', 'char'), d)), '(%s *= %s)' % (p, g.e('long', d)), '(%s++)' % p, '(--%s)' % p)
        if t == 'Character' and k < .6: return pick('(%s++)', '(--%s)') % p
        return '(%s = %s)' % (p, g.e(t, d))
    def any(g, d):
        t = pick('int', 'long', 'double', 'float', 'char', 'boolean', 'String', 'byte', 'short', 'Integer', 'int', 'String', 'Long', 'Character')
        return g.e(t, d)
    def ternary(g, t, d):
        if t in ('int', 'long', 'double', 'float') and R.random() < .4:
            u = R.choice([x for x in NUM if RANK[x] < RANK[t]] + (['Integer', 'Character'] if t != 'int' else ['Integer']))
            a, b = g.e(t, d), g.e(u, d)
            if R.random() < .5: a, b = b, a
            return '(%s ? %s : %s)' % (g.e('boolean', d), a, b)
        return '(%s ? %s : %s)' % (g.e('boolean', d), g.e(t, d), g.e(t, d))
    def cast(g, t, d):
        s = pick('int', 'long', 'double', 'float', 'char', 'byte', 'short')
        return '((%s) %s)' % (t, '(' + g.e(s, d) + ')')
    def switch(g, t, d):
        k = R.random()
        if k < .4: return '(switch (%s & 3) { case 0 -> %s; case 1, 2 -> %s; default -> %s; })' % (g.e('int', d), g.e(t, d), g.e(t, d), g.e(t, d))
        if k < .7:
            y = g.e(t, d); n = g.fresh('y')
            y = 'yield %s;' % y if 'switch' not in y else 'final %s %s = %s; yield %s;' % (t, n, y, n)
            return '(switch (%s) { case "a", "42" -> %s; case "hello" -> { %s %s } default -> %s; })' % (g.e('String', d), g.e(t, d), g.effect(d), y, g.e(t, d))
        if k < .85: return '(switch (%s) { case \'a\' -> %s; case \'0\', \' \' -> %s; default -> %s; })' % (g.e('char', d), g.e(t, d), g.e(t, d), g.e(t, d))
        return '(switch (E.values()[(%s) & 3]) { case RED -> %s; case GREEN -> %s; default -> %s; })' % (g.e('int', d), g.e(t, d), g.e(t, d), g.e(t, d))
    def effect(g, d):
        t = pick('int', 'long', 'double', 'String', 'byte', 'char')
        x = g.assign(t, d)
        return x[1:-1] + ';'
    def element(g, t):
        if t in ('int', 'long', 'byte') and R.random() < .3: return '%s[%s][%s]' % ({'int': 'm_i', 'long': 'm_l', 'byte': 'm_b'}[t], g.index(), g.index())
        return '%s[%s]' % (R.choice(g.arrays[t]), g.index())
    def wider(g, t, d):
        """an expression a declaration of t takes: of t or of a type it is widened from"""
        if t in RANK and t != 'char' and R.random() < .35:
            c = [u for u in NUM if RANK[u] < RANK[t] and not (u == 'char' and t == 'short')]
            if t == 'int': c += ['Integer', 'Character']
            if t == 'long': c += ['Integer', 'Long', 'Character']
            if t == 'double': c += ['Integer', 'Long']
            if c: return g.e(R.choice(c), d)
        return g.e(t, d)
    def common(g, t, d):
        k = R.random()
        if k < .16: return g.ternary(t, d)
        if k < .36: return g.assign(t, d)
        if k < .44: return g.switch(t, d)
        if k < .52 and g.arrays.get(t): return g.element(t)
        if k < .58: return 'id(%s)' % g.e(t, d) if t in ('String', 'Integer', 'Long', 'Character') else 'id_%s(%s)' % (t, g.e(t, d))
        return None
    def e_int(g, d):
        x = g.common('int', d)
        if x: return x
        k = R.randrange(31)
        if k == 24: return pick('sb.append(%s).length()' % g.any(d), 'sb.indexOf("a")', 'sb.append(%s).append(%s).length()' % (g.any(d), g.any(d)), 'sb.insert(sb.length() / 2, %s).length()' % g.any(d))
        if k == 25: return '(box(%s) instanceof Integer q%d && q%d > %s ? q%d + 1 : %s)' % ((g.any(d), g.n + 1, g.n + 1, g.e('int', d), g.n + 1, g.e('int', d)) if g.fresh('q') is None else (lambda n: (g.any(d), n, n, g.lit('int'), n, g.e('int', d)))(int(g.fresh('')) + 5000))
        if k == 26: return '(box(%s) instanceof P(int a%d, String b%d) ? a%d : %s)' % ((lambda n: ('new P(%s, %s)' % (g.e('int', d), g.e('String', d)) if R.random() < .7 else g.any(d), n, n, n, g.e('int', d)))(int(g.fresh('')) + 5000))
        if k == 27: return 'fact((%s) %% 9)' % g.e('int', d)
        if k == 28: return '(%s - %s)' % (g.e('char', d), pick("'0'", "'a'"))
        if k == 29: return 'rest(%s)' % ', '.join(g.any(d) for _ in range(R.randrange(4)))
        if k == 30: return 'new int[] {%s, %s, %s}[%s]' % (g.e('int', d), g.wider('int', d), g.e('int', d), pick('0', '1', '2'))
        if k < 8: return g.arith('int', d)
        if k < 10: return '(%s %s %s)' % (g.e(pick('int', 'int', 'byte', 'char', 'short'), d), pick('&', '|', '^'), g.e(pick('int', 'int', 'byte', 'char'), d))
        if k < 12: return '(%s %s %s)' % (g.e(pick('int', 'int', 'byte', 'char', 'short'), d), pick('<<', '>>', '>>>'), g.e(pick('int', 'int', 'long', 'byte'), d))
        if k == 12: return '(%s%s)' % (pick('-', '~', '+'), '(' + g.e(pick('int', 'byte', 'char', 'short'), d) + ')')
        if k < 15: return g.cast('int', d)
        if k == 15: return '%s.length()' % g.recv(d)
        if k == 16: return 'Math.%s(%s, %s)' % (pick('max', 'min', 'floorMod', 'floorDiv', 'addExact', 'multiplyExact'), g.e('int', d), g.e('int', d))
        if k == 17: return 'Integer.%s(%s)' % (pick('bitCount', 'reverse', 'signum', 'numberOfLeadingZeros', 'highestOneBit', 'hashCode', 'reverseBytes', 'numberOfTrailingZeros'), g.e('int', d))
        if k == 18: return '((Integer) (%s) + 0)' % g.e('Integer', d)
        if k == 19: return 'f2(%s, %s)' % (g.e('int', d), g.e('int', d))
        if k == 20: return '%s.%s' % (g.recv(d), pick('hashCode()', 'indexOf("X")', 'compareTo("b")', 'lastIndexOf(\'l\')', 'indexOf(\'a\', 1)'))
        if k == 21: return 'over(%s)' % g.any(d)
        if k == 22: return '%s.size(%s)' % (pick('ga', 'gb'), g.e('int', d))
        return pick('Double.hashCode(%s)' % g.e('double', d), 'Long.hashCode(%s)' % g.e('long', d), 'Double.compare(%s, %s)' % (g.e('double', d), g.e('double', d)), 'sum(%s)' % ', '.join(g.e('int', d) for _ in range(R.randrange(4))), 'Boolean.hashCode(%s)' % g.e('boolean', d), 'Character.getNumericValue(\'7\')', 'op.applyAsInt(%s, %s)' % (g.e('int', d), g.e('int', d)))
    def recv(g, d):
        x = g.e('String', d)
        return x if x[0] in '("' or x.replace('_', 'a').replace('.', 'a').isalnum() else '(' + x + ')'
    def e_long(g, d):
        x = g.common('long', d)
        if x: return x
        k = R.randrange(16)
        if k < 6: return g.arith('long', d)
        if k < 8: return '(%s %s %s)' % (g.e('long', d), pick('&', '|', '^'), g.e(pick('int', 'long', 'byte', 'char'), d))
        if k < 10: return '(%s %s %s)' % (g.e('long', d), pick('<<', '>>', '>>>'), g.e(pick('int', 'long', 'byte'), d))
        if k == 10: return '(%s(%s))' % (pick('-', '~'), g.e('long', d))
        if k < 13: return g.cast('long', d)
        if k == 13: return 'Math.%s(%s, %s)' % (pick('max', 'min', 'floorMod', 'floorDiv', 'addExact', 'multiplyHigh'), g.e('long', d), g.e('long', d))
        if k == 14: return '(long) %s' % ('(' + g.e(pick('int', 'char', 'byte'), d) + ')')
        return pick('Math.round(%s)' % g.e('double', d), 'Double.doubleToLongBits(%s)' % g.e('double', d), 'Long.%s(%s)' % (pick('reverse', 'highestOneBit', 'rotateLeft'), g.e('long', d)) if False else 'Long.reverse(%s)' % g.e('long', d), 'twice(%s)' % g.e('long', d))
    def e_double(g, d):
        x = g.common('double', d)
        if x: return x
        k = R.randrange(12)
        if k < 6: return g.arith('double', d)
        if k == 6: return '(-(%s))' % g.e('double', d)
        if k < 9: return g.cast('double', d)
        if k == 9: return 'Math.%s(%s)' % (pick('sqrt', 'floor', 'ceil', 'rint', 'abs', 'signum', 'ulp'), g.e('double', d))
        if k == 10: return 'Math.%s(%s, %s)' % (pick('max', 'min', 'copySign', 'IEEEremainder'), g.e('double', d), g.e('double', d))
        return '%s.area(%s)' % (pick('ga', 'gb'), g.e('double', d))
    def e_float(g, d):
        x = g.common('float', d)
        if x: return x
        k = R.randrange(8)
        if k < 4: return g.arith('float', d)
        if k == 4: return '(-(%s))' % g.e('float', d)
        if k < 7: return g.cast('float', d)
        return 'Math.%s(%s, %s)' % (pick('max', 'min'), g.e('float', d), g.e('float', d))
    def small(g, t, d):
        x = g.common(t, d)
        return x if x else g.cast(t, d)
    def e_byte(g, d): return g.small('byte', d)
    def e_short(g, d): return g.small('short', d)
    def e_char(g, d):
        x = g.common('char', d)
        if x: return x
        if R.random() < .4: return '%s.charAt(%s)' % (g.recv(d), g.index())
        return g.cast('char', d) if R.random() < .7 else 'Character.%s(%s)' % (pick('toUpperCase', 'toLowerCase'), g.lit('char'))
    def e_boolean(g, d):
        x = g.common('boolean', d)
        if x: return x
        k = R.randrange(14)
        if k < 6:
            a, b = g.num(d), g.num(d)
            return '(%s %s %s)' % (a[1], pick('<', '>', '<=', '>=', '==', '!='), b[1])
        if k < 9: return '(%s %s %s)' % (g.e('boolean', d), pick('&&', '||', '&', '|', '^', '==', '!='), g.e('boolean', d))
        if k == 9: return '(!%s)' % ('(' + g.e('boolean', d) + ')')
        if k == 10: return '%s.%s(%s)' % (g.recv(d), pick('equals', 'startsWith', 'contains', 'endsWith', 'equalsIgnoreCase'), g.e('String', d))
        if k == 11: return '%s.isEmpty()' % g.recv(d)
        if k == 12: return '(box(%s) instanceof %s)' % (g.any(d), pick('Integer', 'Long', 'Number', 'String', 'Comparable<?>', 'Character', 'Byte'))
        return 'Objects.equals(%s, %s)' % (g.any(d), g.any(d))
    def e_String(g, d):
        x = g.common('String', d)
        if x: return x
        k = R.randrange(17)
        if k == 14: return 'String.format("%s", %s, %s)' % (pick('%s|%d', '%5s|%-6d|', '%S %x', '%.2s %05d', '%s%n%,d'), pick(g.e('String', d), g.e('int', d), g.e('boolean', d), g.e('double', d)), g.e('int', d))
        if k == 15: return 'String.join(%s, %s, %s)' % (pick('"-"', '""'), g.e('String', d), g.e('String', d))
        if k == 16: return 'sb.append(%s).%s.toString()' % (g.any(d), pick('reverse()', 'append(true)', 'append(\'c\')', 'append(1.5f)', 'append(7L)'))
        if k < 5: return '(%s + %s)' % ((g.e('String', d), g.any(d)) if R.random() < .6 else (g.any(d), g.e('String', d)))
        if k == 5: return 'String.valueOf(%s)' % g.e(pick('int', 'long', 'double', 'float', 'char', 'boolean', 'byte'), d)
        if k == 6: return '%s.%s' % (g.recv(d), pick('toUpperCase()', 'toLowerCase()', 'trim()', 'strip()', 'repeat(2)', 'replace(\'a\', \'b\')', 'replace("X", "--")', 'substring(1)', 'concat("q")', 'intern()'))
        if k == 7: return 'kind(%s)' % g.any(d)
        if k == 8: return 'Integer.%s(%s)' % (pick('toString', 'toHexString', 'toBinaryString', 'toOctalString'), g.e('int', d))
        if k == 9: return '%s.name(%s)' % (pick('ga', 'gb'), g.e('int', d))
        if k == 10: return '(%s + %s + %s)' % (g.any(d), g.e('String', d), g.any(d))
        if k == 11: return 'new P(%s, %s).toString()' % (g.e('int', d), g.e('String', d))
        if k == 12: return 'E.values()[(%s) & 3].label(%s)' % (g.e('int', d), g.e('int', d))
        return 'Long.toString(%s)' % g.e('long', d)
    def e_Integer(g, d):
        x = g.common('Integer', d)
        if x: return x
        return pick('Integer.valueOf(%s)' % g.e('int', d), '(Integer) (+%s)' % g.e('int', d), g.lit('Integer'), 'new P(%s, %s).a()' % (g.e('int', d), g.e('String', d)))
    def e_Long(g, d):
        x = g.common('Long', d)
        if x: return x
        return pick('Long.valueOf(%s)' % g.e('long', d), '(Long) (%s)' % g.e('long', d), g.lit('Long'))
    def e_Character(g, d):
        x = g.common('Character', d)
        if x: return x
        return pick('Character.valueOf(%s)' % g.e('char', d), '(Character) (%s)' % g.e('char', d), g.lit('Character'))
    # ---- statements
    def stmt(g, d, ind):
        P = '    ' * ind
        k = R.random()
        if k < .2 or d <= 0:
            t = pick('int', 'int', 'long', 'double', 'String', 'boolean', 'char', 'byte', 'float', 'short', 'Integer')
            v = Var(g.fresh(), t, R.random() < .3)
            x = g.wider(t, 2)
            g.vars.append(v)
            return ['%s%s%s %s = %s;' % (P, 'final ' if v.final else '', t, v.name, x)]
        if k < .36: return [P + g.effect(2)]
        if k < .56: return ['%sp(%s);' % (P, g.any(3))]
        if k < .68:
            c = g.e('boolean', 2)
            r = ['%sif (%s) {' % (P, c)] + g.block(d - 1, ind + 1)
            if R.random() < .6: r += [P + '} else {'] + g.block(d - 1, ind + 1)
            return r + [P + '}']
        if k < .78:
            i = g.fresh('i'); n = R.randrange(1, 5); keep = len(g.vars)
            g.vars.append(Var(i, 'int', True))
            g.depth_loops += 1
            kind = R.random()
            if kind < .5: r = ['%sfor (int %s = 0; %s < %d; %s++) {' % (P, i, i, n, i)]
            elif kind < .75: r = ['%sfor (int %s = %d; %s > 0; %s -= 2) {' % (P, i, n + 2, i, i)]
            else:
                w = g.fresh('w')
                r = ['%sint %s = 0;' % (P, w), '%swhile (%s++ < %d) { final int %s = %s;' % (P, w, n, i, w)]
            if kind < .75:
                g.vars[-1].name = i + 'f'
                r.append('%s    final int %sf = %s;' % (P, i, i))
            r += g.block(d - 1, ind + 1)
            if R.random() < .3: r.append('%s    if (%s) %s;' % (P, g.e('boolean', 1), pick('break', 'continue')))
            g.depth_loops -= 1
            del g.vars[keep:]
            return r + [P + '}']
        if k < .86:
            r = [P + 'try {'] + g.block(d - 1, ind + 1)
            if R.random() < .5: r.append('%s    if (%s) throw new IllegalStateException("t%d");' % (P, g.e('boolean', 1), g.n))
            x = g.fresh('x')
            r += ['%s} catch (%s %s) {' % (P, pick('ArithmeticException', 'RuntimeException', 'IllegalStateException | IndexOutOfBoundsException'), x), '%s    p("caught " + n(%s));' % (P, x)] + g.block(d - 2, ind + 1)
            if R.random() < .5: r += [P + '} finally {', P + '    ' + g.effect(1), '%s    p("fin");' % P]
            return r + [P + '}']
        if k < .89:
            v, a = R.choice([('int', 'sa_i'), ('long', 'sa_l'), ('byte', 'sa_b'), ('char', 'sa_c'), ('String', 'sa_s'), ('int', 'box.ai'), ('int', 'm_i[1]'), ('double', 'sa_i'), ('int', 'sa_h'), ('short', 'sa_h')])
            n = g.fresh('e'); keep = len(g.vars); g.vars.append(Var(n, v, True)); lab = g.fresh('L')
            r = ['%s%s: for (final %s %s : %s) {' % (P, lab, v, n, a)] + g.block(d - 1, ind + 1)
            if R.random() < .5: r += ['%s    for (int z%s = 0; z%s < 3; z%s++) { if (%s) %s %s; %s }' % (P, n, n, n, g.e('boolean', 1), pick('break', 'continue'), lab, g.effect(1))]
            del g.vars[keep:]
            return r + [P + '}']
        if k < .91:
            n = g.fresh('w'); return ['%sint %s = 0;' % (P, n), P + 'do {'] + g.block(d - 1, ind + 1) + ['%s} while (++%s < 3 && %s);' % (P, n, g.e('boolean', 1))]
        if k < .95:
            v = g.fresh('s')
            s = pick('int', 'String', 'char')
            keys = {'int': ['0', '1', '2', '-1', '7'], 'String': ['"a"', '""', '"42"', '"hello"'], 'char': ["'a'", "'0'", "'z'"]}[s][:]
            R.shuffle(keys)
            r = ['%sswitch (%s) {' % (P, ('(%s) %% 3' % g.e('int', 2)) if s == 'int' else g.e(s, 2))]
            for key in keys[:3]:
                r.append('%s    case %s:' % (P, key)); r += g.block(d - 2, ind + 2, 1)
                if R.random() < .6: r.append('%s        break;' % P)
            r.append('%s    default:' % P); r += g.block(d - 2, ind + 2, 1)
            return r + [P + '}']
        f = g.fresh('fn')
        a = g.fresh('a')
        keep = g.vars[:]
        g.vars.append(Var(a, 'int', True)); was = g.inlambda; g.inlambda = True
        body = g.e('int', 3)
        g.inlambda = was; g.vars = keep
        return ['%sIntUnaryOperator %s = %s -> %s;' % (P, f, a, body), '%sp(%s.applyAsInt(%s));' % (P, f, g.e('int', 1)), '%sp(%s.applyAsInt(%s));' % (P, f, g.e('int', 1))]
    def block(g, d, ind, n=None):
        keep = len(g.vars)
        r = []
        for _ in range(n or R.randrange(1, 4)): r += g.stmt(d, ind)
        del g.vars[keep:]
        return r
SUPPORT = '''
    enum E { RED, GREEN, BLUE { String label(int k) { return "blue" + (k + ordinal()); } }, GRAY; String label(int k) { return name() + k % 5; } }
    record P(int a, String b) {}
    static class Box { int i = 1; long l = 2; double d = 0.5; String s = "s"; byte b = 3; char c = 'c'; Integer I = 9; int[] ai = {5, 6, 7, 8}; Box next; }
    static abstract class G { int seen = 0; abstract double area(double x); int size(int k) { return ++seen + k; } String name(int k) { return getClass().getSimpleName() + size(k); } }
    static class GA extends G { double area(double x) { return x * x; } }
    static class GB extends GA { @Override double area(double x) { return super.area(x) + 1; } @Override int size(int k) { return super.size(k) * 2; } }
    static Box box; static G ga, gb;
    static int sf_i; static long sf_l; static double sf_d; static byte sf_b; static String sf_s; static boolean sf_z; static char sf_c; static short sf_h; static float sf_f; static Integer sf_I;
    static int[] sa_i; static long[] sa_l; static double[] sa_d; static byte[] sa_b; static char[] sa_c; static String[] sa_s; static short[] sa_h; static float[] sa_f; static boolean[] sa_z; static Integer[] sa_I; static Long sf_L; static Character sf_C; static Long[] sa_L; static Character[] sa_C; static int[][] m_i; static long[][] m_l; static byte[][] m_b; static Box[] boxes; static StringBuilder sb;
    static IntBinaryOperator op = (x, y) -> x - y * 3;
    static void reset() { box = new Box(); ga = new GA(); gb = new GB(); sf_i = 3; sf_l = 4; sf_d = 1.25; sf_b = 7; sf_s = "st"; sf_z = true; sf_c = 'k'; sf_h = 11; sf_f = 0.75f; sf_I = 6; sf_L = 8L; sf_C = 'v'; sb = new StringBuilder("sb"); boxes = new Box[] {box, new Box(), null, box}; boxes[1].next = new Box(); boxes[1].next.next = boxes[1];
        m_i = new int[][] {{1, 2, 3, 4}, {5, 6}, {}, sa_i}; m_l = new long[4][4]; m_b = new byte[][] {{1, 2, 3, 4}, {5, 6, 7, 8}, {1}, {-1, -2, -3, -4}}; sa_L = new Long[] {1L, null, 3L, 1L << 40}; sa_C = new Character[] {'x', 'y', null, 'z'};
        sa_i = new int[] {1, 2, 3, 4}; sa_l = new long[] {1, 2, 3, 4}; sa_d = new double[] {1, 2, 3, 4}; sa_b = new byte[] {1, 2, 3, 4}; sa_c = new char[] {'a', 'b', 'c', 'd'}; sa_s = new String[] {"p", "q", "r", "s"}; sa_h = new short[] {1, 2, 3, 4}; sa_f = new float[] {1, 2, 3, 4}; sa_z = new boolean[] {true, false, true, false}; sa_I = new Integer[] {1, 200, null, 4}; }
    static void state() { p(sf_i + " " + sf_l + " " + sf_d + " " + sf_b + " " + esc(sf_s) + " " + sf_z + " " + (int) sf_c + " " + sf_h + " " + sf_f + " " + sf_I + " " + box.i + " " + box.l + " " + box.d + " " + esc(box.s) + " " + box.b + " " + (int) box.c + " " + box.I + Arrays.toString(box.ai));
        p(Arrays.toString(sa_i) + Arrays.toString(sa_l) + Arrays.toString(sa_d) + Arrays.toString(sa_b) + esc(Arrays.toString(sa_c)) + esc(Arrays.toString(sa_s)) + Arrays.toString(sa_h) + Arrays.toString(sa_f) + Arrays.toString(sa_z) + Arrays.toString(sa_I) + ga.seen + gb.seen);
        p(Arrays.deepToString(m_i) + Arrays.deepToString(m_l) + Arrays.deepToString(m_b) + sf_L + esc("" + sf_C) + Arrays.toString(sa_L) + esc(Arrays.toString(sa_C)) + esc(sb.toString()) + boxes[1].i + boxes[1].l + boxes[1].b + boxes[1].next.i + esc(boxes[1].next.s)); }
    static String esc(String s) { if (s == null) return "null"; StringBuilder b = new StringBuilder(); for (int i = 0; i < Math.min(s.length(), 300); i++) { char c = s.charAt(i); if (c < 32 || c > 126) b.append("\\\\u").append(Integer.toHexString(c)); else b.append(c); } return b.append(s.length() > 300 ? "..." + s.length() + "/" + s.hashCode() : "").toString(); }
    static void p(Object o) { System.out.println(o == null ? "null" : o instanceof String s ? esc(s) : o instanceof Character c ? "'" + (int) c : o.getClass().getSimpleName().charAt(0) + ":" + o); }
    static String n(Throwable e) { return e.getClass().getSimpleName() + (e instanceof ArithmeticException || e instanceof ArrayIndexOutOfBoundsException || e instanceof IllegalStateException ? ":" + e.getMessage() : ""); }
    static Object box(Object o) { return o; }
    static <T> T id(T t) { return t; }
    static int id_int(int x) { sf_i++; return x; } static long id_long(long x) { sf_l--; return x; } static double id_double(double x) { return x; } static float id_float(float x) { return x; } static byte id_byte(byte x) { return x; } static short id_short(short x) { return x; } static char id_char(char x) { return x; } static boolean id_boolean(boolean x) { sf_z = !sf_z; return x; }
    static int f2(int a, int b) { sa_i[a & 3] += b; return a ^ b; }
    static long twice(long a) { return a << 1; }
    static int fact(int n) { return n <= 1 ? 1 : n * fact(n - 1); }
    static int rest(Object... xs) { int s = xs == null ? -1 : xs.length; if (xs != null) for (Object x : xs) s = s * 7 + (x == null ? 0 : x instanceof Number n ? n.intValue() : x.toString().length()); return s; }
    static int sum(int... xs) { int s = xs.length; for (int x : xs) s = s * 31 + x; return s; }
    static int over(int x) { return 1; } static int over(long x) { return 2; } static int over(double x) { return 3; } static int over(Object x) { return 4; } static int over(String x) { return 5; } static int over(char x) { return 6; } static int over(Integer x) { return 7; }
    static String kind(Object o) { return switch (o) { case null -> "null"; case Integer i when i > 100 -> "big"; case Integer i -> "int" + i; case Long l -> "long" + l; case String s when s.length() > 3 -> "str" + s.length(); case String s -> s; case Character c -> "chr" + (int) c; case Number x -> "num" + x; default -> o.toString(); }; }
'''
with open(out, 'w') as f:
    for k in range(programs):
        name = 'Fz%d_%d' % (seed, k)
        body = []
        for t in range(tests):
            g = Gen()
            lines = []
            for v in ('int', 'long', 'double', 'String', 'char', 'byte', 'boolean'):
                x = Var(g.fresh(), v, False); lines.append('        %s %s = %s;' % (v, x.name, g.lit(v))); g.vars.append(x)
            for _ in range(R.randrange(4, 9)): lines += g.stmt(3, 2)
            lines += ['        p("" + %s);' % (' + "," + '.join(('(int) ' + v.name) if v.type == 'char' else ('esc(%s)' % v.name) if v.type == 'String' else v.name for v in g.vars))]
            body.append('    static void t%d() {\n%s\n    }\n' % (t, '\n'.join(lines)))
        main = '    public static void main(String[] args) {\n' + ''.join('        reset(); p("t%d"); try { t%d(); } catch (RuntimeException e) { p(n(e)); } state();\n' % (t, t) for t in range(tests)) + '    }\n'
        f.write('//// %s\nimport java.util.*;\nimport java.util.function.*;\n\npublic class %s {%s%s%s}\n' % (name, name, SUPPORT, ''.join(body), main))
