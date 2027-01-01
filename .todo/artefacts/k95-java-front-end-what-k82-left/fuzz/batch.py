# batch.py NAME IN OUT: a hand-written batch: IN holds shared declarations, then a line "====", then snippets separated by lines "--": each the body of a
# method giving a String (its last line may be an expression after "=> "); OUT a Four batch
import sys
name, src, out = sys.argv[1:4]
text = open(src).read()
shared, tests = text.split('\n====\n', 1)
o = ['//// ' + name, 'import java.math.*;', 'import java.util.*;', 'import java.util.concurrent.*;', 'import java.util.concurrent.atomic.*;', 'import java.util.function.*;', 'import java.util.stream.*;', 'public class %s {' % name, shared]
n = 0
runs = []
for t in tests.split('\n--\n'):
    t = t.strip('\n')
    if not t.strip(): continue
    lines = t.split('\n')
    if lines[-1].startswith('=> '): lines[-1] = 'return "" + (%s);' % lines[-1][3:].rstrip(';')
    o += ['    //<<%d' % n, '    static String t%d() throws Exception {' % n] + ['        ' + l for l in lines] + ['    }', '    //>>%d' % n]
    runs.append('        run(%d, %s::t%d); //==%d' % (n, name, n, n))
    n += 1
o += ['    static void run(int n, Callable<String> t) { String r; try { r = t.call(); } catch (Exception e) { r = e.getClass().getName() + (e instanceof NullPointerException ? "" : " " + e.getMessage()); } System.out.println("t" + n + " " + r); }',
      '    public static void main(String[] args) {'] + runs + ['    }', '}', '']
open(out, 'w').write('\n'.join(o))
