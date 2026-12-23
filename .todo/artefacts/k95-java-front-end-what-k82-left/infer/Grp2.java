import java.util.*;
import java.util.function.*;
import java.util.stream.*;

public class Grp1 {
    static <T> Collector<T, List<T>, Object> own() {
        return Collector.of(ArrayList::new, List::add, (a, b) -> a, l -> "own" + l);
    }

    static final class Own<T> implements Collector<T, List<T>, Object> {
        final Collector<T, List<T>, Object> held = own();
        public Supplier<List<T>> supplier() { return held.supplier(); }
        public BiConsumer<List<T>, T> accumulator() { return held.accumulator(); }
        public BinaryOperator<List<T>> combiner() { return held.combiner(); }
        public Function<List<T>, Object> finisher() { return held.finisher(); }
        public Set<Characteristics> characteristics() { return Set.of(); }
    }

    static <T> T pick(T a, T b) { return a; }
    static <T> T first(Collection<T> c) { return c.iterator().next(); }
    static <T> List<T> both(List<? extends T> a, List<? extends T> b) { List<T> l = new ArrayList<>(a); l.addAll(b); return l; }
    static void over(List<String> l) { System.out.println("list " + l); }
    static void over(Set<String> l) { System.out.println("set " + l); }
    static void over(Map<String, Long> l) { System.out.println("map " + l); }
    static void over(Object l) { System.out.println("object " + l); }
    static void show(Supplier<Object> run) {
        System.out.println(run.get());
    }

    public static void main(String[] args) {
        A
    }
}
