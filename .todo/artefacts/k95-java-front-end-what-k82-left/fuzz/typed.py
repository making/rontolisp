# typed.py: what the table-driven generators share -- for each type templates of expressions, `T` in them an expression of type T; a program of tests, each
# one value shown, for Four.java (-Dtidy=true)
import random, re, sys
R = random.Random(0)
def pick(a): return R.choice(a)
def chance(p): return R.random() < p
class Typed:
    def __init__(self, leaf, rules): self.leaf, self.rules, self.k = leaf, rules, 0
    def gen(self, t, d):
        if d <= 0 or t not in self.rules or t in self.leaf and chance(0.12): return self.fill(pick(self.leaf[t]), d - 1)
        return self.fill(pick(self.rules[t]), d - 1)
    def fill(self, template, d):
        self.k += 1; k = str(self.k)
        return re.sub(r'`(\w+)`', lambda m: self.gen(m[1], d), template.replace('§', k))
SHOW = '''    static String show(Object o) {
        if (o instanceof byte[] a) return Arrays.toString(a);
        if (o instanceof int[] a) return Arrays.toString(a);
        if (o instanceof long[] a) return Arrays.toString(a);
        if (o instanceof double[] a) return Arrays.toString(a);
        if (o instanceof Object[] a) return Arrays.toString(a);
        return String.valueOf(o);
    }
    static void run(int n, Callable<Object> t) { String r; try { r = show(t.call()); } catch (Exception e) { r = e.getClass().getName() + (e instanceof NullPointerException || e instanceof ClassCastException ? "" : " " + e.getMessage()) + (e.getCause() == null ? "" : " of " + e.getCause().getClass().getName()); } System.out.println("t" + n + " " + r); }'''
def program(name, tests, body, imports, shared):
    o = ['import java.util.*;', 'import java.util.concurrent.*;'] + ['import %s;' % i for i in imports] + ['public class %s {' % name, SHOW, shared]
    for i in range(tests): o += ['    //<<%d' % i, '    static Object t%d() throws Exception {' % i, '        ' + body(), '    }', '    //>>%d' % i]
    runs = ['        run(%d, %s::t%d); //==%d' % (i, name, i, i) for i in range(tests)]
    parts = [runs[k:k + 50] for k in range(0, len(runs), 50)]
    for k, part in enumerate(parts): o += ['    static void part%d() {' % k] + part + ['    }']
    return '\n'.join(o + ['    public static void main(String[] args) {'] + ['        part%d();' % k for k in range(len(parts))] + ['    }', '}'])
def main(prefix, body, imports, shared):
    seed, programs, tests, out = int(sys.argv[1]), int(sys.argv[2]), int(sys.argv[3]), sys.argv[4]
    R.seed(seed)
    with open(out, 'w') as f:
        for n in range(programs): f.write('//// %s%d\n%s\n' % (prefix, n, program('%s%d' % (prefix, n), tests, body, imports, shared)))
