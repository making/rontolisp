# polluted.py K95FUZZ WHICH SEED PROGRAMS TESTS OUT [P]: the programs of WHICH (functions, results, inside, generics, streams) of k95's fuzz/, with
# every P-th leaf of another class behind a type argument (G.<T>bad(..), an unchecked cast), the words of a ClassCastException printed (a lambda's
# "L"); a batch for k95's Four.java (-Dtidy=true), read with poldiff.py
import re, sys
sys.dont_write_bytecode = True
sys.path.insert(0, sys.argv[1])
which, seed, programs, tests, out = sys.argv[2], int(sys.argv[3]), int(sys.argv[4]), int(sys.argv[5]), sys.argv[6]
P = float(sys.argv[7]) if len(sys.argv) > 7 else 0.2
def leaf(R, t, text, types, good):
    """a value of a type, or of another one behind it"""
    return 'G.<%s>bad(%s)' % (text, good(R.choice([x for x in types if x != t]))) if R.random() < P else good(t)
if which in ('functions', 'results'):
    import functions as F
    good, R = F.value, F.R
    F.value = lambda t: leaf(R, t, t, F.T, good)
    M = __import__(which)
elif which == 'inside':
    import inside as M
    R = M.R
    class Args(dict):
        def __getitem__(self, t):
            good = lambda u: R.choice(dict.__getitem__(self, u))
            return dict.__getitem__(self, t) if t == 'Object' else [leaf(R, t, t, list(self), good)]
    M.ARGS = Args(M.ARGS)
elif which == 'generics':
    import generics as M
    good, R = M.value, M.R
    M.value = lambda t: good(t) if isinstance(t, tuple) else leaf(R, t, t, M.T, good)
else:
    import streams as M
    good, R = M.Gen.constant, M.R
    M.Gen.constant = lambda self, t: leaf(R, t, M.text(t), ['Integer', 'String', 'Double', 'Long', 'City'], lambda u: good(self, u))
def put(pattern, by, s):
    s, k = re.subn(pattern, by, s, count=1)
    assert k == 1, pattern
    return s
def words(s, n):
    s = put(r'static class G \{', 'static class G { @SuppressWarnings("unchecked") static <T> T bad(Object o) { return (T) o; }', s)
    s = put(r'\(e instanceof NullPointerException( \|\| e instanceof ClassCastException)? \? "" : " " \+ e\.getMessage\(\)\)',
        '(e instanceof NullPointerException ? "" : e instanceof ClassCastException && (e.getMessage() == null || e.getMessage().contains("$$Lambda")) ? " L" : " " + e.getMessage())', s)
    if which == 'streams' and n % 2:
        s = put(r'(List<Integer> NUMS = )List\.of\(((?:-?\d+, ){3})-?\d+(.*)\);', r'\1G.bad(List.of(\2"n"\3));', s)
        s = put(r'(List<String> WORDS = )List\.of\(((?:"[^"]*", ){4})"[^"]*"(.*)\);', r'\1G.bad(List.of(\g<2>7\3));', s)
    return s
if M.R is not R: M.R.seed(seed + 1)
R.seed(seed)
with open(out, 'w') as f:
    for n in range(programs):
        name, src = M.program(n, tests)
        f.write('//// %s\n%s\n' % (name, words(src, n)))
