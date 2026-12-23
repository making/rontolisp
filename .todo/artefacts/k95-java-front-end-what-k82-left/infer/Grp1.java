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

    static void show(Supplier<Object> run) {
        System.out.println(run.get());
    }

    public static void main(String[] args) {
        A
    }
}
