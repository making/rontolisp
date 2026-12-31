public class Any {
    static StringBuilder log = new StringBuilder();
    record P(int a, String b) {
        public int a() { log.append("a"); return a; }
        public String b() { log.append("b"); return b; }
    }
    static void show(Object r) { System.out.println(r + " | " + log); log.setLength(0); }
    public static void main(String[] args) {
        Object o = new P(1, "x");
        show(o instanceof P(_, var y) ? y : "no");
        show(o instanceof P(int x, _) ? x : "no");
        show(o instanceof P(_, _) ? "yes" : "no");
        show(o instanceof P(int _, String _) ? "yes" : "no");
        show(o instanceof P(var _, var _) ? "yes" : "no");
        show(switch (o) { case P(_, var y) -> y; default -> "no"; });
        show(switch (o) { case P(int x, _) -> x; default -> "no"; });
        show(switch (o) { case P(_, _) -> "yes"; default -> "no"; });
        show(switch (o) { case P(int x, String y) when x > 3 -> x; case P(int x, String y) -> y; default -> "no"; });
        show(switch (o) { case P(int x, String y) when x > 3 -> x; case P(var x, var y) -> y; default -> "no"; });
        show(switch (o) { case P(int x, var y) when x > 3 -> x; case P(int x, _) -> x; default -> "no"; });
        show(switch (o) { case P(int x, String y) when x > 3 -> x; case P(int x, String y) when x > 2 -> x; case P(int x, String y) -> y; default -> "no"; });
    }
}
