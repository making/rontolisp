import java.util.*;
import java.util.function.*;

/** What a JDK answers for the members met: ties, nulls, which collection is asked, messages. */
public class Met {
    static class Asked<E> extends AbstractList<E> {
        final String name; final List<E> held;
        Asked(String name, List<E> held) { this.name = name; this.held = held; }
        public E get(int i) { return held.get(i); }
        public int size() { return held.size(); }
        public boolean contains(Object o) { System.out.print(name + "?" + o + " "); return held.contains(o); }
        public Iterator<E> iterator() { System.out.print(name + "/ "); return held.iterator(); }
    }
    static class AskedSet<E> extends AbstractSet<E> {
        final String name; final List<E> held;
        AskedSet(String name, List<E> held) { this.name = name; this.held = held; }
        public int size() { return held.size(); }
        public boolean contains(Object o) { System.out.print(name + "?" + o + " "); return held.contains(o); }
        public Iterator<E> iterator() { System.out.print(name + "/ "); return held.iterator(); }
    }
    static void attempt(String what, Supplier<?> s) {
        try { System.out.println(what + " = " + s.get()); }
        catch (RuntimeException e) { System.out.println(what + " ! " + e.getClass().getName() + ": " + e.getMessage()); }
    }
    static Object run(Runnable r) { r.run(); return "done"; }
    public static void main(String[] args) {
        Comparator<String> byLength = Comparator.comparingInt(String::length);
        BinaryOperator<String> longer = BinaryOperator.maxBy(byLength), shorter = BinaryOperator.minBy(byLength);
        System.out.println(longer.apply("aa", "b") + longer.apply("b", "aa") + longer.apply("x", "y") + shorter.apply("aa", "b") + shorter.apply("b", "aa") + shorter.apply("x", "y"));
        attempt("maxBy(null)", () -> BinaryOperator.maxBy(null));
        attempt("minBy(null)", () -> BinaryOperator.minBy(null));
        Comparator<String> loud = (a, b) -> { System.out.print(a + ":" + b + " "); return a.compareTo(b); };
        System.out.println(BinaryOperator.maxBy(loud).apply("p", "q") + BinaryOperator.minBy(loud).apply("p", "q") + BinaryOperator.maxBy(loud).andThen(String::length).apply("p", "qq"));
        List<Integer> l123 = List.of(1, 2, 3), l45 = List.of(4, 5), l3 = List.of(3), none = List.of();
        for (int i = 0; i < 9; i++) {
            List<Integer> a = i % 3 == 0 ? l123 : i % 3 == 1 ? l45 : none, b = i / 3 == 0 ? l3 : i / 3 == 1 ? l123 : none;
            System.out.println("LL " + a + b + " " + Collections.disjoint(new Asked<>("a", a), new Asked<>("b", b)));
            System.out.println("LS " + a + b + " " + Collections.disjoint(new Asked<>("a", a), new AskedSet<>("b", b)));
            System.out.println("SL " + a + b + " " + Collections.disjoint(new AskedSet<>("a", a), new Asked<>("b", b)));
            System.out.println("SS " + a + b + " " + Collections.disjoint(new AskedSet<>("a", a), new AskedSet<>("b", b)));
        }
        attempt("disjoint(null, l)", () -> Collections.disjoint(null, l3));
        attempt("disjoint(l, null)", () -> Collections.disjoint(l3, null));
        attempt("disjoint(null elements, List.of)", () -> Collections.disjoint(Arrays.asList(1, null), l3));
        attempt("disjoint(List.of, null elements)", () -> Collections.disjoint(l3, Arrays.asList(1, null)));
        attempt("disjoint(empty, null elements)", () -> Collections.disjoint(none, Arrays.asList(1, null)));
        List<Integer> dest = new ArrayList<>(List.of(9, 9, 9, 9));
        attempt("copy", () -> run(() -> Collections.copy(dest, l123)));
        System.out.println(dest);
        attempt("copy short", () -> run(() -> Collections.copy(new ArrayList<>(l3), l123)));
        attempt("copy unmodifiable", () -> run(() -> Collections.copy(List.of(1, 2, 3), l123)));
        attempt("copy none into unmodifiable", () -> run(() -> Collections.copy(List.of(1, 2, 3), none)));
        attempt("copy linked", () -> { List<Object> d = new LinkedList<>(List.of("a", "b", "c", "d")); Collections.copy(d, l123); return d; });
        attempt("copy null", () -> run(() -> Collections.copy(null, l123)));
        attempt("copy of null", () -> run(() -> Collections.copy(dest, null)));
        String[] s = {"a", "bb", "ccc", "dddd", "eeeee"};
        Integer[] boxed = {1, 3, 5, 7, 9};
        int[] n = {1, 3, 5, 7, 9}; long[] g = {1, 3, 5, 7, 9}; double[] d = {-1.5, -0.0, 0.0, 2.5, Double.NaN}; char[] c = {'a', 'c', 'e'};
        for (int k = 0; k <= 10; k++) {
            int key = k;
            System.out.print(Arrays.binarySearch(boxed, k) + "/" + Arrays.binarySearch(boxed, 1, 4, k) + "/" + Arrays.binarySearch(n, 1, 4, k) + "/" + Arrays.binarySearch(g, 1, 4, k) + "/" + Arrays.binarySearch(boxed, k, Comparator.naturalOrder()) + "/" + Arrays.binarySearch(boxed, 0, 3, k, null) + " ");
        }
        System.out.println();
        System.out.println(Arrays.binarySearch(s, "zzz", byLength) + " " + Arrays.binarySearch(s, 0, 2, "zzz", byLength) + " " + Arrays.binarySearch(d, 0, 5, 0.0) + " " + Arrays.binarySearch(d, 0, 5, -0.0) + " " + Arrays.binarySearch(d, 1, 5, Double.NaN) + " " + Arrays.binarySearch(c, 0, 2, 'e') + " " + Arrays.binarySearch(c, 1, 3, 'e'));
        attempt("range from > to", () -> Arrays.binarySearch(n, 3, 2, 1));
        attempt("range from < 0", () -> Arrays.binarySearch(n, -1, 2, 1));
        attempt("range to > length", () -> Arrays.binarySearch(boxed, 1, 6, 1, Comparator.naturalOrder()));
        attempt("empty range", () -> Arrays.binarySearch(boxed, 2, 2, 5));
        attempt("search asks", () -> { StringBuilder sb = new StringBuilder(); int at = Arrays.binarySearch(s, "zz", (x, y) -> { sb.append(x).append(':').append(y).append(' '); return x.length() - y.length(); }); return sb.toString() + at; });
        int[] p = {1, 2, 3, 4}, q = {1, 2, 4}, r = {1, 2};
        System.out.println(Arrays.mismatch(p, q) + " " + Arrays.mismatch(p, r) + " " + Arrays.mismatch(p, p) + " " + Arrays.mismatch(p, p.clone()) + " " + Arrays.mismatch(new int[0], r) + " " + Arrays.mismatch(new int[0], new int[0]));
        System.out.println(Arrays.compare(p, q) + " " + Arrays.compare(q, p) + " " + Arrays.compare(p, r) + " " + Arrays.compare(r, p) + " " + Arrays.compare(p, p.clone()) + " " + Arrays.compare(null, p) + " " + Arrays.compare(p, null) + " " + Arrays.compare((int[]) null, null));
        System.out.println(Arrays.compare(new String[] {"a", "c"}, new String[] {"a", "bb"}) + " " + Arrays.compare(new String[] {"a"}, new String[] {"a", null}) + " " + Arrays.compare(new String[] {null}, new String[] {"a"}) + " " + Arrays.compare(new String[] {"a"}, new String[] {null}));
        System.out.println(Arrays.equals(p, 0, 2, q, 0, 2) + " " + Arrays.equals(p, 1, 3, q, 1, 3) + " " + Arrays.equals(p, 0, 2, r, 0, 1));
        attempt("mismatch null", () -> Arrays.mismatch(p, null));
    }
}
