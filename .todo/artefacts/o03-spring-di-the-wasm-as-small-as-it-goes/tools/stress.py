"""stress.py SOURCE OUT: WasmRawIntegers.java with every place that holds integers made a number, whatever it
weighs (-Dstress.raw=true), and every function some calls hand integers given a second body (-Dstress.split=true):
compiled in front of the tree's classes, any test run with -ea then asks what the conditions allow."""
import sys

source, target = sys.argv[1:3]
s = open(source).read()


def rep(a, b):
    global s
    assert s.count(a) == 1, (s.count(a), a)
    s = s.replace(a, b)


rep('''		keep(taken, ties, node, boxed, number);
''', '''		if (Boolean.getBoolean("stress.raw")) {
			this.raw.or(this.integers);
		}
		else {
			keep(taken, ties, node, boxed, number);
		}
''')
rep('''	private BitSet numbers(int callee, List<Call> sites, BitSet stored, long[] inside) {
''', '''	private BitSet numbers(int callee, List<Call> sites, BitSet stored, long[] inside) {
		if (Boolean.getBoolean("stress.split")) {
			BitSet all = new BitSet();
			for (Call site : sites) {
				for (int k = 0; k < site.worth().length; k++) {
					if (site.worth()[k] >= 0 && !stored.get(this.base[callee] + k)) {
						all.set(k);
					}
				}
				if (!all.isEmpty()) {
					break;
				}
			}
			return all;
		}
''')
rep('''			return shorter.length < written.length ? shorter : written;
''', '''			return Boolean.getBoolean("stress.split") || shorter.length < written.length ? shorter : written;
''')
open(target, 'w').write(s)
