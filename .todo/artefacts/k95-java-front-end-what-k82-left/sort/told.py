# told.py DIR: programs whose comparators tell what they are asked, one for each way, written to
# DIR; ToldPlain and ToldPlainMap do not tell. Each runs under a JDK (java X.java) and here.
import sys
D=sys.argv[1]+'/'
head='''import java.util.*;
import java.util.concurrent.atomic.*;
import java.util.function.*;
import java.util.stream.*;

public class %s {
    record P(int x, String name, double d) {}
    static int count;
    static long pairs;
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
'Prints':('','''        List<P> all = made(40);
        all.sort((a, b) -> { System.out.print(a.name() + ":" + b.name() + " "); return Integer.compare(a.x(), b.x()); });
        System.out.println(names(all));'''),
'Counts':('''    static int cmp(P a, P b) { count++; return Integer.compare(a.x(), b.x()); }''','''        List<P> all = made(400);
        all.sort(ANAME::cmp);
        System.out.println(count + " " + names(all));'''),
'Calls':('''    static int cmp(P a, P b) { seen(a, b); return Integer.compare(a.x(), b.x()); }
    static void seen(P a, P b) { pairs = pairs * 31 + a.x() * 7 + b.x(); }''','''        List<P> all = made(400);
        all.sort((a, b) -> cmp(a, b));
        System.out.println(pairs + " " + names(all));'''),
'Record':('''    record Q(int x, int y) implements Comparable<Q> { public int compareTo(Q o) { count++; return x != o.x ? Integer.compare(x, o.x) : Integer.compare(y, o.y); } }''','''        List<Q> all = made(300).stream().map(p -> new Q(p.x(), p.name().length())).collect(Collectors.toList());
        Collections.sort(all);
        Object[] array = made(200).stream().map(p -> new Q(p.x(), 1)).toArray();
        Arrays.sort(array);
        System.out.println(count + " " + all.get(7));'''),
'Atomic':('','''        AtomicInteger n = new AtomicInteger();
        List<P> all = made(300);
        List<P> sorted = all.stream().sorted((a, b) -> n.incrementAndGet() > 0 ? a.x() - b.x() : 0).toList();
        System.out.println(n + " " + names(sorted));'''),
'Key':('','''        List<P> all = made(300);
        all.sort(Comparator.comparing(p -> { count++; return p.x(); }));
        System.out.println(count + " " + names(all));'''),
'KeyThen':('','''        List<P> all = made(300);
        int[] n = {0};
        all.sort(Comparator.comparingInt(P::x).thenComparing(p -> { n[0]++; return p.name(); }));
        System.out.println(n[0] + " " + names(all));'''),
'Anon':('','''        List<String> log = new ArrayList<>();
        List<P> all = made(100);
        Collections.sort(all, new Comparator<P>() { public int compare(P a, P b) { log.add(a.name() + b.name()); return Integer.compare(a.x(), b.x()); } });
        System.out.println(log.hashCode() + " " + log.size() + " " + names(all));'''),
'Named':('''    static class ByX implements Comparator<P> { int asked; @Override public int compare(P a, P b) { asked++; return a.x() - b.x(); } }''','''        ByX by = new ByX();
        List<P> all = made(100);
        all.sort(by.reversed());
        System.out.println(by.asked + " " + names(all));'''),
'Field':('''    static final Comparator<P> BY = Comparator.comparing(p -> { count++; return p.x(); });''','''        List<P> all = made(300);
        all.sort(BY);
        System.out.println(count + " " + names(all));'''),
'Never':('','''        List<P> all = made(300);
        try { all.sort((a, b) -> a.x() > b.x() ? 1 : -1); System.out.println(names(all)); } catch (IllegalArgumentException e) { System.out.println(e); }'''),
'NeverIf':('''    static int cmp(P a, P b) { if (a.x() < b.x()) { return -1; } return 1; }''','''        P[] all = made(300).toArray(new P[0]);
        try { Arrays.sort(all, ANAME::cmp); System.out.println(names(Arrays.asList(all))); } catch (IllegalArgumentException e) { System.out.println(e); }'''),
'Cut':('','''        List<P> all = made(300);
        try { all.sort((a, b) -> (int) (a.d() - b.d())); System.out.println(names(all)); } catch (IllegalArgumentException e) { System.out.println(e); }'''),
'Log':('','''        StringBuilder log = new StringBuilder();
        List<P> all = made(60);
        all.sort((a, b) -> { log.append(a.x()).append('/').append(b.x()).append(' '); return a.name().compareTo(b.name()); });
        System.out.println(log);'''),
'Tree':('','''        TreeMap<Integer, Integer> m = new TreeMap<>((a, b) -> { count++; return a.compareTo(b); });
        for (int i = 0; i < 100; i++) { m.put(i * 37 % 101, i); }
        SortedMap<Integer, Integer> part = m.subMap(10, 60);
        System.out.println(part.size() + part.size() + " " + part.keySet().remove(20) + part.keySet().remove(20) + " " + count);'''),
'Random':('','''        Random r = new Random(5);
        List<P> all = made(80);
        try { all.sort((a, b) -> r.nextInt(3) - 1); System.out.println(names(all)); } catch (IllegalArgumentException e) { System.out.println(e); }'''),
'Mixed':('''    interface Shape { double area(); }
    record Sq(double s) implements Shape { public double area() { count++; return s * s; } }''','''        List<Shape> all = made(100).stream().map(p -> (Shape) new Sq(p.d())).collect(Collectors.toList());
        all.sort((a, b) -> Double.compare(a.area(), b.area()));
        System.out.println(count + " " + all.get(3));'''),
# not told
'Plain':('','''        List<P> all = made(300);
        all.sort((a, b) -> Integer.compare(a.x(), b.x()));
        all.sort((a, b) -> a.x() - b.x());
        all.sort(Comparator.comparing(P::name).thenComparing(p -> p.d()).reversed());
        all.sort((a, b) -> { int n = a.name().compareTo(b.name()); if (n != 0) { return n; } return 0; });
        all.sort((a, b) -> a.x() < b.x() ? -1 : a.x() > b.x() ? 1 : 0);
        System.out.println(names(all));'''),
'PlainMap':('''    record Q(int x, int y) implements Comparable<Q> { public int compareTo(Q o) { return x != o.x ? Integer.compare(x, o.x) : Integer.compare(y, o.y); } }''','''        TreeMap<Q, Integer> m = new TreeMap<>();
        for (P p : made(50)) { m.merge(new Q(p.x(), 1), 1, Integer::sum); }
        List<Q> all = new ArrayList<>(m.keySet());
        Collections.sort(all);
        System.out.println(m.headMap(new Q(9, 0)).size() + " " + all.get(2) + " " + m.tailMap(new Q(9, 0)).keySet().remove(new Q(9, 1)));'''),
}
for k,(decl,main) in kinds.items():
    n='Told'+k
    open(D+n+'.java','w').write(head%(n,decl.replace('ANAME',n),main.replace('ANAME',n)))
