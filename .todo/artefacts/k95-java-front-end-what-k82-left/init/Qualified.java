public class Qualified {
    static StringBuilder log = new StringBuilder();
    static int say(String s, int v) { log.append(s).append(' '); return v; }
    static void done(String what) { System.out.println(what + ": " + log); log.setLength(0); }
    class In1 { static { say("In1", 0); } In1(int x) { say("In1()", 0); } }
    class In2 { static { say("In2", 0); } In2(int x) { say("In2()", 0); } }
    class In3 { static { say("In3", 0); } In3(int x) { say("In3()", 0); } }
    static Qualified outer() { say("outer", 0); return new Qualified(); }
    static Qualified none() { say("none", 0); return null; }
    static abstract class Base { static { say("Base", 0); } Base(int x) { say("Base()", 0); } abstract int m(); }
    static class Boom { static { say("Boom", 0); if (log.length() > 0) throw new IllegalStateException(); } Boom(int x) { } }
    static class Fine { static { say("Fine", 0); } Fine(int x) { say("Fine()", 0); } }
    static class Never { static { say("Never", 0); } Never(int x) { say("Never()", 0); } }
    static int bad(String s) { say(s, 0); throw new ArithmeticException(s); }
    static class Ex extends RuntimeException { static { say("Ex", 0); } Ex(String m, int n) { super(m); say("Ex()", 0); } }
    static class Many { static { say("Many", 0); } Many(int... all) { say("Many()", 0); } }
    static class Self { static int n = say("Self", 1); Self(int x) { say("Self()", 0); } static Self of() { return new Self(say("arg", 1)); } }
    static class State { static int turn = Qualified.shared++; State(int seen) { say("turn=" + turn + " seen=" + seen, 0); } }
    static class Text { static { say("Text", 0); } final String s; Text(String s) { this.s = s; } public String toString() { return s; } }
    static class Over { static { say("Over", 0); } Over(int a, int b) { say("Over()", 0); } }
    static int shared = 10;
    public static void main(String[] args) {
        outer().new In1(say("arg", 1)); done("qualified");
        try { none().new In2(say("arg", 1)); } catch (NullPointerException e) { say("NPE", 0); } done("of nothing");
        outer().new In3(3); done("a constant argument");
        Base b = new Base(say("arg", 1)) { static { say("Anonymous", 0); } int m() { return 1; } }; done("anonymous");
        try { new Boom(say("arg", 1)); } catch (ExceptionInInitializerError e) { say("Error", 0); } done("failing");
        try { new Boom(say("arg", 1)); } catch (NoClassDefFoundError e) { say("NoClass", 0); } done("failed");
        try { new Fine(bad("bad")); } catch (ArithmeticException e) { say("caught", 0); } done("an argument that throws");
        try { throw new Ex("m" + say("arg", 1), say("two", 2)); } catch (Ex e) { say(e.getMessage(), 0); } done("thrown");
        new Many(say("one", 1), say("two", 2)); done("varargs");
        Self.of(); done("in its own method");
        new State(shared); done("state");
        done("text " + new Text("a" + say("arg", 1)));
        java.util.function.Supplier<Over> later = () -> new Over(say("one", 1), say("two", 2)); done("lambda"); later.get(); done("lambda called");
        int[] at = {0}; at[say("index", 0)] = new Text("" + say("arg", 1)).s.length(); done("initialized already");
        Object o = args.length > 5 ? new Never(say("arg", 1)) : null; done("not reached");
    }
}
