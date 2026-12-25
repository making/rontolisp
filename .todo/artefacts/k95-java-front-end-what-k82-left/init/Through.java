public class Through {
    static StringBuilder log = new StringBuilder();
    static int say(String s, int v) { log.append(s).append(' '); return v; }
    static int k = 5;
    static int[] arr = {1, 2};
    static String text = "t";
    static final int C = 3;
    static long wide = 1;
    int inst = 1;
    final int c = 7;
    final String word = "w" + 1;
    final boolean on = true;
    final long big = 1L << 40;
    static Through make(String s) { say(s, 0); return null; }
    static Through made(String s) { say(s, 0); return new Through(); }
    static int st(int a) { return a; }
    static int none() { return 1; }
    interface Named { int N = say("Named", 4); static int of() { return 1; } default void m() { } }
    static class Impl implements Named { static int z = say("Impl", 6); int q; }
    static Impl impl() { say("impl", 0); return null; }
    static void done(String what, Object answer) { System.out.println(what + " = " + answer + ": " + log); log.setLength(0); }
    static void attempt(String what, java.util.function.Supplier<Object> body) {
        Object answer;
        try { answer = body.get(); } catch (RuntimeException e) { answer = e.getClass().getSimpleName() + " " + e.getMessage(); }
        done(what, answer);
    }
    public static void main(String[] args) {
        int r = make("on").k; done("read", r);
        make("on").k = say("rhs", 1); done("assign", k);
        r = make("on").k = say("rhs", 2); done("assigned", r);
        make("on").k += say("rhs", 1); done("compound", k);
        r = make("on").k += say("rhs", 1); done("compounded", r);
        make("on").k++; done("after", k);
        r = make("on").k++ + ++make("two").k; done("both", r);
        done("constant", make("on").C);
        done("call", make("on").st(say("arg", 1)));
        done("bare", make("on").none());
        make("on").arr[say("index", 1)] = say("rhs", 2); done("element", arr[1]);
        done("element read", make("on").arr[say("index", 0)]);
        make("on").text += say("rhs", 1); done("text", text);
        make("on").wide <<= say("rhs", 1); done("wide", wide);
        done("cast", ((Through) null).k);
        done("field of a field", made("on").inst + made("two").c);
        done("interface", impl().z + 1);
        done("interface constant", impl().N + 1);
        Through none = null;
        attempt("constant of null", () -> none.c);
        attempt("text of null", () -> none.word + "!");
        attempt("field of null", () -> none.inst);
        attempt("constant of made", () -> made("on").c + made("two").word);
        attempt("constant of nothing", () -> make("on").c);
        attempt("constant dropped", () -> { int x = make("on").c; return "no"; });
        attempt("condition", () -> none.on ? "yes" : "no");
        attempt("in a string", () -> "a" + none.c + "b");
        attempt("wide of null", () -> none.big + 1);
        attempt("argument", () -> st(none.c));
        attempt("compared", () -> none.c == 7);
        attempt("switched", () -> { switch (none.c) { case 7: return "seven"; default: return "other"; } });
    }
}
