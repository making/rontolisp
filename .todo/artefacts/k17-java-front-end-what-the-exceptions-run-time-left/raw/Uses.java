import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

// A value of another class behind an unchecked cast, used as each kind of thing: run with the
// number of a case, or with none for them all.
public class Uses {
    interface Shape { int area(); String name(); }
    record Square(int side) implements Shape { public int area() { return side * side; } public String name() { return "sq"; } }
    interface Two { int of(int a); }
    record Add(int by) implements Two { public int of(int a) { return a + by; } }
    record Mul(int by) implements Two { public int of(int a) { return a * by; } }
    record Named(String name) { }
    static class Node { int n = 3; String s = "node"; int value() { return n; } String fixed() { return "fixed"; } void set(int v) { n = v; } }
    enum Color { RED, GREEN }

    @SuppressWarnings("unchecked")
    static <T> List<T> list(Object... values) { return (List<T>) new ArrayList<>(Arrays.asList(values)); }

    static int arg(int i) { System.out.println("  arg"); return i; }

    interface Case { void run(); }

    static int asked = -1;
    static int next = 0;

    static void attempt(String what, Case r) {
        int n = next++;
        if (asked >= 0 && asked != n) return;
        System.out.println(n + " " + what);
        try {
            r.run();
            System.out.println("  ok");
        } catch (ClassCastException e) {
            System.out.println("  CCE");
        } catch (RuntimeException e) {
            System.out.println("  " + e.getClass().getName() + " | " + e.getMessage());
        }
    }

    public static void main(String[] args) {
        if (args.length > 0) asked = Integer.parseInt(args[0]);
        attempt("int of a String", () -> { List<Integer> l = list("x"); int v = l.get(0); System.out.println(v); });
        attempt("int of a String, added", () -> { List<Integer> l = list("x"); System.out.println(l.get(0) + 1); });
        attempt("int of a Long", () -> { List<Integer> l = list(5L); int v = l.get(0); System.out.println(v); });
        attempt("int of a Long, added", () -> { List<Integer> l = list(5L); System.out.println(l.get(0) + 1); });
        attempt("int of a Double", () -> { List<Integer> l = list(1.5); int v = l.get(0); System.out.println(v); });
        attempt("int of a Double, added", () -> { List<Integer> l = list(1.5); System.out.println(l.get(0) + 1); });
        attempt("int of a Character", () -> { List<Integer> l = list('c'); System.out.println(l.get(0) + 1); });
        attempt("int of a Boolean", () -> { List<Integer> l = list(true); System.out.println(l.get(0) + 1); });
        attempt("int of a false", () -> { List<Integer> l = list(false); System.out.println(l.get(0) + 1); });
        attempt("int of a record", () -> { List<Integer> l = list(new Named("n")); System.out.println(l.get(0) + 1); });
        attempt("int of a lambda", () -> { Two t = a -> a; List<Integer> l = list(t); System.out.println(l.get(0) + 1); });
        attempt("int of a String, compared", () -> { List<Integer> l = list("x"); System.out.println(l.get(0) > 1); });
        attempt("int of a String, an index", () -> { List<Integer> l = list("x"); System.out.println(new int[3][0].length + args[l.get(0)]); });
        attempt("int of a String, handed", () -> { List<Integer> l = list("x"); System.out.println(arg(l.get(0))); });
        attempt("int of a String, a switch", () -> { List<Integer> l = list("x"); switch (l.get(0)) { case 1 -> System.out.println("1"); default -> System.out.println("d"); } });
        attempt("long of an Integer", () -> { List<Long> l = list(5); long v = l.get(0); System.out.println(v); });
        attempt("long of a String", () -> { List<Long> l = list("x"); System.out.println(l.get(0) + 1); });
        attempt("double of an Integer", () -> { List<Double> l = list(5); double v = l.get(0); System.out.println(v); });
        attempt("double of an Integer, added", () -> { List<Double> l = list(5); System.out.println(l.get(0) + 1); });
        attempt("double of a String", () -> { List<Double> l = list("x"); double v = l.get(0); System.out.println(v); });
        attempt("double of a String, multiplied", () -> { List<Double> l = list("x"); System.out.println(l.get(0) * 2); });
        attempt("char of a String", () -> { List<Character> l = list("x"); char v = l.get(0); System.out.println(v); });
        attempt("char of an Integer", () -> { List<Character> l = list(7); System.out.println(l.get(0) + 1); });
        attempt("boolean of a String", () -> { List<Boolean> l = list("x"); if (l.get(0)) System.out.println("t"); else System.out.println("f"); });
        attempt("boolean of an Integer", () -> { List<Boolean> l = list(1); boolean b = l.get(0); System.out.println(b); });
        attempt("boolean of an Integer, negated", () -> { List<Boolean> l = list(1); System.out.println(!l.get(0)); });
        attempt("length() of an Integer", () -> { List<String> l = list(1); System.out.println(l.get(0).length()); });
        attempt("charAt of an Integer", () -> { List<String> l = list(1); System.out.println(l.get(0).charAt(0)); });
        attempt("isEmpty of an Integer", () -> { List<String> l = list(1); System.out.println(l.get(0).isEmpty()); });
        attempt("equals of an Integer as a String", () -> { List<String> l = list(1); System.out.println(l.get(0).equals("x")); });
        attempt("String of an Integer printed", () -> { List<String> l = list(1); String s = l.get(0); System.out.println(s); });
        attempt("String of an Integer joined", () -> { List<String> l = list(1); System.out.println("a" + l.get(0)); });
        attempt("interface, one body, of a String", () -> { List<Shape> l = list("x"); System.out.println(l.get(0).area()); });
        attempt("interface, one body reading nothing", () -> { List<Shape> l = list("x"); System.out.println(l.get(0).name()); });
        attempt("interface, one body, of a record", () -> { List<Shape> l = list(new Named("n")); System.out.println(l.get(0).area()); });
        attempt("interface, one body, of a lambda", () -> { Two t = a -> a; List<Shape> l = list(t); System.out.println(l.get(0).area()); });
        attempt("interface, two bodies, of a String", () -> { List<Two> l = list("x"); System.out.println(l.get(0).of(arg(1))); });
        attempt("interface, two bodies, of a record", () -> { List<Two> l = list(new Named("n")); System.out.println(l.get(0).of(arg(1))); });
        attempt("class's method of a String", () -> { List<Node> l = list("x"); System.out.println(l.get(0).value()); });
        attempt("class's method of a record", () -> { List<Node> l = list(new Named("n")); System.out.println(l.get(0).value()); });
        attempt("class's method reading nothing", () -> { List<Node> l = list("x"); System.out.println(l.get(0).fixed()); });
        attempt("class's setter of a String", () -> { List<Node> l = list("x"); l.get(0).set(1); });
        attempt("class's field of a String", () -> { List<Node> l = list("x"); System.out.println(l.get(0).n); });
        attempt("class's field of a record", () -> { List<Node> l = list(new Named("n")); System.out.println(l.get(0).s); });
        attempt("class's field of a String, set", () -> { List<Node> l = list("x"); l.get(0).n = 2; });
        attempt("record's component of a String", () -> { List<Square> l = list("x"); System.out.println(l.get(0).side()); });
        attempt("record's component of a record", () -> { List<Square> l = list(new Named("n")); System.out.println(l.get(0).side()); });
        attempt("array of a String", () -> { List<int[]> l = list("x"); System.out.println(l.get(0)[0]); });
        attempt("array of a record", () -> { List<int[]> l = list(new Named("n")); System.out.println(l.get(0)[0]); });
        attempt("array of a String, set", () -> { List<int[]> l = list("x"); l.get(0)[0] = 1; });
        attempt("array of a String, its length", () -> { List<int[]> l = list("x"); System.out.println(l.get(0).length); });
        attempt("array of an Integer, its length", () -> { List<int[]> l = list(1); System.out.println(l.get(0).length); });
        attempt("array of int of an array of String", () -> { List<int[]> l = list((Object) new String[] {"a"}); System.out.println(l.get(0)[0] + 1); });
        attempt("array of String of a String", () -> { List<String[]> l = list("x"); System.out.println(l.get(0)[0]); });
        attempt("enum's ordinal of a String", () -> { List<Color> l = list("x"); System.out.println(l.get(0).ordinal()); });
        attempt("enum's switch of a String", () -> { List<Color> l = list("x"); switch (l.get(0)) { case RED -> System.out.println("r"); default -> System.out.println("d"); } });
        attempt("list's size of a String", () -> { List<List<String>> l = list("x"); System.out.println(l.get(0).size()); });
        attempt("list's size of a map", () -> { List<List<String>> l = list(Map.of("a", 1)); System.out.println(l.get(0).size()); });
        attempt("list's loop of a String", () -> { List<List<String>> l = list("x"); for (String s : l.get(0)) System.out.println(s); });
        attempt("map's get of a String", () -> { List<Map<String, String>> l = list("x"); System.out.println(l.get(0).get("a")); });
        attempt("builder's append of a String", () -> { List<StringBuilder> l = list("x"); System.out.println(l.get(0).append("a")); });
        attempt("builder's length of an Integer", () -> { List<StringBuilder> l = list(1); System.out.println(l.get(0).length()); });
        attempt("lambda's call of a String", () -> { List<Function<String, String>> l = list("x"); System.out.println(l.get(0).apply("a")); });
        attempt("compareTo of an Integer as a String", () -> { List<String> l = list(1); System.out.println(l.get(0).compareTo("a")); });
        attempt("intValue of a String", () -> { List<Integer> l = list("x"); System.out.println(l.get(0).intValue()); });
        attempt("doubleValue of a String", () -> { List<Number> l = list("x"); System.out.println(l.get(0).doubleValue()); });
        attempt("throw of a String", () -> { List<RuntimeException> l = list("x"); throw l.get(0); });
        attempt("lock on a String", () -> { List<Node> l = list("x"); synchronized (l.get(0)) { System.out.println("in"); } });
    }
}
