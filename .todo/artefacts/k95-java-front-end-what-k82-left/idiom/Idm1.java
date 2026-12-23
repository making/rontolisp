import java.math.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.*;
import java.util.stream.*;

public class Idm1 {
    sealed interface Shape permits Circle, Rect, Pair {}
    record Circle(double r) implements Shape {}
    record Rect(double w, double h) implements Shape {}
    record Pair<A, B>(A first, B second) implements Shape {
        static <A, B> Pair<A, B> of(A a, B b) { return new Pair<>(a, b); }
        <C> Pair<A, C> second(C c) { return new Pair<>(first, c); }
    }
    enum Op implements IntBinaryOperator {
        ADD("+") { public int applyAsInt(int a, int b) { return a + b; } },
        MUL("*") { public int applyAsInt(int a, int b) { return a * b; } };
        final String sign;
        Op(String sign) { this.sign = sign; }
    }
    record Person(String name, int age, String city) implements Comparable<Person> {
        Person { if (age < 0) throw new IllegalArgumentException("age " + age); }
        public int compareTo(Person o) { return Integer.compare(age, o.age); }
    }
    static final List<Person> PEOPLE = List.of(new Person("Ann", 31, "Oslo"), new Person("Bob", 25, "Rome"), new Person("Cid", 31, "Rome"), new Person("Dee", 19, "Oslo"));
    static <T extends Comparable<? super T>> T max(Collection<? extends T> c) { Iterator<? extends T> i = c.iterator(); T m = i.next(); while (i.hasNext()) { T n = i.next(); if (n.compareTo(m) > 0) m = n; } return m; }
    static <T, R> List<R> map(List<? extends T> in, Function<? super T, ? extends R> f) { List<R> out = new ArrayList<>(); for (T t : in) out.add(f.apply(t)); return out; }
    static <T> Predicate<T> not(Predicate<? super T> p) { return t -> !p.test(t); }
    static int sum(int... xs) { int s = 0; for (int x : xs) s += x; return s; }
    static <T> Function<T, T> twice(Function<T, T> f) { return f.andThen(f); }
    static class Node<T extends Comparable<T>> { T value; Node<T> left, right; Node(T v) { value = v; }
        void add(T v) { if (v.compareTo(value) < 0) { if (left == null) left = new Node<>(v); else left.add(v); } else { if (right == null) right = new Node<>(v); else right.add(v); } }
        void walk(Consumer<? super T> c) { if (left != null) left.walk(c); c.accept(value); if (right != null) right.walk(c); } }
    static class Lru<K, V> extends LinkedHashMap<K, V> { final int cap; Lru(int cap) { super(16, 0.75f, true); this.cap = cap; } @Override protected boolean removeEldestEntry(Map.Entry<K, V> e) { return size() > cap; } }
    interface Visitor<R> { R visit(String s); default <Q> Visitor<Q> then(Function<? super R, ? extends Q> f) { return s -> f.apply(visit(s)); } }
    static Object area(Shape s) { return switch (s) { case Circle c -> Math.PI * c.r(); case Rect(double w, double h) when w == h -> "square " + w; case Rect(var w, var h) -> w * h; case Pair<?, ?>(String a, Integer b) -> a.repeat(b); case Pair<?, ?> p -> p.toString(); }; }
    static void p(Object o) { System.out.print(o + ";"); }

    public static void main(String[] args) throws Exception {
        A
        System.out.println();
    }
}
