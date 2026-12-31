import java.util.*;

public class Acc {
    static StringBuilder log = new StringBuilder();
    sealed interface S permits A, B, C {}
    record A(int x) implements S { public int x() { log.append("x").append(x); if (x < 0) { throw new IllegalStateException("neg " + x); } return x; } }
    record B(String s, S in) implements S { public String s() { log.append("s"); return s; } public S in() { log.append("i"); return in; } }
    record C(List<Integer> l) implements S { public List<Integer> l() { return Collections.unmodifiableList(l); } }
    static String sw(Object o) {
        return switch (o) {
            case A(int x) when x > 3 -> "big " + x;
            case A(int x) -> "a " + x;
            case B(String s, A(var x)) when x == 2 -> "two " + s;
            case B(String s, A(var x)) -> "b " + s + x;
            case B(var s, B(var t, _)) -> "bb " + s + t;
            case B(var s, var in) -> "b? " + s + in;
            case C(var l) -> "c " + l;
            default -> "other";
        };
    }
    static String in(Object o) {
        if (o instanceof A(int x) && x > 3) { return "big " + x; }
        if (o instanceof B(String s, A(int y)) && y > 1) { return s + y; }
        if (o instanceof B(var s, var i)) { return "v " + s + i; }
        return "no";
    }
    static void run(Object o) {
        for (int i = 0; i < 2; i++) {
            log.setLength(0);
            String r;
            try { r = i == 0 ? sw(o) : in(o); }
            catch (Throwable t) { r = t + " cause " + t.getCause(); }
            System.out.println(r + " | " + log);
        }
    }
    public static void main(String[] args) {
        run(new A(1)); run(new A(5)); run(new A(-1)); run(new B("q", new A(2))); run(new B("q", new A(3))); run(new B("q", new B("r", null))); run(new B("q", null)); run(new B(null, new C(List.of(1))));
        run(new C(List.of(1, 2))); run(new C(null)); run("s");
        try { A a = new A(-7); if (a instanceof A(var v)) { System.out.println(v); } } catch (MatchException e) { System.out.println("ME " + e.getMessage() + " " + e.getCause().getMessage()); }
    }
}
