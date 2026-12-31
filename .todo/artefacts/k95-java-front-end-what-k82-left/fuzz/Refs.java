import java.util.*;
import java.util.function.*;
import java.util.stream.*;

public class Refs {
    static class Scale {
        final int by;
        Scale(int by) { this.by = by; }
        Integer weigh(String s) { return s.length() * by; }
        int heavy(CharSequence s) { return s.length() * by; }
        Scale up() { System.out.println("up"); return new Scale(by * 2); }
    }
    static class Table<K> {
        final Map<K, Integer> m = new HashMap<>();
        Table<K> put(K k, int v) { m.put(k, v); return this; }
        int of(K k) { return m.getOrDefault(k, 0); }
    }
    interface Rank<T> { int rank(T t); }
    static <A, B, C> Function<A, C> compose(Function<A, B> f, Function<B, C> g) { return a -> g.apply(f.apply(a)); }
    static <A, B> Function<A, B> fun(Function<A, B> f) { return f; }
    static <A> Predicate<A> both(Predicate<A> p, Predicate<A> q) { return a -> p.test(a) && q.test(a); }
    static <A, B> List<B> each(Function<A, B> f, List<A> l) { List<B> r = new ArrayList<>(); for (A a : l) r.add(f.apply(a)); return r; }

    public static void main(String[] args) {
        List<String> l = new ArrayList<>(List.of("bbb", "a", "cc", "dd"));
        Scale scale = new Scale(-1);
        l.sort(Comparator.comparing(scale::weigh).reversed());
        System.out.println(l);
        l.sort(Comparator.comparing(scale::heavy).thenComparing(Object::toString));
        System.out.println(l);
        l.sort(Comparator.comparing("x"::concat).thenComparing("y"::concat));
        System.out.println(l);
        l.sort(Comparator.comparing(scale.up()::weigh).reversed());
        System.out.println(l);
        List<Integer> n = new ArrayList<>(List.of(10, 9, 2, 30));
        n.sort(Comparator.comparing(String::valueOf).reversed());
        System.out.println(n);
        n.sort(Comparator.comparing(Objects::toString).reversed());
        System.out.println(n);
        Table<String> t = new Table<String>().put("a", 5).put("cc", 9);
        l.sort(Comparator.comparing(t::of).reversed());
        System.out.println(l);
        l.sort(Comparator.comparing(t.m::get, Comparator.nullsFirst(Comparator.naturalOrder())));
        System.out.println(l);
        Function<String, Integer> f = String::length;
        l.sort(Comparator.comparing(f::apply).reversed());
        System.out.println(l);
        Rank<CharSequence> r = CharSequence::length;
        l.sort(Comparator.comparingInt(r::rank).reversed());
        System.out.println(l);
        System.out.println(compose(scale::weigh, Integer::doubleValue).apply("abc"));
        System.out.println(compose("x"::concat, String::length).apply("abc"));
        System.out.println(fun(scale::weigh).andThen(i -> i + 1).apply("abc"));
        System.out.println(fun(Optional::of).apply(3));
        System.out.println(fun(String::valueOf).andThen(String::length).apply(12345));
        System.out.println(fun(List::of).apply(3));
        System.out.println(both("a"::equals, "ab"::contains).test("a"));
        System.out.println(each(scale::weigh, List.of("a", "bb")));
        Supplier<String> s = "abc"::trim;
        System.out.println(fun(scale::weigh).apply(s.get()));
        System.out.println(Stream.of("x", "yy").collect(Collectors.toMap(scale::weigh, Function.identity())));
        System.out.println(Stream.of("x", "yy").sorted(Comparator.comparing(t::of).thenComparing(Comparator.naturalOrder())).toList());
    }
}
