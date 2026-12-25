# members.py SEED PROGRAMS LINES OUT [FAMILY,...]: random calls of JDK members on random values, each printed; "//// Name" batches for Four.java
import random, re, sys
seed, programs, lines, out = int(sys.argv[1]), int(sys.argv[2]), int(sys.argv[3]), sys.argv[4]
only = sys.argv[5].split(',') if len(sys.argv) > 5 else None
R = random.Random(seed)
T = {}
def add(family, type, text):
    if only and family not in only and family != 'base': return
    for line in text.strip().split('\n'):
        line = line.strip()
        if line: T.setdefault(type, []).append(line)
# ---- literals: type -> choices, taken where the depth ends
LIT = {
 'S': ['""', '"a"', '"b"', '"hello"', '"Hello World"', '"42"', '"-7"', '"3.5"', '"x,y,,z"', '"aXbXc"', '" pad  "', '"\\t tab\\n"', '"a\\nb\\n\\nc"', '"ABC"', '"abcabc"', '"aaa"', '"\\u00e9t\\u00e9"', '"%d$1"', '"a.b.c"', '"0"', '"z"', '"The quick brown fox"', '"one two  three"', '"null"'],
 'CS': ['"abc"', 'new StringBuilder("abc")', '"hello"', 'new StringBuilder("x,y")', 'new StringBuffer("42")', '""'],
 'I': ['0', '1', '2', '3', '5', '7', '10', '16', '31', '32', '33', '64', '100', '127', '128', '255', '256', '1000', '65535', '65536', '-1', '-2', '-5', '-128', '-129', '46341', '123456789', '-987654321', 'Integer.MAX_VALUE', 'Integer.MIN_VALUE'],
 'i': ['0', '1', '2', '3', '4', '5', '0', '1', '2', '3', '-1', '7', '100'],
 'n': ['0', '1', '2', '3', '4', '2', '3'],
 'r': ['2', '8', '10', '16', '36', '10', '16', '7', '1', '37'],
 'L': ['0L', '1L', '-1L', '2L', '5L', '-3L', '10L', '63L', '64L', '1000L', '4294967296L', '2147483648L', '-2147483649L', '1000000007L', '3037000500L', '1234567890123L', 'Long.MAX_VALUE', 'Long.MIN_VALUE'],
 'D': ['0.0', '-0.0', '1.0', '0.5', '-1.5', '2.0', '2.5', '3.7', '-3.7', '1e10', '1e300', '1e-300', '0.1', '100.25', 'Double.NaN', 'Double.POSITIVE_INFINITY', 'Double.NEGATIVE_INFINITY', 'Double.MIN_VALUE', 'Double.MAX_VALUE', '9.3e18', '1234.5678', '1e21', '1e-5', '0.001', '123456789.0', '4503599627370497.5'],
 'F': ['0f', '-0f', '1f', '-1.5f', '0.1f', '3.3f', '1e10f', 'Float.NaN', '1e-40f', '16777217f', '2.5f', 'Float.MAX_VALUE', 'Float.MIN_VALUE', 'Float.POSITIVE_INFINITY', '1234.5678f'],
 'C': ["'a'", "'z'", "'0'", "'9'", "'A'", "'Z'", "'\\n'", "' '", "'\\u00e9'", "'_'", "'$'", "'-'", "'x'", "'f'", "'\\t'", "'\\u3042'", "'\\u0660'", "'\\0'"],
 'B': ['(byte) 0', '(byte) 1', '(byte) -1', '(byte) 127', '(byte) 128', '(byte) 200', '(byte) 5'],
 'H': ['(short) 0', '(short) 1', '(short) -1', '(short) 32767', '(short) 40000', '(short) 300'],
 'Z': ['true', 'false'],
 'NS': ['"42"', '"-7"', '"+5"', '"0"', '"-0"', '""', '" 1"', '"1 "', '"abc"', '"ff"', '"-ff"', '"zz"', '"2147483647"', '"2147483648"', '"-2147483648"', '"-2147483649"', '"4294967295"', '"9223372036854775807"', '"9223372036854775808"', '"-9223372036854775808"', '"1_000"', '"+"', '"-"', '"0x1F"', '"#ff"', '"010"', '"-0x80000000"', '"\\u0661\\u0662"', '"1011"', '"08"', '"1.5"', '"12345678901234567890"', '"18446744073709551615"', '"007"', 'null'],
 'DS': ['"1.5"', '"-2.25e3"', '"  7.0 "', '"NaN"', '"-Infinity"', '"Infinity"', '"1e400"', '"1e-400"', '"0x1p3"', '".5"', '"5."', '"."', '"1f"', '"2d"', '"1,5"', '""', '"abc"', '"+3"', '"-0"', '"1e"', '"0x1.8p1"', '"123456789012345678901234567890"', '"4.9e-324"', '"1.7976931348623157e308"', '"0.1e1"', '"1_0"', '"nan"', '"0x.8p0"', '"1e5f"', 'null'],
 'RX': ['","', '"[aeiou]"', '"\\\\s+"', '"X"', '"[0-9]+"', '"\\\\."', '"l"', '""', '"a|b"', '"(a)(b)?"', '"^."', '".$"', '"b*"', '"[^a-z]"', '"(?i)abc"', '"\\\\w+"', '"\\\\b"', '"(.)\\\\1"'],
 'RP': ['"-"', '""', '"$0$0"', '"<$0>"', '"\\\\$"', '"[]"', '"x"', '"\\\\\\\\"'],
 'AI': ['new int[] {}', 'new int[] {3, 1, 2}', 'new int[] {1, 2, 3, 4, 5}', 'new int[] {5}', 'new int[] {-1, 0, 7, 7}', 'new int[] {1, 2, 4}'],
 'AL': ['new long[] {}', 'new long[] {3, 1, 2}', 'new long[] {1, 1L << 40, -5}'],
 'AD': ['new double[] {}', 'new double[] {3.5, -0.0, 0.0, Double.NaN, 1}', 'new double[] {1, 2.5}'],
 'AC': ["new char[] {'a', 'b', 'c'}", 'new char[0]', '"hello".toCharArray()', "new char[] {'z', 'a'}"],
 'AB': ['new byte[] {1, -1, 127}', 'new byte[0]', '"h\\u00e9".getBytes(StandardCharsets.UTF_8)'],
 'AZ': ['new boolean[] {true, false}', 'new boolean[0]'],
 'AS': ['new String[] {"b", "a", "c"}', 'new String[] {}', 'new String[] {"x", null}', 'new String[] {"aa", "B", "ab"}'],
 'SB': ['new StringBuilder("hello")', 'new StringBuilder()', 'new StringBuilder("aXbXc")', 'new StringBuilder("0123456789")', 'new StringBuilder("ab").append(1.5)'],
 'LI': ['List.of(3, 1, 2)', 'new ArrayList<>(List.of(5, 4, 5, 1))', 'List.<Integer>of()', 'Arrays.asList(1, 2, 3)', 'new LinkedList<>(List.of(9, 8))', 'new ArrayList<>(Arrays.asList(1, null, 3))', 'List.of(1000, 2000, 1000)', 'List.of(1, 2, 3, 4, 5, 6, 7)'],
 'LS': ['List.of("b", "a", "c")', 'new ArrayList<>(List.of("x", "yy", "x"))', 'List.<String>of()', 'Arrays.asList("p", null, "q")', 'new LinkedList<>(List.of("one", "two"))', 'List.of("delta", "alpha", "Charlie", "bravo")'],
 'TI': ['Set.of(4)', 'new HashSet<>(List.of(17, 1, 33, 5))', 'new TreeSet<>(List.of(5, 2, 9))', 'new LinkedHashSet<>(List.of(3, 1, 2))', 'new HashSet<Integer>()'],
 'MS': ['Map.of("k", 1)', 'new HashMap<>(Map.of("b", 2, "a", 1, "c", 3))', 'new TreeMap<>(Map.of("z", 26, "m", 13))', 'new LinkedHashMap<>(Map.of("one", 1))', 'new HashMap<String, Integer>()'],
 'OI': ['Optional.of(5)', 'Optional.<Integer>empty()', 'Optional.of(-3)'],
 'OS': ['Optional.of("v")', 'Optional.<String>empty()'],
 'QI': ['new ArrayDeque<>(List.of(1, 2, 3))', 'new ArrayDeque<Integer>()', 'new ArrayDeque<>(List.of(7))'],
 'KS': ['Comparator.<String>naturalOrder()', 'Comparator.<String>reverseOrder()', 'String.CASE_INSENSITIVE_ORDER', 'Comparator.comparing(String::length)', 'Comparator.nullsFirst(Comparator.<String>naturalOrder())', 'Comparator.comparingInt(String::length).thenComparing(Comparator.reverseOrder())', '(a, b) -> b.length() - a.length()'],
 'KI': ['Comparator.<Integer>naturalOrder()', 'Comparator.<Integer>reverseOrder()', 'Integer::compare', '(a, b) -> b - a', 'Comparator.comparing(x -> x % 3)', 'Comparator.nullsLast(Comparator.<Integer>naturalOrder())'],
 'PI': ['x -> x > 2', 'x -> x % 2 == 0', 'x -> true', 'x -> x == null', 'Objects::nonNull', 'Predicate.not(x -> x > 3)', 'Predicate.<Integer>isEqual(3)'],
 'PS': ['x -> x.length() > 1', 'String::isEmpty', 'x -> x != null && x.contains("a")', 'Objects::nonNull', '"a"::equals'],
 'FI': ['x -> x + 1', 'x -> x * x', 'x -> -x', 'Function.identity()', 'x -> x / 2', 'x -> 10 / x'],
 'FS': ['String::toUpperCase', 'x -> x + x', 'x -> x.substring(1)', 'Function.identity()', 'String::trim', 'x -> x == null ? "-" : x'],
 'FT': ['String::length', 'x -> x.isEmpty() ? 0 : (int) x.charAt(0)', 'String::hashCode', 'x -> 1'],
 'BI': ['Integer::sum', '(a, b) -> a * b', '(a, b) -> a - b', 'Math::max', 'BinaryOperator.minBy(Comparator.naturalOrder())'],
 'BD': ['new BigDecimal("123.456")', 'BigDecimal.ZERO', 'BigDecimal.TEN', 'new BigDecimal("-0.005")', 'BigDecimal.valueOf(2.50)', 'new BigDecimal("1E+3")', 'new BigDecimal("1000")', 'BigDecimal.valueOf(5, 3)', 'new BigDecimal("99.995")', 'BigDecimal.valueOf(-7)'],
 'BG': ['BigInteger.ZERO', 'BigInteger.ONE', 'BigInteger.TEN', 'BigInteger.valueOf(-5)', 'new BigInteger("123456789012345678901234567890")', 'BigInteger.valueOf(Long.MIN_VALUE)', 'BigInteger.TWO', 'new BigInteger("ff", 16)', 'new BigInteger("-98765432109876543210")', 'BigInteger.valueOf(97)'],
 'RM': ['RoundingMode.HALF_UP', 'RoundingMode.HALF_EVEN', 'RoundingMode.DOWN', 'RoundingMode.UP', 'RoundingMode.CEILING', 'RoundingMode.FLOOR', 'RoundingMode.HALF_DOWN', 'RoundingMode.UNNECESSARY'],
 'MC': ['MathContext.DECIMAL32', 'new MathContext(3)', 'new MathContext(5, RoundingMode.DOWN)', 'MathContext.DECIMAL64', 'MathContext.UNLIMITED', 'new MathContext(1)'],
}
exec(open(__import__('os').path.join(__import__('os').path.dirname(__import__('os').path.abspath(__file__)), 'members_table.py')).read())
JAVA = {'S': 'String', 'CS': 'CharSequence', 'I': 'int', 'i': 'int', 'L': 'long', 'D': 'double', 'F': 'float', 'C': 'char', 'B': 'byte', 'H': 'short', 'Z': 'boolean', 'AI': 'int[]', 'AL': 'long[]', 'AD': 'double[]', 'AC': 'char[]', 'AB': 'byte[]', 'AZ': 'boolean[]', 'AS': 'String[]', 'SB': 'StringBuilder', 'LI': 'List<Integer>', 'LS': 'List<String>', 'TI': 'Set<Integer>', 'MS': 'Map<String, Integer>', 'OI': 'Optional<Integer>', 'OS': 'Optional<String>', 'QI': 'Deque<Integer>', 'BD': 'BigDecimal', 'BG': 'BigInteger', 'O': 'Object', 'V': 'void'}
def e(t, d):
    if t.startswith('='): return t[1:]
    if d <= 0 or t not in T or R.random() < (.35 if t in LIT else 0):
        if t in LIT: return R.choice(LIT[t])
    if t not in T: return R.choice(LIT[t])
    text = R.choice(T[t])
    return '(' + re.sub(r'\{(\w+)\}', lambda m: e(m.group(1), d - 1), text) + ')'
SHOW = [t for t in JAVA if t in T and t not in ('CS', 'i', 'V')]
W = {t: len(T[t]) ** .75 for t in SHOW}
used = []
TRACE = __import__('os').environ.get('TRACE')
PLAIN = ('KS', 'KI', 'PI', 'PS', 'FI', 'FS', 'FT', 'BI')
def test(n, given=None):
    t, text = given or (None, None)
    if t is None:
        t = R.choices(SHOW, [W[t] for t in SHOW])[0]
        text = R.choice(T[t])
    used.append(text)
    k = [0]
    def hole(m):
        x = e(m.group(1), 0 if given else R.choice([0, 0, 1, 1, 2]))
        if not TRACE or m.group(1) in PLAIN: return x
        k[0] += 1
        return 'w(%d, %s)' % (k[0], x)
    x = re.sub(r'\{(\w+)\}', hole, text)
    return '        try { %s r = %s; p(%d, r); } catch (Exception x) { c(%d, x); }' % (JAVA[t], x, n, n)
HEAD = '''import java.math.*;
import java.nio.charset.*;
import java.util.*;
import java.util.function.*;
import java.util.regex.*;
import java.util.stream.*;
public class %s {
    static String esc(String s) { if (s == null) return "<null>"; StringBuilder b = new StringBuilder(); for (int i = 0; i < s.length(); i++) { char c = s.charAt(i); if (c < ' ' || c > '~' || c == '\\\\') b.append('\\\\').append((int) c).append(';'); else b.append(c); } return b.toString(); }
    static String show(Object o) {
        if (o == null) return "null";
        if (o instanceof String s) return '"' + esc(s) + '"';
        if (o instanceof Character c) return "'" + esc("" + c) + "'";
        if (o instanceof int[] a) return "int" + Arrays.toString(a);
        if (o instanceof long[] a) return "long" + Arrays.toString(a);
        if (o instanceof double[] a) return "double" + Arrays.toString(a);
        if (o instanceof char[] a) return "char" + esc(Arrays.toString(a));
        if (o instanceof byte[] a) return "byte" + Arrays.toString(a);
        if (o instanceof boolean[] a) return "boolean" + Arrays.toString(a);
        if (o instanceof Object[] a) { StringBuilder b = new StringBuilder("["); for (Object x : a) b.append(show(x)).append(' '); return b.append(']').toString(); }
        if (o instanceof Integer || o instanceof Boolean) return "" + o;
        if (o instanceof Number || o instanceof CharSequence) return o.getClass().getSimpleName() + ":" + esc(o.toString());
        return esc(o.toString());
    }
    static StringBuilder log = new StringBuilder();
    static String log() { String s = log.toString(); log = new StringBuilder(); return s; }
    static int w(int k, int v) { log.append(k).append(' '); return v; }\n    static long w(int k, long v) { log.append(k).append(' '); return v; }\n    static double w(int k, double v) { log.append(k).append(' '); return v; }\n    static float w(int k, float v) { log.append(k).append(' '); return v; }\n    static char w(int k, char v) { log.append(k).append(' '); return v; }\n    static byte w(int k, byte v) { log.append(k).append(' '); return v; }\n    static short w(int k, short v) { log.append(k).append(' '); return v; }\n    static boolean w(int k, boolean v) { log.append(k).append(' '); return v; }\n    static <T> T w(int k, T v) { log.append(k).append(' '); return v; }
    static void p(int n, Object o) { System.out.println(n + " " + log() + show(o)); }
    static void c(int n, Exception x) { String m = x.getMessage(); System.out.println(n + " " + log() + "! " + x.getClass().getSimpleName() + (x instanceof NullPointerException || x instanceof ClassCastException ? "" : ":" + (m == null ? "null" : esc(m)))); }
'''
def program(name):
    s = HEAD % name
    parts = (lines + 19) // 20
    k = 0
    for m in range(parts):
        s += '    static void t%d() {\n' % m
        for _ in range(20):
            s += test(k) + '\n'; k += 1
        s += '    }\n'
    s += '    public static void main(String[] args) {\n' + ''.join('        t%d();\n' % m for m in range(parts)) + '    }\n}\n'
    return s
with open(out, 'w') as f:
    for i in range(programs):
        n = 'Mb%d_%d' % (seed, i)
        f.write('//// ' + n + '\n' + program(n))
print(len(T), 'types', sum(map(len, T.values())), 'templates', len(set(used)), 'used')
