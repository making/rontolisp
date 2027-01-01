# snippets.py IN OUT NAME: a batch for Four.java of snippets written by hand (snippets/*.in): shared declarations, "====", then snippets
# between lines "--": static members ("@@" is the number of the snippet) and a last line "=> expression", whose value is the answer
import sys, re
src = open(sys.argv[1]).read(); name = sys.argv[3]
shared, tests = src.split('\n====\n', 1)
ts = [t for t in re.split(r'\n--\n', '\n' + tests.strip('\n') + '\n') if t.strip()]
o = ['//// ' + name, 'import java.util.*;', 'import java.util.concurrent.*;', 'import java.util.concurrent.atomic.*;', 'import java.util.function.*;', 'import java.util.stream.*;', 'public class %s {' % name, shared,
     '    interface Body { Object get() throws Exception; }', '    static void run(int n, Body b) { String r; try { Object v = b.get(); r = v instanceof Object[] a ? Arrays.deepToString(a) : String.valueOf(v); } catch (Exception e) { r = e.getClass().getName() + (e instanceof NullPointerException || e instanceof ClassCastException ? "" : " " + e.getMessage()); } System.out.println("t" + n + " " + r); }']
runs = []
for i, t in enumerate(ts):
    decl, _, ex = ('\n' + t).rpartition('\n=> ')
    ren = lambda s: re.sub(r'@@', str(i), s)
    o += ['    //<<%d' % i, ren(decl), '    static Object t%d() throws Exception { return %s; }' % (i, ren(ex.strip())), '    //>>%d' % i]
    runs.append('        run(%d, %s::t%d); //==%d' % (i, name, i, i))
o += ['    public static void main(String[] args) {'] + runs + ['    }', '}']
open(sys.argv[2], 'w').write('\n'.join(o) + '\n')
print(len(ts), 'tests')
