import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.IntUnaryOperator;

// A lambda of another count behind an unchecked cast: where the error comes, in what order with
// what the program does around the call, and what it says.
public class CountPlaces {

    interface Op { String run(String a); }

    record Shout(String by) implements Op { public String run(String a) { return a + by; } }

    interface Act { void act(String a); }

    static final class Say implements Act { public void act(String a) { System.out.println("say " + a); } }

    interface Nothing { void nothing(); }

    interface Whole { int whole(int a); }

    interface Yes { boolean yes(Object a); }

    static class Box<T> { T value; Box(T value) { this.value = value; } T get() { return value; } }

    @SuppressWarnings("unchecked")
    static <T> T as(Object value) { return (T) value; }

    @SuppressWarnings("unchecked")
    static <T> List<T> list(Object... values) { return (List<T>) new ArrayList<>(Arrays.asList(values)); }

    static String arg(String s) { System.out.println("  arg " + s); return s; }

    static String say(Throwable e) {
        String m = String.valueOf(e.getMessage());
        // a lambda's class has a number of its own in every run
        m = m.replaceAll("Lambda/0x[0-9a-f]+", "Lambda/0xN").replaceAll("@[0-9a-f]+", "@N");
        return e.getClass().getName() + " | " + m;
    }

    static void attempt(String what, Runnable r) {
        System.out.println(what);
        try {
            r.run();
            System.out.println("  ok");
        } catch (ClassCastException e) {
            System.out.println("  CCE " + say(e));
        } catch (RuntimeException e) {
            System.out.println("  RTE " + say(e));
        }
    }

    static void take(Function<String, String> f) { System.out.println("  took"); System.out.println(f.apply(arg("x"))); }

    static Function<String, String> give(List<Function<String, String>> l) { System.out.println("  giving"); return l.get(0); }

    static <F extends Function<String, String>> String bounded(F f) { System.out.println("  bounded"); return f.apply(arg("x")); }

    public static void main(String[] args) {
        Supplier<String> none = () -> "s";
        Function<String, String> one = a -> a + "!";
        BiFunction<String, String, String> two = (a, b) -> a + b;
        Runnable run = () -> System.out.println("  ran");
        Consumer<String> eat = a -> System.out.println("  eaten " + a);

        attempt("element, called at once", () -> { List<Function<String, String>> l = list(none); System.out.println(l.get(0).apply(arg("x"))); });
        attempt("element, in a variable", () -> { List<Function<String, String>> l = list(none); Function<String, String> f = l.get(0); System.out.println("  held"); System.out.println(f.apply(arg("x"))); });
        attempt("element, never called", () -> { List<Function<String, String>> l = list(none); Function<String, String> f = l.get(0); System.out.println("  held " + (f != null)); });
        attempt("element, as an Object", () -> { List<Function<String, String>> l = list(none); Object f = l.get(0); System.out.println("  held " + (f != null)); });
        attempt("element, an argument", () -> { List<Function<String, String>> l = list(none); take(l.get(0)); });
        attempt("element, a result", () -> { List<Function<String, String>> l = list(none); give(l).apply(arg("x")); });
        attempt("element, a loop's", () -> { List<Function<String, String>> l = list(none); for (Function<String, String> f : l) { System.out.println("  turn"); System.out.println(f.apply(arg("x"))); } });
        attempt("element, forEach", () -> { List<Function<String, String>> l = list(none); l.forEach(f -> { System.out.println("  turn"); System.out.println(f.apply(arg("x"))); }); });
        attempt("field of a generic class", () -> { Box<Function<String, String>> b = new Box<>(as(none)); System.out.println(b.value.apply(arg("x"))); });
        attempt("getter of a generic class", () -> { Box<Function<String, String>> b = new Box<>(as(none)); System.out.println(b.get().apply(arg("x"))); });
        attempt("generic method's answer", () -> { Function<String, String> f = as(none); System.out.println("  held"); System.out.println(f.apply(arg("x"))); });
        attempt("a bound", () -> System.out.println(bounded(CountPlaces.<Function<String, String>>as(none))));
        attempt("two for one", () -> { Function<String, String> f = as(two); System.out.println(f.apply(arg("x"))); });
        attempt("one for none", () -> { Supplier<String> f = as(one); System.out.println(f.get()); });
        attempt("one for two", () -> { BiFunction<String, String, String> f = as(one); System.out.println(f.apply(arg("x"), arg("y"))); });
        attempt("none for two", () -> { BiFunction<String, String, String> f = as(none); System.out.println(f.apply(arg("x"), arg("y"))); });
        attempt("no value: none for one", () -> { Consumer<String> f = as(run); f.accept(arg("x")); });
        attempt("no value: one for none", () -> { Runnable f = as(eat); f.run(); });
        attempt("no value: own interface", () -> { Nothing f = as(eat); f.nothing(); });
        attempt("an int", () -> { Whole f = as(none); System.out.println(f.whole(1)); });
        attempt("an int, of the library", () -> { IntUnaryOperator f = as(none); System.out.println(f.applyAsInt(1)); });
        attempt("a boolean", () -> { Yes f = as(none); System.out.println(f.yes(arg("x"))); });
        attempt("a boolean, of the library", () -> { Predicate<String> f = as(none); System.out.println(f.test(arg("x"))); });
        attempt("an interface a class implements", () -> { List<Op> l = list(none, new Shout("?")); System.out.println(l.get(1).run(arg("x"))); System.out.println(l.get(0).run(arg("x"))); });
        attempt("an interface a class implements, no value", () -> { List<Act> l = list(run, new Say()); l.get(1).act(arg("x")); l.get(0).act(arg("x")); });
        attempt("a method reference, unbound", () -> { Supplier<Integer> f = as((Function<String, Integer>) String::length); System.out.println(f.get()); });
        attempt("a method reference, bound", () -> { Function<String, Integer> f = as((Supplier<Integer>) "abc"::length); System.out.println(f.apply(arg("x"))); });
        attempt("a method reference, static", () -> { Function<String, String> f = as((BiFunction<Integer, Integer, Integer>) Math::max); System.out.println(f.apply(arg("x"))); });
        attempt("a method reference, a constructor", () -> { Function<String, Object> f = as((Supplier<Object>) ArrayList::new); System.out.println(f.apply(arg("x"))); });
        attempt("a default method", () -> { Function<String, String> f = as(none); Function<String, String> g = f.andThen(x -> x + "."); System.out.println("  composed"); System.out.println(g.apply(arg("x"))); });
        attempt("handed to a list", () -> { List<String> l = new ArrayList<>(List.of("b", "a")); l.forEach(CountPlaces.<Consumer<String>>as(run)); });
        attempt("handed to a map", () -> { Map<String, String> m = new HashMap<>(); System.out.println(m.computeIfAbsent(arg("k"), as(none))); });
        attempt("handed to an Optional", () -> System.out.println(Optional.of("v").map(CountPlaces.<Function<String, String>>as(none)).get()));
        attempt("handed to a stream", () -> System.out.println(List.of("v").stream().map(CountPlaces.<Function<String, String>>as(two)).toList()));
        attempt("a Callable", () -> { Callable<String> f = as(one); try { System.out.println(f.call()); } catch (RuntimeException e) { throw e; } catch (Exception e) { System.out.println("  checked"); } });
        attempt("captures", () -> { String held = args.length + "h"; Supplier<String> s = () -> held; Function<String, String> f = as(s); System.out.println(f.apply(arg("x"))); });
    }
}
