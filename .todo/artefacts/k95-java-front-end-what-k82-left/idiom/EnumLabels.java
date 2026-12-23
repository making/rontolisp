import java.util.function.*;

/** The qualified name of an enum's constant as a label of a switch over a type above the enum. */
public class EnumLabels {
    sealed interface I permits E, F, R { }
    enum E implements I { A, B; static { System.out.println("E is initialized"); } }
    enum F implements I { A { }, C }
    record R(int x) implements I { }
    enum Never implements Runnable { N; static { System.out.println("Never is initialized"); } public void run() { } }
    static String of(I i) {
        return switch (i) {
            case E.A -> "E.A";
            case R(int x) when x > 5 -> "big";
            case F.A, F.C -> "an F";
            case E.B -> "E.B";
            case R r -> "R" + r.x();
        };
    }
    static String nulls(I i) {
        return switch (i) {
            case E.A -> "a";
            case null -> "null";
            case E e -> "other E " + e;
            default -> "default";
        };
    }
    static void statement(I i) {
        switch (i) {
            case E.A:
            case F.C:
                System.out.print("A or C ");
            case E.B:
                System.out.print("falls ");
                break;
            default:
                System.out.print("rest ");
        }
    }
    static String object(Object o) {
        return switch (o) {
            case E.B -> "E.B of Object";
            case String s when s.isEmpty() -> "empty";
            case Never.N -> "never";
            case String s -> s;
            default -> o.getClass().getSimpleName();
        };
    }
    static String own(E e) {
        return switch (e) { case E.A -> "own A"; case B -> "own B"; };
    }
    public static void main(String[] args) {
        System.out.println(of(new R(1)) + of(new R(9)));
        System.out.println(object("x") + object(""));
        try { of(null); } catch (NullPointerException e) { System.out.println("null refused"); }
        System.out.println(nulls(null));
        System.out.println(of(F.A) + of(F.C));
        System.out.println(of(E.A) + of(E.B));
        System.out.println(nulls(E.A) + nulls(E.B) + nulls(F.A) + nulls(null));
        for (I i : new I[] { E.A, E.B, F.A, F.C, new R(2) }) statement(i);
        System.out.println();
        System.out.println(object(E.B) + object(E.A) + object("s") + object(1.5) + own(E.A) + own(E.B));
        Runnable never = args.length > 5 ? Never.N : () -> { };
        System.out.println(object(never).isEmpty());
    }
}
