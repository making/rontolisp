import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

public class Kinds {
    record P(int x) { }
    static class Node { Node next; int[] cells; String name; Integer boxed; Runnable run; }

    static void attempt(String what, Runnable r) {
        try {
            r.run();
            System.out.println(what + " ok");
        } catch (RuntimeException e) {
            System.out.println(what + " " + e.getClass().getName());
        }
    }

    public static void main(String[] args) {
        Node n = new Node();
        Node none = args.length == 0 ? null : n;
        P p = args.length == 0 ? null : new P(1);
        attempt("unbox null", () -> { int v = n.boxed + 1; System.out.println(v); });
        attempt("unbox null long", () -> { List<Long> l = new ArrayList<>(); l.add(null); long v = l.get(0); System.out.println(v); });
        attempt("unbox null double", () -> { List<Double> l = new ArrayList<>(); l.add(null); double v = l.get(0) * 2; System.out.println(v); });
        attempt("unbox null char", () -> { List<Character> l = new ArrayList<>(); l.add(null); char v = l.get(0); System.out.println(v); });
        attempt("unbox null boolean", () -> { List<Boolean> l = new ArrayList<>(); l.add(null); if (l.get(0)) System.out.println("t"); });
        attempt("null field", () -> System.out.println(n.next.name));
        attempt("null field write", () -> { none.name = "x"; });
        attempt("null array read", () -> System.out.println(n.cells[0]));
        attempt("null array write", () -> { n.cells[0] = 1; });
        attempt("null array length", () -> System.out.println(n.cells.length));
        attempt("null string", () -> System.out.println(n.name.length()));
        attempt("null string call", () -> System.out.println(n.name.charAt(0)));
        attempt("null record", () -> System.out.println(p.x()));
        attempt("null runnable", () -> n.run.run());
        attempt("null list", () -> { List<String> l = args.length == 0 ? null : new ArrayList<>(); System.out.println(l.size()); });
        attempt("null iteration", () -> { List<String> l = args.length == 0 ? null : new ArrayList<>(); for (String s : l) System.out.println(s); });
        attempt("null switch", () -> { String s = n.name; switch (s) { case "a" -> System.out.println("a"); default -> System.out.println("d"); } });
        attempt("null compare", () -> { List<String> l = new ArrayList<>(); l.add(null); l.add("a"); l.sort(null); });
        attempt("null sync", () -> { synchronized (none) { System.out.println("s"); } });
        attempt("null throw", () -> { RuntimeException e = args.length == 0 ? null : new RuntimeException(); throw e; });
    }
}
