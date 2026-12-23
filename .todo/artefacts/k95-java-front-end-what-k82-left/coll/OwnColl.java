import java.util.*;
import java.util.function.*;
import java.util.stream.*;

// Which members of a collector of the program's own a stream calls, how often and in which order.
public class OwnColl {

    static StringBuilder log = new StringBuilder();

    static final class Own<T> implements Collector<T, List<T>, Object> {
        final String name;
        final Set<Characteristics> marks;

        Own(String name, Characteristics... marks) {
            this.name = name;
            this.marks = new HashSet<>(Arrays.asList(marks));
        }

        public Supplier<List<T>> supplier() {
            log.append(name).append("supplier ");
            return () -> {
                log.append(name).append("made ");
                return new ArrayList<>();
            };
        }

        public BiConsumer<List<T>, T> accumulator() {
            log.append(name).append("accumulator ");
            return (l, x) -> {
                log.append(name).append("take").append(x).append(' ');
                l.add(x);
            };
        }

        public BinaryOperator<List<T>> combiner() {
            log.append(name).append("combiner ");
            return (a, b) -> {
                log.append(name).append("combined ");
                a.addAll(b);
                return a;
            };
        }

        public Function<List<T>, Object> finisher() {
            log.append(name).append("finisher ");
            return l -> {
                log.append(name).append("finish ");
                return "finished" + l;
            };
        }

        public Set<Characteristics> characteristics() {
            log.append(name).append("characteristics ");
            return marks;
        }
    }

    static void show(String label, Supplier<Object> run) {
        String value;
        try {
            value = String.valueOf(run.get());
        } catch (RuntimeException e) {
            value = e.toString();
        }
        System.out.println(label + ": " + log + "= " + value);
        log.setLength(0);
    }

    public static void main(String[] args) {
        Collector.Characteristics id = Collector.Characteristics.IDENTITY_FINISH, un = Collector.Characteristics.UNORDERED, con = Collector.Characteristics.CONCURRENT;
        Collector.Characteristics[][] sets = {{}, {id}, {un}, {con}, {id, un}, {id, con}, {un, con}, {id, un, con}};
        for (Collector.Characteristics[] set : sets) {
            String l = Arrays.toString(set);
            for (int n : new int[] {0, 1, 3}) {
                show(l + " " + n, () -> Stream.of(1, 2, 3).limit(n).collect(new Own<>("", set)));
            }
            show(l + " set", () -> new TreeSet<>(List.of(1, 2)).stream().collect(new Own<>("", set)));
            show(l + " unordered", () -> new HashSet<>(List.of(1, 2)).stream().unordered().collect(new Own<>("", set)));
            show(l + " groupingBy", () -> Stream.of(1, 2, 3).collect(Collectors.groupingBy(x -> x % 2, new Own<>("", set))));
            show(l + " groupingBy TreeMap", () -> Stream.of(1, 2, 3).collect(Collectors.groupingBy(x -> x % 2, TreeMap::new, new Own<>("", set))));
            show(l + " partitioningBy", () -> Stream.of(1, 2, 3).collect(Collectors.partitioningBy(x -> x > 1, new Own<>("", set))));
            show(l + " mapping", () -> Stream.of(1, 2, 3).collect(Collectors.mapping(x -> -x, new Own<>("", set))));
            show(l + " filtering", () -> Stream.of(1, 2, 3).collect(Collectors.filtering(x -> x > 1, new Own<>("", set))));
            show(l + " flatMapping", () -> Stream.of(1, 2, 3).collect(Collectors.flatMapping(x -> Stream.of(x, x), new Own<>("", set))));
            show(l + " collectingAndThen", () -> Stream.of(1, 2, 3).collect(Collectors.collectingAndThen(new Own<>("", set), x -> "then" + x)));
            show(l + " teeing", () -> Stream.of(1, 2).collect(Collectors.teeing(new Own<>("a.", set), new Own<>("b.", set), (a, b) -> a + "|" + b)));
            show(l + " groupingByConcurrent", () -> new TreeMap<>((Map<Integer, Object>) (Map<?, ?>) Stream.of(1, 2, 3).collect(Collectors.groupingByConcurrent(x -> x % 2, new Own<>("", set)))));
            show(l + " boxed", () -> IntStream.range(0, 2).boxed().collect(new Own<>("", set)));
            show(l + " made", () -> "" + Collectors.mapping(x -> x, new Own<Object>("", set)).characteristics() + Collectors.collectingAndThen(new Own<Object>("", set), x -> x).characteristics() + Collectors.filtering(x -> true, new Own<Object>("", set)).characteristics() + Collectors.groupingBy(x -> x, new Own<Object>("", set)).characteristics() + Collectors.partitioningBy(x -> true, new Own<Object>("", set)).characteristics() + Collectors.teeing(new Own<Object>("", set), new Own<Object>("", set), (a, b) -> a).characteristics());
        }
        // Collector.of's: the finisher given with IDENTITY_FINISH beside it, and the marks it adds
        Collector<Integer, ?, Object> of = Collector.of(ArrayList::new, (List<Integer> l, Integer x) -> l.add(x), (a, b) -> a, l -> "finished" + l, id);
        show("of", () -> Stream.of(1, 2).collect(of) + " " + of.characteristics() + " " + Collector.of(ArrayList::new, (List<Integer> l, Integer x) -> l.add(x), (a, b) -> a).characteristics());
        show("null marks", () -> Stream.of(1).collect(new Collector<Integer, int[], Integer>() {
            public Supplier<int[]> supplier() { return () -> new int[1]; }
            public BiConsumer<int[], Integer> accumulator() { return (a, x) -> a[0] += x; }
            public BinaryOperator<int[]> combiner() { return null; }
            public Function<int[], Integer> finisher() { return a -> a[0]; }
            public Set<Characteristics> characteristics() { return Set.of(); }
        }));
    }
}
