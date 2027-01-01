import java.util.*;
public class Bridge {
    static class Foo implements Comparable<Foo> {
        final int n; Foo(int n) { this.n = n; }
        public int compareTo(Foo other) { return n - other.n; }
    }
    static class ByLength implements Comparator<String> {
        public int compare(String a, String b) { return a.length() - b.length(); }
    }
    interface Op<A, B> { B of(A a); }
    static class Twice implements Op<Integer, Integer> { public Integer of(Integer a) { return a * 2; } }
    static class Unused implements Op<String, Integer> { public Integer of(String a) { return 7; } }
    @SuppressWarnings("unchecked")
    public static void main(String[] args) {
        Runnable[] all = {
            () -> System.out.println(((Comparable) new Foo(1)).compareTo("x")),
            () -> System.out.println(((Comparable<Object>) (Object) new Foo(1)).compareTo(new Foo(3))),
            () -> { List l = new ArrayList(List.of(1, "ab")); l.sort(new ByLength()); System.out.println(l); },
            () -> { List l = new ArrayList(List.of("abc", "ab")); l.sort(new ByLength()); System.out.println(l); },
            () -> System.out.println(((Op<Object, Object>) (Op) new Twice()).of(4)),
            () -> System.out.println(((Op<Object, Object>) (Op) new Twice()).of("x")),
            () -> System.out.println(((Op<Object, Object>) (Op) new Unused()).of("x")),
            () -> System.out.println(((Op<Object, Object>) (Op) new Unused()).of(1)),
            () -> { Map m = new TreeMap(new ByLength()); m.put("a", 1); m.put(2, 2); System.out.println(m); },
            () -> { List l = new ArrayList(List.of(new Foo(1), "ab")); Collections.sort(l); System.out.println(l); },
        };
        for (Runnable r : all) {
            try { r.run(); } catch (ClassCastException e) { System.out.println(e.getMessage().split(" \\(")[0]); }
        }
    }
}
