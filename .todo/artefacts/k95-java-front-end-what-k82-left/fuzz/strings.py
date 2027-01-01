# strings.py SEED PROGRAMS TESTS OUT: random compositions of the string members a program calls -- String, StringBuilder, Character, text blocks, format,
# split/replaceAll, chars/codePoints -- over plain, blank, Latin-1, BMP and supplementary texts; a batch for tidy.py and Four.java
import random, sys
R = random.Random(0)
def pick(a): return R.choice(a)
def chance(p): return R.random() < p
PLAIN = ['', 'a', 'ab', 'abc', 'Hello, World', 'the quick brown fox', 'banana', '  padded  ', '\\ttab\\tbed\\n', 'line1\\nline2\\r\\nline3\\n', 'a,b,,c,', '1,22,333', 'x=1;y=2', 'AbCdEf', '0123456789', '  \\n ', 'ab\\u00e9\\u00df', '\\u3042\\u3044\\u3046', 'na\\u00efve caf\\u00e9', '-42', '3.14', 'ZZZ', "it's", '\\"q\\"', 'a.b.c', 'foo(bar)', '\\u0130i\\u0131', 'aaa', 'aXbXc', '%d', 'a\\\\b', 'null', 'true']
WIDE = ['\\ud83d\\ude00', 'a\\ud83d\\ude00b', '\\ud83d\\ude00\\ud83d\\ude01', '\\ud842\\udfb7\\u91ce\\u5bb6', 'x\\ud83d\\udc68\\u200d\\ud83d\\udc69y']
class G:
    def __init__(self, wide): self.wide = wide; self.k = 0
    def lit(self):
        return '"%s"' % pick(WIDE if self.wide and chance(0.5) else PLAIN)
    def ch(self): return pick(["'a'", "'b'", "'n'", "' '", "','", "'x'", "'\\u00e9'", "'A'", "'0'", "'.'", "'\\n'"])
    def i(self): return pick(['0', '1', '2', '3', '5', '-1', '10'])
    def cs(self): return pick([self.lit(), 'new StringBuilder(%s)' % self.lit(), self.s(0)])
    # an expression of type String of a depth
    def s(self, d):
        if d <= 0: return pick(['s', 't', 'u', self.lit()])
        a = lambda: self.p(d - 1)
        f = R.randrange(62)
        T = [
            lambda: '%s.toUpperCase()' % a(), lambda: '%s.toLowerCase()' % a(), lambda: '%s.trim()' % a(), lambda: '%s.strip()' % a(), lambda: '%s.stripLeading()' % a(), lambda: '%s.stripTrailing()' % a(),
            lambda: '%s.concat(%s)' % (a(), self.s(0)), lambda: '%s.repeat(%s)' % (a(), pick(['0', '1', '2', '3'])), lambda: '%s.replace(%s, %s)' % (a(), self.ch(), self.ch()), lambda: '%s.replace(%s, %s)' % (a(), pick(['"a"', '","', '""', '"ab"', '"l"', '"  "']), pick(['"-"', '""', '"$1"', '"aa"'])),
            lambda: '%s.replaceAll(%s, %s)' % (a(), pick(['"[aeiou]"', '"\\\\s+"', '"(\\\\w)(\\\\w)"', '"[^a-z]"', '"a*"', '"."', '"(?i)A"', '"\\\\d+"', '"$"', '"^"']), pick(['"_"', '""', '"<$0>"'])), lambda: '%s.replaceFirst(%s, %s)' % (a(), pick(['"[a-c]"', '"\\\\W"', '"(.)(.)"', '"x"']), pick(['"#"', '"[$0]"'])),
            lambda: '%s.substring(Math.min(%s, %s))' % (self.p(d - 1), pick(['1', '2', '4']), '1'), lambda: 'cut(%s, %s, %s)' % (self.s(d - 1), self.i(), self.i()), lambda: '%s.indent(%s)' % (a(), pick(['2', '0', '-1', '4'])), lambda: '%s.stripIndent()' % a(), lambda: '%s.translateEscapes()' % pick(['s', '"a\\\\\\\\tb\\\\\\\\n"', '"\\\\\\\\101\\\\\\\\s\\\\\\\\u"'.replace('\\\\\\\\u', '')]),
            lambda: 'String.join(%s, %s, %s)' % (pick(['","', '""', '" - "']), self.s(d - 1), self.s(0)), lambda: 'String.join("|", %s.split(%s))' % (self.p(d - 1), pick(['","', '""', '"\\\\s"', '"[,;]"', '"a"', '"X"', '"\\\\."', '"\\\\R"', '" "'])), lambda: 'String.join("|", %s.split(%s, %s))' % (self.p(d - 1), pick(['","', '""', '"a"', '" "']), pick(['2', '-1', '0', '1'])),
            lambda: 'String.valueOf(%s)' % self.o(d - 1), lambda: '%s + %s' % (self.s(d - 1), self.o(d - 1)), lambda: '(%s + %s)' % (self.o(d - 1), self.s(d - 1)), lambda: '%s.formatted(%s, %s)' % (pick(['"%s|%s"', '"%5s|%-5s|"', '"%2$s%1$s"', '"%.2s%s"', '"%S %s"', '"[%10.3s][%s]"']), self.s(d - 1), self.o(d - 1)),
            lambda: 'String.format(%s, %s)' % pick([('"%d %05d"', '%s, %s' % (self.n(d - 1), self.n(0))), ('"%x|%o|%X"', '%s, 8, 255' % self.n(d - 1)), ('"%,d %+d"', '%s * 1000, %s' % (self.n(d - 1), self.n(0))), ('"%c%c"', "%s, 'z'" % self.ch()), ('"%b %B"', '%s, true' % self.b(d - 1)), ('"%08.3f|%e|%g"', '%s / 7.0, 12345.678, 0.00012' % self.n(d - 1)), ('"%s%%n"', self.o(d - 1)), ('"%-8d|%8d|%(d"', '%s, %s, -%s' % (self.n(0), self.n(d - 1), '5')), ('"%h"', self.s(0))]),
            lambda: 'new StringBuilder(%s).reverse().toString()' % self.s(d - 1), lambda: 'new StringBuilder(%s).append(%s).toString()' % (self.s(d - 1), self.o(d - 1)), lambda: 'new StringBuilder(%s).insert(0, %s).toString()' % (self.s(d - 1), self.o(d - 1)), lambda: 'new StringBuilder(%s).insert(1, %s).deleteCharAt(0).toString()' % (self.p(d - 1), self.o(0)),
            lambda: 'edit(%s, b -> b.%s)' % (self.s(d - 1), pick(['setCharAt(0, %s)' % self.ch(), 'setLength(%s)' % pick(['0', '1', '2', '5']), 'delete(1, 3)', 'replace(0, 2, %s)' % self.s(0), 'append(%s, 0, 1)' % self.p(0), 'deleteCharAt(b.length() - 1)', "append(%s)" % self.n(0), "append(%s).append(%s)" % (self.ch(), self.b(0)), 'appendCodePoint(%s)' % pick(['65', '0x1F600', '233']), 'insert(b.length() / 2, %s)' % self.s(0), 'repeat(%s, 2)' % pick(["'z'", '"yz"']), 'append(new char[] {\'p\', \'q\'})', 'append(1.5).append(2L).append(3f)', 'reverse()'])),
            lambda: 'Character.toString(%s)' % self.c(d - 1), lambda: 'Character.toString(%s.codePointAt(0))' % self.p(d - 1), lambda: 'String.valueOf(%s.toCharArray())' % self.p(d - 1), lambda: 'new String(%s.toCharArray(), 0, 1)' % self.p(d - 1), lambda: 'new String(%s.getBytes(java.nio.charset.StandardCharsets.UTF_8), java.nio.charset.StandardCharsets.UTF_8)' % self.p(d - 1),
            lambda: 'Arrays.toString(%s.getBytes(java.nio.charset.StandardCharsets.UTF_8))' % self.p(d - 1), lambda: '%s.chars().filter(c -> c != %s).mapToObj(c -> "" + (char) c).collect(Collectors.joining(%s))' % (self.p(d - 1), self.ch(), pick(['""', '"."'])), lambda: '%s.codePoints().mapToObj(Character::toString).collect(Collectors.joining("|"))' % self.p(d - 1), lambda: '%s.lines().map(String::%s).collect(Collectors.joining("/"))' % (self.p(d - 1), pick(['strip', 'toUpperCase', 'trim'])),
            lambda: 'Stream.of(%s.split(" ")).sorted().collect(Collectors.joining("+"))' % self.p(d - 1), lambda: '%s.isEmpty() ? %s : %s' % (self.p(d - 1), self.s(0), self.s(d - 1)), lambda: 'Integer.toString(%s, %s)' % (self.n(d - 1), pick(['2', '16', '36', '10'])), lambda: '%s(%s)' % (pick(['Integer.toHexString', 'Integer.toBinaryString', 'Integer.toOctalString', 'Long.toHexString']), self.n(d - 1)),
            lambda: '%s.subSequence(0, 1).toString()' % self.p(d - 1), lambda: '%s.transform(x -> x + x.length())' % self.p(d - 1), lambda: 'String.copyValueOf(%s.toCharArray())' % self.p(d - 1), lambda: '%s.intern()' % self.p(d - 1), lambda: 'title(%s)' % self.s(d - 1), lambda: 'Objects.toString(%s, "dflt")' % self.o(d - 1), lambda: 'Arrays.asList(%s.split(",")).toString()' % self.p(d - 1), lambda: 'List.of(%s, %s).toString()' % (self.s(d - 1), self.s(0)),
            lambda: 'new StringJoiner(", ", "{", "}").add(%s).add(%s).toString()' % (self.s(d - 1), self.s(0)), lambda: 'String.valueOf(%s.compareTo(%s))' % (self.p(d - 1), self.s(0)), lambda: '"" + %s.hashCode()' % self.p(d - 1), lambda: 'block(%s, %s)' % (self.s(d - 1), self.n(0)), lambda: 'chars(%s)' % self.s(d - 1), lambda: 'words(%s)' % self.s(d - 1), lambda: 'new Scanner(%s).%s' % (pick(['s', '"12 ab\\n3.5 z"', 't']), pick(['next()', 'nextLine()', 'useDelimiter(",").next()'])), lambda: 'HexFormat.of().formatHex(%s.getBytes(java.nio.charset.StandardCharsets.UTF_8))' % self.p(d - 1), lambda: 'Pattern.compile(%s).matcher(%s).replaceAll(m -> m.group().toUpperCase() + m.start())' % (pick(['"[a-c]+"', '"\\\\b\\\\w"', '"o"']), self.p(d - 1)), lambda: 'String.valueOf(%s.%s)' % (self.p(d - 1), pick(['isBlank()', 'length()', 'codePointCount(0, 1)', 'describeConstable().isPresent()']))]
        return T[f % len(T)]()
    def p(self, d):
        x = self.s(d)
        return x if (x[0] == '"' and x.count('"') == 2) or x in ('s', 't', 'u') else '(%s)' % x
    def c(self, d): return pick([self.ch(), 'at(%s, %s)' % (self.s(d), self.i()), 'Character.toUpperCase(%s)' % self.ch(), '(char) (%s + 1)' % self.ch(), 'Character.toLowerCase(at(%s, 0))' % self.s(0)])
    def n(self, d):
        if d <= 0: return pick(['0', '7', '-3', '255', '12', 's.length()'])
        x = self.p(d - 1)
        return pick(['%s.length()' % x, '%s.indexOf(%s)' % (x, pick([self.ch(), '"a"', '""', '"b", 2', "'a', 1", self.s(0)])), '%s.lastIndexOf(%s)' % (x, pick([self.ch(), '"a"', '""', "'a', 3"])), 'Character.getNumericValue(%s)' % self.c(d - 1), 'Integer.signum(%s.compareTo(%s))' % (x, self.s(0)), 'Integer.signum(%s.compareToIgnoreCase(%s))' % (x, self.s(0)), '%s.codePointCount(0, %s.length())' % (x, x) if x in 'stu' else '%s.codePointAt(0)' % x, 'num(%s)' % self.s(d - 1), '(int) %s' % self.c(d - 1), "%s - 'a'" % self.c(d - 1), '(int) %s.chars().filter(Character::isLetter).count()' % x, '%s.split(",").length' % x, '%s.chars().sum()' % x, 'Character.getType(%s)' % self.c(0), '%s.offsetByCodePoints(0, 1)' % x, '%s.codePointBefore(1)' % x])
    def b(self, d):
        if d <= 0: return pick(['true', 'false', 's.isEmpty()'])
        x = self.p(d - 1); y = self.s(0)
        return pick(['%s.isEmpty()' % x, '%s.isBlank()' % x, '%s.equals(%s)' % (x, y), '%s.equalsIgnoreCase(%s)' % (x, y), '%s.contains(%s)' % (x, pick([y, '"a"', 'new StringBuilder("b")'])), '%s.startsWith(%s)' % (x, y), '%s.endsWith(%s)' % (x, y), '%s.startsWith("b", 1)' % x, '%s.matches(%s)' % (x, pick(['"[a-z]+"', '".*a.*"', '"\\\\w*"', '"(?s).*"', '""'])), '%s.contentEquals(%s)' % (x, 'new StringBuilder(%s)' % y), '%s.regionMatches(true, 0, %s, 0, 1)' % (x, y), 'Character.%s(%s)' % (pick(['isLetter', 'isDigit', 'isWhitespace', 'isUpperCase', 'isLetterOrDigit', 'isSpaceChar', 'isJavaIdentifierStart', 'isLowerCase', 'isISOControl', 'isAlphabetic']), self.c(d - 1)), '%s == %s' % (self.c(d - 1), self.ch()), '%s.chars().allMatch(Character::isLetterOrDigit)' % x, '%s.hashCode() == %s.hashCode()' % (x, y)])
    def o(self, d): return pick([self.s, self.s, self.n, self.b, self.c, lambda d: pick(['null', '1.5', '10L', '2.5f', '(Object) null', 'List.of(1)', '(byte) 3', '1e10', '0.1f + 0.2', '100.0', 'new int[0].length', 'Optional.of("z")', '-0.0'])])(d)
SHARED = r'''
    static String cut(String s, int a, int b) { int n = s.length(); int i = Math.max(0, Math.min(a, n)), j = Math.max(i, Math.min(b, n)); return s.substring(i, j); }
    static char at(String s, int i) { return i < 0 || i >= s.length() ? '?' : s.charAt(i); }
    static int num(String s) { try { return Integer.parseInt(s.trim()); } catch (NumberFormatException e) { return e.getMessage().length(); } }
    static String edit(String s, Consumer<StringBuilder> f) { StringBuilder b = new StringBuilder(s); try { f.accept(b); } catch (IndexOutOfBoundsException e) { return "X" + b; } return b + ":" + b.length(); }
    static String title(String s) { StringBuilder b = new StringBuilder(); boolean up = true; for (char c : s.toCharArray()) { b.append(up ? Character.toUpperCase(c) : Character.toLowerCase(c)); up = !Character.isLetterOrDigit(c); } return b.toString(); }
    static String block(String s, int n) { return """
        <a href="%s">
            \tn=%d\sx
          "quoted" \
        joined\n""".formatted(s, n) + s; }
    static String chars(String s) { String r = ""; for (int i = 0; i < s.length(); i++) { char c = s.charAt(i); r += Character.isLetter(c) ? "L" : Character.isDigit(c) ? "D" : Character.isWhitespace(c) ? "W" : Character.isSurrogate(c) ? "S" : "."; } return r; }
    static String words(String s) { Map<String, Integer> m = new TreeMap<>(); for (String w : s.split("\\W+")) { if (!w.isEmpty()) m.merge(w.toLowerCase(), 1, Integer::sum); } return m.toString(); }
    static String show(String s) { StringBuilder b = new StringBuilder(); for (int c : s.codePoints().toArray()) { if (c < ' ' || c > 126 || c == '\\') { b.append('\\').append(Integer.toHexString(c)).append(';'); } else { b.append((char) c); } } return b.toString(); }
    static void run(String n, Supplier<String> t) { String r; try { r = show(t.get()); } catch (RuntimeException e) { r = e.getClass().getName() + (e instanceof NullPointerException ? "" : " " + e.getMessage()); } System.out.println("t" + n + " " + r); }'''
def program(n, tests, wide):
    g = G(wide)
    name = 'Sg%d' % n
    o = ['import java.util.*;', 'import java.util.function.*;', 'import java.util.regex.*;', 'import java.util.stream.*;', 'public class %s {' % name + SHARED]
    runs = []
    for i in range(tests):
        ret = pick(['s', 's', 's', 'n', 'b', 'o'])
        d = pick([1, 2, 2, 3])
        e = {'s': g.s, 'n': g.n, 'b': g.b, 'o': g.o}[ret](d)
        o += ['    //<<%d' % i, '    static String t%d(String s, String t, String u) {' % i, '        return "" + (%s);' % e, '    }', '    //>>%d' % i]
        for j in range(3): runs.append('        { String s = %s, t = %s, u = %s; run("%d.%d", () -> t%d(s, t, u)); } //==%d' % (g.lit(), g.lit(), g.lit(), i, j, i, i))
    # no method of a class file over 64 KB: the runs in methods of forty
    parts = [runs[k:k + 40] for k in range(0, len(runs), 40)]
    for k, part in enumerate(parts): o += ['    static void part%d() {' % k] + part + ['    }']
    o += ['    public static void main(String[] args) {'] + ['        part%d();' % k for k in range(len(parts))] + ['    }', '}']
    return name, '\n'.join(o)
if __name__ == '__main__':
    seed, programs, tests, out = int(sys.argv[1]), int(sys.argv[2]), int(sys.argv[3]), sys.argv[4]
    wide = len(sys.argv) > 5
    R.seed(seed)
    with open(out, 'w') as f:
        for n in range(programs):
            name, src = program(n, tests, wide)
            f.write('//// %s\n%s\n' % (name, src))
