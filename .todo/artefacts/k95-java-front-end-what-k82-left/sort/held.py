# held.py DIR: programs whose comparators are made of a function held in a variable, a field, a parameter
# or answered by a method, written to DIR; ToldVarPlain does not tell. Each runs under a JDK and here.
import sys
D=sys.argv[1]+'/'
head='''import java.util.*;
import java.util.function.*;
import java.util.stream.*;

public class %s {
    record P(int x, String name, double d) {}
    static int count;
    static List<P> made(int n) {
        List<P> all = new ArrayList<>();
        int state = 11;
        for (int i = 0; i < n; i++) {
            state = state * 1103515245 + 12345;
            int any = (state >>> 8) %% 40;
            all.add(new P(any, "n" + i, any / 8.0));
        }
        return all;
    }
    static String names(Collection<P> all) {
        return all.stream().map(P::name).collect(Collectors.joining(" "));
    }
%s
    public static void main(String[] args) {
%s
    }
}
'''
kinds={
'Local':('','''        Function<P, Integer> key = p -> { count++; return p.x(); };
        List<P> all = made(300);
        all.sort(Comparator.comparing(key));
        System.out.println(count + " " + names(all));'''),
'Int':('','''        int[] n = {0};
        ToIntFunction<P> key = p -> { n[0]++; return p.x(); };
        List<P> all = made(300);
        all.sort(Comparator.comparingInt(key));
        System.out.println(n[0] + " " + names(all));'''),
'Field':('''    static final Function<P, String> KEY = p -> { count++; return p.name(); };''','''        List<P> all = made(300);
        all.sort(Comparator.comparingInt(P::x).thenComparing(KEY));
        System.out.println(count + " " + names(all));'''),
'Param':('''    static <T> void by(List<T> all, Function<T, Integer> key) { all.sort(Comparator.comparing(key)); }''','''        List<P> all = made(300);
        by(all, p -> { count++; return p.x(); });
        System.out.println(count + " " + names(all));'''),
'Method':('''    static Function<P, Integer> key() { return p -> { count++; return p.x(); }; }''','''        List<P> all = made(300);
        all.sort(Comparator.comparing(key()));
        System.out.println(count + " " + names(all));'''),
'Ref':('''    static Integer x(P p) { count++; return p.x(); }''','''        Function<P, Integer> key = ANAME::x;
        List<P> all = made(300);
        all.sort(Comparator.comparing(key));
        System.out.println(count + " " + names(all));'''),
'Cmp':('','''        Comparator<P> by = (a, b) -> { count++; return Integer.compare(a.x(), b.x()); };
        Comparator<P> held = by.thenComparing(P::name);
        List<P> all = made(300);
        all.sort(held);
        System.out.println(count + " " + names(all));'''),
'Tree':('','''        Function<Integer, Integer> key = i -> { count++; return i % 50; };
        TreeMap<Integer, Integer> m = new TreeMap<>(Comparator.comparing(key));
        for (int i = 0; i < 100; i++) { m.put(i * 37 % 101, i); }
        SortedMap<Integer, Integer> part = m.subMap(10, 60);
        System.out.println(part.size() + part.size() + " " + part.keySet().remove(20) + part.keySet().remove(20) + " " + count);'''),
# not told
'Plain':('','''        Function<P, Integer> key = p -> p.x();
        ToIntFunction<P> other = P::x;
        List<P> all = made(300);
        all.sort(Comparator.comparing(key));
        all.sort(Comparator.comparingInt(other).reversed());
        System.out.println(names(all));'''),
}
for k,(decl,main) in kinds.items():
    n='ToldVar'+k
    open(D+n+'.java','w').write(head%(n,decl.replace('ANAME',n),main.replace('ANAME',n)))
