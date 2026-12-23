import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.concurrent.locks.*;
import java.util.function.*;
import java.util.stream.*;

public class Idm2 {
    sealed interface Result<T, E extends Exception> { record Ok<T, E extends Exception>(T value) implements Result<T, E> {} record Err<T, E extends Exception>(E error) implements Result<T, E> {}
        default <U> Result<U, E> map(Function<? super T, ? extends U> f) { return switch (this) { case Ok<T, E>(var v) -> new Ok<>(f.apply(v)); case Err<T, E>(var e) -> new Err<>(e); }; }
        default <U> Result<U, E> flatMap(Function<? super T, Result<U, E>> f) { return switch (this) { case Ok<T, E> ok -> f.apply(ok.value()); case Err<T, E> err -> new Err<>(err.error()); }; }
        default T orElse(T other) { return this instanceof Ok<T, E> ok ? ok.value() : other; } }
    @FunctionalInterface interface Thrower<T, X extends Exception> { T get() throws X; static <T, X extends Exception> Supplier<T> quiet(Thrower<T, X> t) { return () -> { try { return t.get(); } catch (Exception e) { throw new RuntimeException(e.getClass().getSimpleName() + ":" + e.getMessage(), e); } }; } }
    static abstract class Builder<T extends Builder<T>> { protected final StringBuilder sb = new StringBuilder(); abstract T self(); T add(Object o) { sb.append(o).append(','); return self(); } String build() { return sb.toString(); } }
    static class HtmlBuilder extends Builder<HtmlBuilder> { HtmlBuilder self() { return this; } HtmlBuilder tag(String t) { sb.append('<').append(t).append('>'); return this; } }
    interface A { default String hi() { return "A"; } } interface B { default String hi() { return "B"; } } static class AB implements A, B { public String hi() { return A.super.hi() + B.super.hi(); } }
    static abstract class Animal { protected String name; private static int made; { made++; } Animal(String n) { name = n; init(); } void init() { } abstract String sound(); public String toString() { return getClass().getSimpleName() + "(" + name + ")" + sound() + made; } }
    static class Dog extends Animal { int legs = 4; Dog(String n) { super(n); } @Override void init() { legs = 3; } String sound() { return "woof" + legs; } }
    static <T extends Comparable<? super T>> void quick(T[] a, int lo, int hi) { if (lo >= hi) return; T p = a[(lo + hi) >>> 1]; int i = lo, j = hi; while (i <= j) { while (a[i].compareTo(p) < 0) i++; while (a[j].compareTo(p) > 0) j--; if (i <= j) { T t = a[i]; a[i++] = a[j]; a[j--] = t; } } quick(a, lo, j); quick(a, i, hi); }
    @SafeVarargs static <T> Set<T> union(Set<? extends T>... sets) { Set<T> out = new TreeSet<>(); for (Set<? extends T> s : sets) out.addAll(s); return out; }
    static void swapAny(List<?> l) { swap(l); } private static <T> void swap(List<T> l) { T t = l.get(0); l.set(0, l.get(1)); l.set(1, t); }
    static class Trie { final Map<Character, Trie> next = new TreeMap<>(); boolean end; void add(String w) { Trie t = this; for (char c : w.toCharArray()) t = t.next.computeIfAbsent(c, k -> new Trie()); t.end = true; } List<String> words(String pre) { List<String> out = new ArrayList<>(); if (end) out.add(pre); next.forEach((c, t) -> out.addAll(t.words(pre + c))); return out; } }
    static class Bus { private final Map<Class<?>, List<Consumer<Object>>> on = new LinkedHashMap<>(); <E> void on(Class<E> type, Consumer<? super E> c) { on.computeIfAbsent(type, k -> new ArrayList<>()).add(o -> c.accept(type.cast(o))); } void fire(Object e) { on.forEach((t, cs) -> { if (t.isInstance(e)) cs.forEach(c -> c.accept(e)); }); } }
    static class Parser { final String s; int at; Parser(String s) { this.s = s.replace(" ", ""); } double expr() { double v = term(); while (at < s.length()) { char c = s.charAt(at); if (c == '+') { at++; v += term(); } else if (c == '-') { at++; v -= term(); } else break; } return v; } double term() { double v = factor(); while (at < s.length()) { char c = s.charAt(at); if (c == '*') { at++; v *= factor(); } else if (c == '/') { at++; v /= factor(); } else break; } return v; } double factor() { if (s.charAt(at) == '(') { at++; double v = expr(); at++; return v; } if (s.charAt(at) == '-') { at++; return -factor(); } int from = at; while (at < s.length() && (Character.isDigit(s.charAt(at)) || s.charAt(at) == '.')) at++; return Double.parseDouble(s.substring(from, at)); } }
    static class Fib extends RecursiveTask<Long> { final int n; Fib(int n) { this.n = n; } protected Long compute() { if (n < 2) return (long) n; Fib f = new Fib(n - 1); f.fork(); return new Fib(n - 2).compute() + f.join(); } }
    static String json(Object o) { return switch (o) { case null -> "null"; case String s -> '"' + s.replace("\"", "\\\"") + '"'; case Number n -> n.toString(); case Boolean b -> b.toString(); case Map<?, ?> m -> m.entrySet().stream().map(e -> json(e.getKey().toString()) + ":" + json(e.getValue())).collect(Collectors.joining(",", "{", "}")); case Collection<?> c -> c.stream().map(Idm2::json).collect(Collectors.joining(",", "[", "]")); case Object[] a -> json(Arrays.asList(a)); default -> json(o.toString()); }; }
    static final Map<Integer, Long> MEMO = new HashMap<>(); static long fib(int n) { if (n < 2) return n; Long known = MEMO.get(n); if (known != null) return known; long v = fib(n - 1) + fib(n - 2); MEMO.put(n, v); return v; }
    static class MyException extends Exception { final int code; MyException(String m, int code, Throwable cause) { super(m, cause); this.code = code; } }
    static int fin() { int x = 1; try { x = 2; return x; } finally { x = 3; } }
    static void p(Object o) { System.out.print(o + ";"); }

    public static void main(String[] args) throws Exception {
        A
        System.out.println();
    }
}
