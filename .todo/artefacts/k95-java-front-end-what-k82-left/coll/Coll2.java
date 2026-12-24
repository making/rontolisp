import java.util.*;
import java.util.function.*;
import java.util.stream.*;

// What a collector of the library's asks a collector of the program's own that answers null for one
// member, and in which order partitioningBy makes and finishes its two halves.
public class Coll2 {

    static StringBuilder log = new StringBuilder();

    static int made;

    static final class Own implements Collector<Integer, List<Integer>, Object> {
        final String name;
        final int without;
        final boolean id;

        Own(String name, int without, boolean id) {
            this.name = name;
            this.without = without;
            this.id = id;
        }

        public Supplier<List<Integer>> supplier() {
            log.append(name).append("supplier ");
            return without == 0 ? null : () -> {
                List<Integer> list = new ArrayList<>();
                list.add(100 * ++made);
                return list;
            };
        }

        public BiConsumer<List<Integer>, Integer> accumulator() {
            log.append(name).append("accumulator ");
            return without == 1 ? null : List::add;
        }

        public BinaryOperator<List<Integer>> combiner() {
            log.append(name).append("combiner ");
            return without == 2 ? null : (a, b) -> a;
        }

        public Function<List<Integer>, Object> finisher() {
            log.append(name).append("finisher ");
            return without == 3 ? null : l -> {
                log.append(name).append("finish").append(l).append(' ');
                return "f" + l;
            };
        }

        public Set<Characteristics> characteristics() {
            log.append(name).append("characteristics ");
            return id ? EnumSet.of(Characteristics.IDENTITY_FINISH) : Set.of();
        }
    }

    static void show(String label, Supplier<Object> run) {
        String value;
        made = 0;
        try {
            value = String.valueOf(run.get());
        } catch (RuntimeException e) {
            value = e.toString();
        }
        System.out.println(label + ": " + log + "= " + value);
        log.setLength(0);
    }

    public static void main(String[] args) {
        for (boolean id : new boolean[] {false, true}) {
            for (int without = 0; without < 5; without++) {
                int w = without;
                String l = id + " " + without;
                show(l + " teeing a", () -> Collectors.teeing(new Own("a.", w, id), new Own("b.", 9, id), (a, b) -> a).characteristics());
                show(l + " teeing b", () -> Collectors.teeing(new Own("a.", 9, id), new Own("b.", w, id), (a, b) -> a).characteristics());
                show(l + " teeing run", () -> Stream.of(1, 2).collect(Collectors.teeing(new Own("a.", w, id), new Own("b.", 9, id), (a, b) -> a + "|" + b)));
                show(l + " then", () -> Collectors.collectingAndThen(new Own("", w, id), x -> x).characteristics());
                show(l + " then run", () -> Stream.of(1, 2).collect(Collectors.collectingAndThen(new Own("", w, id), x -> "t" + x)));
                show(l + " partitioningBy", () -> Stream.of(1, 2, 3).collect(Collectors.partitioningBy(x -> x > 1, new Own("", w, id))));
                show(l + " partitioningBy made", () -> Collectors.partitioningBy(x -> true, new Own("", w, id)).characteristics());
                show(l + " groupingBy", () -> Stream.of(1, 2, 3).collect(Collectors.groupingBy(x -> x % 2, new Own("", w, id))));
                show(l + " groupingBy made", () -> Collectors.groupingBy(x -> true, new Own("", w, id)).characteristics());
                show(l + " groupingByConcurrent", () -> new TreeMap<>(Stream.of(1, 2, 3).collect(Collectors.groupingByConcurrent(x -> x % 2, new Own("", w, id)))));
                show(l + " mapping", () -> Stream.of(1, 2, 3).collect(Collectors.mapping(x -> x + 1, new Own("", w, id))));
                show(l + " filtering", () -> Stream.of(1, 2, 3).collect(Collectors.filtering(x -> x > 1, new Own("", w, id))));
                show(l + " flatMapping", () -> Stream.of(1, 2, 3).collect(Collectors.flatMapping(x -> Stream.of(x, x), new Own("", w, id))));
                show(l + " own", () -> Stream.of(1, 2, 3).collect(new Own("", w, id)));
            }
        }
        // a null given in the place of a collector or a function
        show("null then", () -> Collectors.collectingAndThen(null, x -> x));
        show("null then finisher", () -> Collectors.collectingAndThen(new Own("", 9, false), null));
        show("null teeing", () -> Collectors.teeing(null, new Own("b.", 9, false), (a, b) -> a));
        show("null teeing second", () -> Collectors.teeing(new Own("a.", 9, false), null, (a, b) -> a));
        show("null teeing merger", () -> Collectors.teeing(new Own("a.", 9, false), new Own("b.", 9, false), null));
        show("null partitioningBy", () -> Collectors.partitioningBy(null, new Own("", 9, false)));
        show("null partitioningBy downstream", () -> Collectors.partitioningBy(x -> true, null));
        show("null groupingBy", () -> Collectors.groupingBy(null, new Own("", 9, false)));
        show("null groupingBy downstream", () -> Collectors.groupingBy(x -> x, (Collector<Object, ?, ?>) null));
        show("null groupingBy factory", () -> Collectors.groupingBy(x -> x, null, new Own("", 9, false)));
    }
}
