import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.Supplier;

public class WrongCount {

    interface Three { Object run(Object a, Object b, Object c); }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static <T> T polluted(Object value) {
        List raw = new ArrayList();
        raw.add(value);
        return ((List<T>) raw).get(0);
    }

    static void attempt(String what, Supplier<Object> r) {
        try {
            System.out.println(what + " ok " + r.get());
        } catch (RuntimeException e) {
            System.out.println(what + " | " + e.getClass().getName() + " | " + e.getMessage() + " | " + e);
        } finally {
            System.out.println("-");
        }
    }

    static Object one(Object v) { Function<Object, Object> f = polluted(v); return f.apply("a"); }

    static Object none(Object v) { Supplier<Object> f = polluted(v); return f.get(); }

    static Object two(Object v) { BiFunction<Object, Object, Object> f = polluted(v); return f.apply("a", "b"); }

    static Object three(Object v) { Three f = polluted(v); return f.run("a", "b", "c"); }

    public static void main(String[] args) {
        Supplier<Object> s0 = () -> "s";
        Function<Object, Object> f1 = a -> a + "!";
        BiFunction<Object, Object, Object> f2 = (a, b) -> "" + a + b;
        Three f3 = (a, b, c) -> "" + a + b + c;
        Comparator<String> natural = Comparator.naturalOrder();
        Function<String, String> identity = Function.identity();
        BinaryOperator<Integer> max = BinaryOperator.maxBy(Comparator.naturalOrder());
        Object[] values = { s0, f1, f2, f3, natural, identity, max, (Function<String, Integer>) String::length,
                Map.Entry.<String, String>comparingByKey(), (BinaryOperator<Integer>) Math::max };
        for (int i = 0; i < values.length; i++) {
            Object v = values[i];
            int n = i;
            attempt(n + " as none", () -> none(v));
            if (n != 5 && n != 7) attempt(n + " as one", () -> one(v));
            if (n != 4 && n != 6 && n != 8 && n != 9) attempt(n + " as two", () -> two(v));
            attempt(n + " as three", () -> three(v));
        }
        String deep = "x";
        try {
            one(s0);
        } catch (Throwable t) {
            deep = t.toString();
        }
        System.out.println(deep);
        System.out.println(args.length > 0 ? "" : one(f2));
    }
}
