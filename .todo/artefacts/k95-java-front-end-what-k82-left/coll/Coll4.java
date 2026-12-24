import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import java.util.stream.*;

// A null given to each member of Collectors in the place of each function: what making the collector
// answers, and collecting no element and two with it.
public class Coll4 {
    static String tried(Supplier<Object> run) {
        try {
            Object value = run.get();
            return value instanceof Collector<?, ?, ?> made ? "made" : String.valueOf(value);
        } catch (RuntimeException e) {
            String message = e.getMessage();
            return e.getClass().getSimpleName() + (message == null || message.startsWith("Cannot ") ? "" : " " + message);
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static void show(String label, Supplier<Collector> make) {
        System.out.println(label + ": " + tried(() -> make.get()) + " | " + tried(() -> Stream.empty().collect(make.get())) + " | "
                + tried(() -> { Object o = Stream.of("b", "a").collect(make.get()); return o instanceof Map<?, ?> m ? new TreeMap<>(m) : o; }));
    }

    public static void main(String[] args) {
        Function<String, String> same = s -> s;
        show("toCollection", () -> Collectors.toCollection(null));
        show("joining 1", () -> Collectors.joining(null));
        show("joining 3a", () -> Collectors.joining(null, "", ""));
        show("joining 3b", () -> Collectors.joining("", null, ""));
        show("joining 3c", () -> Collectors.joining("", "", null));
        show("mapping a", () -> Collectors.mapping(null, Collectors.toList()));
        show("mapping b", () -> Collectors.mapping(same, null));
        show("flatMapping a", () -> Collectors.flatMapping(null, Collectors.toList()));
        show("flatMapping b", () -> Collectors.flatMapping(s -> Stream.of(s), null));
        show("filtering a", () -> Collectors.filtering(null, Collectors.toList()));
        show("filtering b", () -> Collectors.filtering(s -> true, null));
        show("collectingAndThen a", () -> Collectors.collectingAndThen(null, x -> x));
        show("collectingAndThen b", () -> Collectors.collectingAndThen(Collectors.toList(), null));
        show("minBy", () -> Collectors.minBy(null));
        show("maxBy", () -> Collectors.maxBy(null));
        show("summingInt", () -> Collectors.summingInt(null));
        show("summingLong", () -> Collectors.summingLong(null));
        show("summingDouble", () -> Collectors.summingDouble(null));
        show("averagingInt", () -> Collectors.averagingInt(null));
        show("averagingLong", () -> Collectors.averagingLong(null));
        show("averagingDouble", () -> Collectors.averagingDouble(null));
        show("reducing 2", () -> Collectors.reducing("", null));
        show("reducing 1", () -> Collectors.reducing(null));
        show("reducing 3a", () -> Collectors.reducing("", null, (String a, String b) -> a + b));
        show("reducing 3b", () -> Collectors.reducing("", same, null));
        show("groupingBy 1", () -> Collectors.groupingBy(null));
        show("groupingBy 2a", () -> Collectors.groupingBy(null, Collectors.toList()));
        show("groupingBy 2b", () -> Collectors.groupingBy(same, null));
        show("groupingBy 3a", () -> Collectors.groupingBy(null, TreeMap::new, Collectors.toList()));
        show("groupingBy 3b", () -> Collectors.groupingBy(same, null, Collectors.toList()));
        show("groupingBy 3c", () -> Collectors.groupingBy(same, TreeMap::new, null));
        show("groupingByConcurrent 1", () -> Collectors.groupingByConcurrent(null));
        show("groupingByConcurrent 2b", () -> Collectors.groupingByConcurrent(same, null));
        show("groupingByConcurrent 3a", () -> Collectors.groupingByConcurrent(null, ConcurrentHashMap::new, Collectors.toList()));
        show("groupingByConcurrent 3b", () -> Collectors.groupingByConcurrent(same, null, Collectors.toList()));
        show("partitioningBy 1", () -> Collectors.partitioningBy(null));
        show("partitioningBy 2a", () -> Collectors.partitioningBy(null, Collectors.toList()));
        show("partitioningBy 2b", () -> Collectors.partitioningBy(s -> true, null));
        show("toMap 2a", () -> Collectors.toMap(null, same));
        show("toMap 2b", () -> Collectors.toMap(same, null));
        show("toMap 3a", () -> Collectors.toMap(null, same, (a, b) -> a));
        show("toMap 3b", () -> Collectors.toMap(same, null, (a, b) -> a));
        show("toMap 3c", () -> Collectors.toMap(same, same, null));
        show("toMap 4a", () -> Collectors.toMap(null, same, (a, b) -> a, TreeMap::new));
        show("toMap 4b", () -> Collectors.toMap(same, null, (a, b) -> a, TreeMap::new));
        show("toMap 4c", () -> Collectors.toMap(same, same, null, TreeMap::new));
        show("toMap 4d", () -> Collectors.toMap(same, same, (a, b) -> a, null));
        show("toMap 4c twice", () -> Collectors.toMap(s -> "k", same, null, TreeMap::new));
        show("toUnmodifiableMap 2a", () -> Collectors.toUnmodifiableMap(null, same));
        show("toUnmodifiableMap 2b", () -> Collectors.toUnmodifiableMap(same, null));
        show("toUnmodifiableMap 3a", () -> Collectors.toUnmodifiableMap(null, same, (a, b) -> a));
        show("toUnmodifiableMap 3b", () -> Collectors.toUnmodifiableMap(same, null, (a, b) -> a));
        show("toUnmodifiableMap 3c", () -> Collectors.toUnmodifiableMap(same, same, null));
        show("toConcurrentMap 2a", () -> Collectors.toConcurrentMap(null, same));
        show("toConcurrentMap 2b", () -> Collectors.toConcurrentMap(same, null));
        show("toConcurrentMap 3c", () -> Collectors.toConcurrentMap(same, same, null));
        show("toConcurrentMap 4a", () -> Collectors.toConcurrentMap(null, same, (a, b) -> a, ConcurrentHashMap::new));
        show("toConcurrentMap 4d", () -> Collectors.toConcurrentMap(same, same, (a, b) -> a, null));
        show("summarizingInt", () -> Collectors.summarizingInt(null));
        show("summarizingLong", () -> Collectors.summarizingLong(null));
        show("summarizingDouble", () -> Collectors.summarizingDouble(null));
        show("teeing a", () -> Collectors.teeing(null, Collectors.toList(), (a, b) -> a));
        show("teeing b", () -> Collectors.teeing(Collectors.toList(), null, (a, b) -> a));
        show("teeing c", () -> Collectors.teeing(Collectors.toList(), Collectors.toList(), null));
        show("of a", () -> Collector.of(null, (List<String> l, String s) -> l.add(s), (a, b) -> a));
        show("of b", () -> Collector.of(ArrayList::new, null, (a, b) -> a));
        show("of c", () -> Collector.<String, List<String>>of(ArrayList::new, List::add, null));
        show("of d", () -> Collector.<String, List<String>>of(ArrayList::new, List::add, (a, b) -> a, (Collector.Characteristics[]) null));
        show("of 5a", () -> Collector.of(null, (List<String> l, String s) -> l.add(s), (a, b) -> a, l -> l));
        show("of 5d", () -> Collector.<String, List<String>, Object>of(ArrayList::new, List::add, (a, b) -> a, null));
    }
}
