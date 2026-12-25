public class Constant {
    static StringBuilder log = new StringBuilder();
    static int say(String s, int v) { log.append(s).append(' '); return v; }
    static int five() { return 5; }
    static abstract class Up {
        final String seen;
        Up() { seen = look(); }
        abstract String look();
    }
    static class Low extends Up {
        final int c = 54;
        final long l = 7L * 6;
        final String s = "te" + "xt";
        final char ch = 'q';
        final boolean b = true;
        final double d = 1.5;
        final byte by = 3;
        final Integer boxed = 9;
        final int computed = five();
        final int later;
        final int fromOther = c + 1;
        int plain = 8;
        static final int ST = 12;
        final int[] array = {1};
        { later = 4; }
        String look() {
            Low that = this;
            return c + " " + this.c + " " + that.c + " " + ((Low) this).c + " " + Low.this.c + " | " + l + " " + s + " " + this.s + " " + ch + b + d + by + " " + boxed + computed + later + " " + fromOther + " " + this.fromOther + plain + ST + (array == null) + " " + inner();
        }
        String inner() { return new Object() { public String toString() { return c + s + Low.this.c + fromOther; } }.toString() + ((java.util.function.Supplier<String>) () -> c + "" + this.c + s).get(); }
    }
    static class Lower extends Low {
        String look() { return super.look() + " / " + c + super.c + s + super.s + fromOther + super.fromOther; }
    }
    static class Init {
        static { say("Init", 0); }
        static int f = 1;
        final int v;
        Init(int a, int b) { v = a + b; }
        Init() { this(say("this-arg", 1), 2); }
        static int m(int x) { return x; }
        static Init of(Object... all) { return new Init(all.length, 0); }
    }
    static class Init2 extends Init { static { say("Init2", 0); } static int g = 2; Init2(int a) { super(say("super-arg", a), 3); } class In { static { say("In", 0); } In(int x) { } } }
    static class Init3 { static { say("Init3", 0); } static int g = 2; static int[] h = {1, 2}; static int count; }
    static class Init4 { static { say("Init4", 0); } static int g = 2; }
    static class Init5 { static { say("Init5", 0); } static int g = 2; static int m(int a) { return a; } }
    static class Init6 { static { say("Init6", 0); } static int g = 2; static Init6 self() { return null; } static int k; int inst; }
    static class Init7 { static { say("Init7", 0); } static int g = 2; }
    static class Init8 { static { say("Init8", 0); } Init8(int x) { } }
    static class Init9 { static { say("Init9", 0); } Init9(int x) { } }
    static class Init10 { static { say("Init10", 0); if (true) throw new IllegalStateException("no"); } Init10(int x) { } }
    enum En { A(say("A-arg", 1)), B(say("B-arg", 2)); static { say("En", 0); } En(int n) { } static int st(int x) { return x; } }
    record Re(int a) { static { say("Re", 0); } }
    public static void main(String[] args) {
        System.out.println(new Low().seen);
        System.out.println(new Lower().seen);
        System.out.println(new Low().look());
        new Init2(say("arg", 1)); done("new");
        Init3.g = say("rhs", 3); done("assign");
        Init4.g += say("rhs", 3); done("compound");
        Init5.m(say("arg", 3)); done("static call");
        Init6.self().k = say("rhs", 3); done("through a null");
        int[] a = {0, 0}; a[say("index", 1)] = Init7.g + say("right", 1); done("operand");
        java.util.function.IntFunction<Init8> make = Init8::new; done("reference"); make.apply(say("arg", 1)); done("applied");
        Object o = say("cond", 1) == 1 ? new Init9(say("arg", 2)) : null; done("conditional");
        try { new Init10(say("arg", 1)); } catch (Throwable t) { say(t.getClass().getSimpleName(), 0); } done("failing");
        En.st(say("arg", 1)); done("enum");
        new Re(say("arg", 1)); done("record");
        Init2 two = new Init2(1); done("again"); two.new In(say("arg", 1)); done("inner");
        new Object() { int z = say("body", 1); }; done("anonymous");
        class Loc { static { say("Loc", 0); } Loc(int x) { } } new Loc(say("arg", 1)); done("local");
        Init.of(say("arg", 1), say("arg", 2)); done("varargs");
        new Init(new Init(say("i", 1), 1).v, say("j", 1)); done("nested");
        Init4.g = Init3.h[say("at", 1)] = say("rhs", 1); done("chain");
        Init3.count++; done("count");
    }
    static void done(String what) { System.out.println(what + ": " + log); log.setLength(0); }
}
