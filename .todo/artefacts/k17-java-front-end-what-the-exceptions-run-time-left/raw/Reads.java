import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

// Where a value a type variable types is checked: each context reads an element of another class.
public class Reads {
    static class Box<T> {
        T value; T[] items;
        Box(T value, T[] items) { this.value = value; this.items = items; }
        T get() { return value; }
        boolean same(T other) { return value == other; }
        String text() { return "" + value; }
        Object asObject() { return value; }
    }
    static class Node<T, N extends Node<T, N>> { N next; T value; }
    static class Leaf extends Node<String, Leaf> { }
    record Pair<A, B>(A first, B second) { }
    static class Strings extends ArrayList<String> { }
    interface Shape { int area(); }
    record Square(int side) implements Shape { public int area() { return side * side; } }
    record Named(String name) { }
    enum Color { RED, GREEN }

    @SuppressWarnings("unchecked")
    static <T> List<T> list(Object... values) { return (List<T>) new ArrayList<>(Arrays.asList(values)); }
    @SuppressWarnings("unchecked")
    static <T> T as(Object value) { return (T) value; }
    @SuppressWarnings("unchecked")
    static <N extends Number> N number(Object value) { return (N) value; }
    @SuppressWarnings("unchecked")
    static <T> Box<T> box(Object value) { return new Box<>((T) value, (T[]) new Object[] { value }); }

    static void take(Object o) { System.out.print(" taken"); }
    static void takeString(String o) { System.out.print(" taken"); }
    static void takeChars(CharSequence o) { System.out.print(" taken"); }
    static <U> void takeAny(U o) { System.out.print(" taken"); }
    static <U extends Comparable<U>> void takeBound(U o) { System.out.print(" taken"); }
    static void takeAll(Object... o) { System.out.print(" taken"); }
    static void takeStrings(String... o) { System.out.print(" taken"); }
    static void over(Object o) { System.out.print(" object"); }
    static void over(String o) { System.out.print(" string"); }
    static Object giveObject(List<String> l) { return l.get(0); }
    static String giveString(List<String> l) { return l.get(0); }
    static CharSequence giveChars(List<String> l) { return l.get(0); }
    static <U extends CharSequence> void bound(List<U> l) { U u = l.get(0); System.out.print(" read"); }
    static <U> void unbound(List<U> l) { U u = l.get(0); System.out.print(" read" + u); }
    static <U extends CharSequence> Object boundObject(List<U> l) { return l.get(0); }

    interface Case { void run() throws Exception; }
    static int asked = -1, next = 0;
    static void attempt(String what, Case r) {
        int n = next++;
        if (asked >= 0 && asked != n) return;
        System.out.print(n + " " + what + ":");
        try {
            r.run();
            System.out.println(" ok");
        } catch (ClassCastException e) {
            System.out.println(" CCE");
        } catch (Throwable e) {
            System.out.println(" " + e.getClass().getName());
        }
    }

    public static void main(String[] args) {
        if (args.length > 0) asked = Integer.parseInt(args[0]);
        attempt("dropped", () -> { List<String> l = list(1); l.get(0); });
        attempt("as Object", () -> { List<String> l = list(1); Object o = l.get(0); });
        attempt("assigned to an Object", () -> { List<String> l = list(1); Object o; o = l.get(0); });
        attempt("to var", () -> { List<String> l = list(1); var o = l.get(0); });
        attempt("to CharSequence", () -> { List<String> l = list(1); CharSequence o = l.get(0); });
        attempt("to Comparable, which it is", () -> { List<String> l = list(1); Comparable<String> o = l.get(0); });
        attempt("to Number, which it is", () -> { List<Double> l = list(1); Number o = l.get(0); });
        attempt("to Shape from a Square", () -> { List<Square> l = list((Shape) () -> 1); Shape o = l.get(0); });
        attempt("returned as Object", () -> { List<String> l = list(1); giveObject(l); });
        attempt("returned as String", () -> { List<String> l = list(1); giveString(l); });
        attempt("returned as CharSequence", () -> { List<String> l = list(1); giveChars(l); });
        attempt("handed as Object", () -> { List<String> l = list(1); take(l.get(0)); });
        attempt("handed as String", () -> { List<String> l = list(1); takeString(l.get(0)); });
        attempt("handed as a type variable", () -> { List<String> l = list(1); takeAny(l.get(0)); });
        attempt("handed as a bounded type variable", () -> { List<String> l = list(1); takeBound(l.get(0)); });
        attempt("handed as Object...", () -> { List<String> l = list(1); takeAll(l.get(0)); });
        attempt("handed as String...", () -> { List<String> l = list(1); takeStrings(l.get(0)); });
        attempt("handed, overloaded", () -> { List<String> l = list(1); over(l.get(0)); });
        attempt("== null", () -> { List<String> l = list(1); System.out.print(l.get(0) == null); });
        attempt("!= itself", () -> { List<String> l = list(1); System.out.print(l.get(0) != l.get(0)); });
        attempt("== an Object", () -> { List<String> l = list(1); Object o = ""; System.out.print(l.get(0) == o); });
        attempt("instanceof String", () -> { List<String> l = list(1); System.out.print(l.get(0) instanceof String); });
        attempt("instanceof Object", () -> { List<String> l = list(1); System.out.print(l.get(0) instanceof Object); });
        attempt("instanceof with a name", () -> { List<String> l = list(1); if (l.get(0) instanceof CharSequence c) System.out.print(" is"); });
        attempt("cast to Object", () -> { List<String> l = list(1); Object o = (Object) l.get(0); });
        attempt("cast to String", () -> { List<String> l = list(1); Object o = (String) l.get(0); });
        attempt("cast to CharSequence", () -> { List<String> l = list(1); Object o = (CharSequence) l.get(0); });
        attempt("cast to Object and called", () -> { List<String> l = list(1); System.out.print(((Object) l.get(0)).hashCode()); });
        attempt("in parentheses", () -> { List<String> l = list(1); Object o = (l.get(0)); });
        attempt("a conditional as Object", () -> { List<String> l = list(1); Object o = args != null ? l.get(0) : "b"; });
        attempt("a conditional as String", () -> { List<String> l = list(1); String o = args != null ? l.get(0) : "b"; });
        attempt("a conditional joined", () -> { List<String> l = list(1); String o = "" + (args != null ? l.get(0) : "b"); });
        attempt("a conditional, mixed, as Object", () -> { List<String> l = list(1); Object o = args != null ? l.get(0) : 5; });
        attempt("a conditional of two, as Object", () -> { List<Integer> l = list("x"); Object o = args != null ? l.get(0) : Integer.valueOf(3); });
        attempt("a conditional, unboxed, as Object", () -> { List<Integer> l = list("x"); Object o = args != null ? l.get(0) : 3; });
        attempt("a switch as Object", () -> { List<String> l = list(1); Object o = switch (args.length) { default -> l.get(0); }; });
        attempt("a switch as String", () -> { List<String> l = list(1); String o = switch (args.length) { default -> { yield l.get(0); } }; });
        attempt("joined", () -> { List<String> l = list(1); System.out.print("a" + l.get(0)); });
        attempt("joined, an Object's", () -> { List<Object> l = list(1); System.out.print("a" + l.get(0)); });
        attempt("joined to a variable", () -> { List<String> l = list(1); String s = "a"; s += l.get(0); });
        attempt("String.valueOf", () -> { List<String> l = list(1); System.out.print(String.valueOf(l.get(0))); });
        attempt("requireNonNull, dropped", () -> { List<String> l = list(1); Objects.requireNonNull(l.get(0)); });
        attempt("requireNonNull, called", () -> { List<String> l = list(1); Objects.requireNonNull(l.get(0)).length(); });
        attempt("List.of", () -> { List<String> l = list(1); List<String> m = List.of(l.get(0)); });
        attempt("List.of two", () -> { List<String> l = list(1); List<String> m = List.of(l.get(0), "b"); });
        attempt("Arrays.asList", () -> { List<String> l = list(1); List<String> m = Arrays.asList(l.get(0)); });
        attempt("an Object[] of it", () -> { List<String> l = list(1); Object[] m = { l.get(0) }; });
        attempt("a String[] of it", () -> { List<String> l = list(1); String[] m = { l.get(0) }; });
        attempt("stored into an Object[]", () -> { List<String> l = list(1); Object[] m = new Object[1]; m[0] = l.get(0); });
        attempt("synchronized", () -> { List<String> l = list(1); synchronized (l.get(0)) { System.out.print(" in"); } });
        attempt("getClass()", () -> { List<String> l = list(1); System.out.print(l.get(0).getClass().getName()); });
        attempt("hashCode()", () -> { List<String> l = list(1); System.out.print(l.get(0).hashCode()); });
        attempt("toString()", () -> { List<String> l = list(1); System.out.print(l.get(0).toString()); });
        attempt("equals(..)", () -> { List<String> l = list(1); System.out.print(l.get(0).equals(1)); });
        attempt("an argument of equals(..)", () -> { List<String> l = list(1); System.out.print("".equals(l.get(0))); });
        attempt("hashCode() of an interface", () -> { List<Shape> l = list(1); System.out.print(l.get(0).hashCode()); });
        attempt("for String", () -> { List<String> l = list(1); for (String s : l) System.out.print(" in"); });
        attempt("for Object", () -> { List<String> l = list(1); for (Object s : l) System.out.print(" in"); });
        attempt("for var", () -> { List<String> l = list(1); for (var s : l) System.out.print(" in"); });
        attempt("for CharSequence", () -> { List<String> l = list(1); for (CharSequence s : l) System.out.print(" in"); });
        attempt("for Comparable, which it is", () -> { List<String> l = list(1); for (Comparable<String> s : l) System.out.print(" in"); });
        attempt("for int", () -> { List<Integer> l = list("x"); for (int s : l) System.out.print(" in"); });
        attempt("for long of an int", () -> { List<Integer> l = list(5L); for (long s : l) System.out.print(" in"); });
        attempt("for over an Iterable", () -> { Iterable<String> l = list(1); for (String s : l) System.out.print(" in"); });
        attempt("an iterator, dropped", () -> { List<String> l = list(1); Iterator<String> i = l.iterator(); i.next(); });
        attempt("forEach, the parameter unused", () -> { List<String> l = list(1); l.forEach(s -> System.out.print(" in")); });
        attempt("forEach, a parameter of Object", () -> { List<String> l = list(1); Consumer<Object> c = s -> System.out.print(" in"); l.forEach(c); });
        attempt("forEach, println", () -> { List<String> l = list(1); l.forEach(System.out::print); });
        attempt("map, a parameter unused", () -> { List<String> l = list(1); System.out.print(l.stream().map(s -> "m").toList()); });
        attempt("map, String::length", () -> { List<String> l = list(1); System.out.print(l.stream().map(String::length).toList()); });
        attempt("map, Object::toString", () -> { List<String> l = list(1); System.out.print(l.stream().map(Object::toString).toList()); });
        attempt("map, String::valueOf", () -> { List<String> l = list(1); System.out.print(l.stream().map(String::valueOf).toList()); });
        attempt("filter, Objects::nonNull", () -> { List<String> l = list(1); System.out.print(l.stream().filter(Objects::nonNull).toList()); });
        attempt("map, a method reference of its own", () -> { List<String> l = list(1); System.out.print(l.stream().map(Reads::same).toList()); });
        attempt("a lambda's Object", () -> { List<String> l = list(1); Supplier<Object> s = () -> l.get(0); s.get(); });
        attempt("a lambda's String", () -> { List<String> l = list(1); Supplier<String> s = () -> l.get(0); s.get(); });
        attempt("a lambda's String, a block", () -> { List<String> l = list(1); Supplier<String> s = () -> { return l.get(0); }; s.get(); });
        attempt("a lambda's nothing", () -> { List<String> l = list(1); Runnable s = () -> l.get(0); s.run(); });
        attempt("a reference's String", () -> { List<String> l = list(1); Function<Integer, String> s = l::get; s.apply(0); });
        attempt("a reference's Object", () -> { List<String> l = list(1); Function<Integer, Object> s = l::get; s.apply(0); });
        attempt("a reference's int", () -> { List<Integer> l = list("x"); java.util.function.IntUnaryOperator s = l::get; s.applyAsInt(0); });
        attempt("a reference's nothing", () -> { List<String> l = list(1); Consumer<Integer> s = l::get; s.accept(0); });
        attempt("a field", () -> { Box<String> b = box(1); String s = b.value; });
        attempt("a field as Object", () -> { Box<String> b = box(1); Object s = b.value; });
        attempt("a field dropped through a call", () -> { Box<String> b = box(1); b.get(); });
        attempt("a field of the class itself", () -> { Box<String> b = box(1); System.out.print(b.text()); });
        attempt("a field assigned", () -> { Box<String> b = box(1); b.value = "x"; System.out.print(b.value); });
        attempt("a field joined", () -> { Box<String> b = box(1); b.value += "x"; });
        attempt("a field counted", () -> { Box<Integer> b = box("x"); b.value++; });
        attempt("a field added to", () -> { Box<Integer> b = box("x"); b.value += 1; });
        attempt("a field given to its class", () -> { Box<String> b = box(1); System.out.print(b.same(b.value)); });
        attempt("an array read", () -> { Box<String> b = box("x"); String[] s = b.items; });
        attempt("an array as Object[]", () -> { Box<String> b = box("x"); Object[] s = b.items; });
        attempt("an array as Object", () -> { Box<String> b = box("x"); Object s = b.items; });
        attempt("an array's length", () -> { Box<String> b = box("x"); System.out.print(b.items.length); });
        attempt("an array's element", () -> { Box<String> b = box("x"); String s = b.items[0]; });
        attempt("an array's element as Object", () -> { Box<String> b = box("x"); Object s = b.items[0]; });
        attempt("an array walked", () -> { Box<String> b = box("x"); for (Object s : b.items) System.out.print(s); });
        attempt("an array of Object", () -> { Box<Object> b = box("x"); System.out.print(b.items.length); });
        attempt("an array of a wildcard", () -> { Box<?> b = box("x"); System.out.print(b.items.length); });
        attempt("an array of a bounded wildcard", () -> { Box<? extends String> b = box("x"); System.out.print(b.items.length); });
        attempt("a record's component", () -> { Pair<String, Integer> p = as(new Pair<>(1, "x")); String s = p.first(); });
        attempt("a record's component dropped", () -> { Pair<String, Integer> p = as(new Pair<>(1, "x")); p.first(); });
        attempt("a record's components told apart", () -> { Pair<String, Integer> p = as(new Pair<>(1, 2)); if (p instanceof Pair<String, Integer>(String s, Integer i)) System.out.print(" in"); });
        attempt("the same, var", () -> { Pair<String, Integer> p = as(new Pair<>(1, 2)); if (p instanceof Pair<String, Integer>(var s, var i)) System.out.print(" in"); });
        attempt("the same, Object", () -> { Pair<String, Integer> p = as(new Pair<>(1, 2)); if (p instanceof Pair<String, Integer>(Object s, Object i)) System.out.print(" in"); });
        attempt("a generic method's", () -> { String s = as(1); });
        attempt("a generic method's, dropped", () -> { as(1); });
        attempt("a generic method's as Object", () -> { Object s = Reads.<String>as(1); });
        attempt("a generic method's, called", () -> { Reads.<String>as(1).length(); });
        attempt("a generic method's, handed", () -> { takeString(as(1)); });
        attempt("a generic method's, handed as Object", () -> { take(as(1)); });
        attempt("a generic method's, as int", () -> { int s = as("x"); });
        attempt("a generic method's, as int of a Long", () -> { int s = as(5L); });
        attempt("a generic method's, as boolean", () -> { boolean s = as("x"); });
        attempt("a generic method's, as a condition", () -> { if (Reads.<Boolean>as("x")) System.out.print(" in"); });
        attempt("a generic method's of a bound", () -> { Integer s = number(1.5); });
        attempt("a generic method's of a bound, as Number", () -> { Number s = Reads.<Integer>number(1.5); });
        attempt("a generic method's of a bound, as Object", () -> { Object s = Reads.<Integer>number(1.5); });
        attempt("a generic method's of a bound, broken inside", () -> { number("x"); });
        attempt("an entry's key", () -> { Map<String, Integer> m = as(new HashMap<>(Map.of(1, "x"))); for (Map.Entry<String, Integer> e : m.entrySet()) { Object k = e.getKey(); System.out.print(" object"); String s = e.getKey(); } });
        attempt("an entry's value as int", () -> { Map<String, Integer> m = as(new HashMap<>(Map.of(1, "x"))); for (Map.Entry<String, Integer> e : m.entrySet()) { int s = e.getValue(); } });
        attempt("a class of a list", () -> { Strings l = new Strings(); ((List) l).add(1); String s = l.get(0); });
        attempt("a class of a list, dropped", () -> { Strings l = new Strings(); ((List) l).add(1); l.get(0); });
        attempt("an Optional's", () -> { Optional<String> o = as(Optional.of(1)); String s = o.get(); });
        attempt("an Optional's, orElse", () -> { Optional<String> o = as(Optional.of(1)); System.out.print(o.orElse("x") == null); });
        attempt("an Optional's, ifPresent", () -> { Optional<String> o = as(Optional.of(1)); o.ifPresent(s -> System.out.print(" in")); });
        attempt("in a method of a bound", () -> { List<String> l = list(1); bound(l); });
        attempt("in a method of a bound, as Object", () -> { List<String> l = list(1); boundObject(l); });
        attempt("in a method of no bound", () -> { List<String> l = list(1); unbound(l); });
        attempt("a class of its own, its next", () -> { Leaf l = new Leaf(); l.next = as(new Node<String, Leaf>()); });
        attempt("a class of its own, a field", () -> { Leaf l = new Leaf(); ((Node) l).next = new Node<String, Leaf>(); l.next.value = "x"; });
        attempt("an interface", () -> { List<Shape> l = list(new Named("n")); Shape s = l.get(0); });
        attempt("an interface, a lambda of another", () -> { Runnable r = () -> { }; List<Shape> l = list(r); Shape s = l.get(0); });
        attempt("an interface, a lambda of as many", () -> { Supplier<Integer> r = () -> 1; List<Shape> l = list(r); Shape s = l.get(0); });
        attempt("an enum", () -> { List<Color> l = list("RED"); Color s = l.get(0); });
        attempt("an enum switched", () -> { List<Color> l = list("RED"); switch (l.get(0)) { case RED -> System.out.print(" red"); default -> System.out.print(" other"); } });
        attempt("a String switched", () -> { List<String> l = list(1); switch (l.get(0)) { case "x" -> System.out.print(" x"); default -> System.out.print(" other"); } });
        attempt("a pattern switched", () -> { List<String> l = list(1); switch ((Object) l.get(0)) { case String s -> System.out.print(" string"); default -> System.out.print(" other"); } });
        attempt("a pattern switched, a CharSequence", () -> { List<String> l = list(1); switch (l.get(0)) { case CharSequence s -> System.out.print(" chars"); } });
        attempt("null as String", () -> { List<String> l = list((Object) null); String s = l.get(0); });
        attempt("null as int", () -> { List<Integer> l = list((Object) null); int s = l.get(0); });
        attempt("an argument evaluated after", () -> { List<String> l = list(1); l.get(0).concat(say("x")); });
        attempt("an argument evaluated before", () -> { List<String> l = list(1); "a".replace(say("x"), l.get(0)); });
        attempt("a chain", () -> { List<List<String>> l = list(list(1)); Object o = l.get(0).get(0); });
        attempt("a chain, broken first", () -> { List<List<String>> l = list(1); Object o = l.get(0).get(0); });
        attempt("an assignment's value", () -> { List<String> l = list(1); Object o; String s; o = s = l.get(0); });
        attempt("a comparator", () -> { List<String> l = list(2, 1); l.sort((a, b) -> 0); });
        attempt("a comparator, compareTo", () -> { List<String> l = list(2, 1); l.sort(String::compareTo); });
        attempt("no comparator", () -> { List<String> l = list(2, 1); l.sort(null); System.out.print(l); });
        attempt("a predicate, negated", () -> { List<String> l = list(1); Predicate<String> p = s -> true; System.out.print(l.stream().filter(p.negate()).count()); });
        attempt("a predicate, String::isEmpty", () -> { List<String> l = list(1); l.removeIf(String::isEmpty); });
        attempt("identity", () -> { List<String> l = list(1); System.out.print(l.stream().map(UnaryOperator.identity()).toList()); });
        attempt("toArray", () -> { List<String> l = list(1); System.out.print(l.toArray().length); });
        attempt("a stream's", () -> { Stream<String> l = Reads.<String>list(1).stream(); Object o = l.findFirst().get(); });
        attempt("merged", () -> { Map<String, Integer> m = as(new HashMap<>(Map.of("k", "x"))); m.merge("k", 1, Integer::sum); });
        attempt("computed", () -> { Map<String, Integer> m = as(new HashMap<>(Map.of("k", "x"))); m.computeIfPresent("k", (k, v) -> 1); });
        attempt("a double of an int", () -> { List<Integer> l = list(1.5); double d = l.get(0); });
        attempt("an assert", () -> { List<Boolean> l = list("x"); while (l.get(0)) { System.out.print(" in"); break; } });
        attempt("a negation", () -> { List<Boolean> l = list("x"); System.out.print(!l.get(0)); });
        attempt("a thrown", () -> { List<IllegalStateException> l = list("x"); throw l.get(0); });
    }

    static String same(String s) { return "s"; }
    static String say(String s) { System.out.print(" said"); return s; }
}
