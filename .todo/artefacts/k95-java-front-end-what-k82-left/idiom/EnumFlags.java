import java.lang.reflect.Modifier;
import java.util.function.*;

public class EnumFlags {
    interface Op { double apply(double a, double b); default String twice() { return apply(2, 2) + ""; } }
    enum Basic implements Op {
        PLUS("+") { @Override public double apply(double a, double b) { return a + b; } },
        MINUS("-") { @Override public double apply(double a, double b) { return a - b; } };
        private final String sign;
        Basic(String sign) { this.sign = sign; }
        @Override public String toString() { return sign; }
    }
    enum Mixed implements Op {
        ZERO { @Override public double apply(double a, double b) { return 0; } }, ONE;
        @Override public double apply(double a, double b) { return 1; }
    }
    enum Declared { A { int f() { return 1; } }; abstract int f(); }
    enum Whole implements Supplier<String> { X { public String get() { return "x" + name(); } }, Y { public String get() { return "y" + ordinal(); } } }
    enum Plain { P, Q { } }
    static <E extends Enum<E> & Op> void all(Class<E> type) { for (E e : type.getEnumConstants()) System.out.println(e + " " + e.apply(5, 3) + " " + e.twice() + " " + e.name()); }

    public static void main(String[] args) {
        for (Class<?> c : new Class<?>[] { Basic.class, Mixed.class, Declared.class, Whole.class, Plain.class }) System.out.println(c.getSimpleName() + " " + Modifier.toString(c.getModifiers()) + " " + c.isEnum());
        for (Object o : new Object[] { Basic.PLUS, Mixed.ZERO, Mixed.ONE, Declared.A, Whole.X, Plain.Q }) System.out.println(o.getClass().getName() + " " + Modifier.toString(o.getClass().getModifiers()) + " " + o.getClass().isEnum() + " " + ((Enum<?>) o).getDeclaringClass().getName());
        all(Basic.class);
        all(Mixed.class);
        for (Whole w : Whole.values()) System.out.println(w.get());
        Op op = Basic.valueOf("MINUS");
        System.out.println(op.apply(1, 2) + " " + op + " " + switch ((Basic) op) { case PLUS -> "p"; case MINUS -> "m"; });
        Supplier<String> s = Whole.Y;
        System.out.println(s.get() + s);
        System.out.println(java.util.Arrays.toString(Basic.values()) + new java.util.EnumMap<Basic, Integer>(java.util.Map.of(Basic.MINUS, 1)));
    }
}
