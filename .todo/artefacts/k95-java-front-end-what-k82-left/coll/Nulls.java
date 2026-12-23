import java.util.*;
import java.util.function.*;
import java.util.stream.*;

// What a stream does with a collector of the program's own whose members answer null, or whose marks change
public class Nulls {
    static final class Own implements Collector<Integer, List<Integer>, Object> {
        final int without;
        final boolean id;
        Own(int without, boolean id) { this.without = without; this.id = id; }
        public Supplier<List<Integer>> supplier() { return without == 0 ? null : ArrayList::new; }
        public BiConsumer<List<Integer>, Integer> accumulator() { return without == 1 ? null : List::add; }
        public BinaryOperator<List<Integer>> combiner() { return without == 2 ? null : (a, b) -> a; }
        public Function<List<Integer>, Object> finisher() { return without == 3 ? null : l -> "f" + l; }
        public Set<Characteristics> characteristics() { return without == 4 ? null : id ? EnumSet.of(Characteristics.IDENTITY_FINISH) : Set.of(); }
    }

    static void show(String label, Supplier<Object> run) {
        String value;
        try {
            value = String.valueOf(run.get());
        } catch (RuntimeException e) {
            value = e.getClass().getSimpleName();
        }
        System.out.println(label + " = " + value);
    }

    static final class Thrower implements Collector<String, StringBuilder, StringBuilder> {
        public Supplier<StringBuilder> supplier() { return StringBuilder::new; }
        public BiConsumer<StringBuilder, String> accumulator() { return StringBuilder::append; }
        public BinaryOperator<StringBuilder> combiner() { throw new UnsupportedOperationException("combiner"); }
        public Function<StringBuilder, StringBuilder> finisher() { throw new UnsupportedOperationException("finisher"); }
        public Set<Characteristics> characteristics() { return Collections.singleton(Characteristics.IDENTITY_FINISH); }
    }

    static final class Marked implements Collector<String, StringBuilder, StringBuilder> {
        public Supplier<StringBuilder> supplier() { return StringBuilder::new; }
        public BiConsumer<StringBuilder, String> accumulator() { return StringBuilder::append; }
        public BinaryOperator<StringBuilder> combiner() { return StringBuilder::append; }
        public Function<StringBuilder, StringBuilder> finisher() { throw new UnsupportedOperationException("finisher"); }
        public Set<Characteristics> characteristics() { return Set.of(Characteristics.IDENTITY_FINISH, Characteristics.CONCURRENT); }
    }

    public static void main(String[] args) {
        for (int without = 0; without < 6; without++) {
            for (boolean id : new boolean[] {true, false}) {
                Own own = new Own(without, id);
                String l = without + " " + id;
                show(l, () -> Stream.of(1, 2).collect(own));
                show(l + " empty", () -> Stream.<Integer>empty().collect(own));
                show(l + " groupingBy", () -> Stream.of(1, 2).collect(Collectors.groupingBy(x -> x % 2, own)));
                show(l + " groupingBy empty", () -> Stream.<Integer>empty().collect(Collectors.groupingBy(x -> x % 2, own)));
                show(l + " partitioningBy", () -> Stream.of(1, 2).collect(Collectors.partitioningBy(x -> x > 1, own)));
                show(l + " mapping", () -> Stream.of(1, 2).collect(Collectors.mapping(x -> x, own)));
                show(l + " filtering", () -> Stream.of(1, 2).collect(Collectors.filtering(x -> x > 1, own)));
                show(l + " flatMapping", () -> Stream.of(1, 2).collect(Collectors.flatMapping(x -> Stream.of(x), own)));
                show(l + " collectingAndThen", () -> Stream.of(1, 2).collect(Collectors.collectingAndThen(own, x -> "t" + x)));
                show(l + " teeing", () -> Stream.of(1, 2).collect(Collectors.teeing(own, Collectors.counting(), (a, b) -> a + "/" + b)));
                show(l + " groupingByConcurrent", () -> Stream.of(1, 2).collect(Collectors.groupingByConcurrent(x -> x % 2, own)));
                show(l + " made groupingBy", () -> Collectors.groupingBy(x -> x, own).characteristics());
                show(l + " made mapping", () -> Collectors.mapping((Integer x) -> x, own).characteristics());
                show(l + " made partitioningBy", () -> Collectors.partitioningBy(x -> true, own).characteristics());
                show(l + " made collectingAndThen", () -> Collectors.collectingAndThen(own, x -> x).characteristics());
                show(l + " made teeing", () -> Collectors.teeing(own, own, (a, b) -> a).characteristics());
            }
        }
        show("thrower", () -> Stream.of("a", "b").collect(new Thrower()));
        show("marked", () -> Stream.of("a", "b").collect(new Marked()) + " " + Stream.of("a", "b").collect(Collectors.groupingBy(s -> s, new Marked())) + " " + Stream.of("a", "b").collect(Collectors.partitioningBy(s -> true, new Marked())));
        show("marked mapping", () -> Stream.of("a", "b").collect(Collectors.mapping(s -> s, new Marked())));
        show("marked then", () -> Stream.of("a", "b").collect(Collectors.collectingAndThen(new Marked(), s -> s)));
        Collector<Integer, List<Integer>, Object> given = Collector.of(ArrayList::new, List::add, (a, b) -> a, l -> "f" + l, Collector.Characteristics.IDENTITY_FINISH);
        show("of", () -> Stream.of(1, 2).collect(given) + " " + given.finisher().apply(new ArrayList<>()) + " " + given.characteristics());
        show("of groupingBy", () -> Stream.of(1, 2).collect(Collectors.groupingBy(x -> x, given)));
        show("of mapping", () -> Stream.of(1, 2).collect(Collectors.mapping(x -> x, given)));
        show("of then", () -> Stream.of(1, 2).collect(Collectors.collectingAndThen(given, x -> x)));
        show("of teeing", () -> Stream.of(1, 2).collect(Collectors.teeing(given, given, (a, b) -> a + "/" + b)));
    }
}
