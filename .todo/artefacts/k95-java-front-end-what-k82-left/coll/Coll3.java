import java.util.*;
import java.util.function.*;
import java.util.stream.*;

public class Coll3 {
    static void show(String label, Supplier<Object> run) {
        String value;
        try {
            value = String.valueOf(run.get()).replaceAll("@[0-9a-f]+", "@");
        } catch (RuntimeException e) {
            value = e.toString();
        }
        System.out.println(label + ": " + value);
    }

    public static void main(String[] args) {
        Collector<Integer, ?, List<Integer>> list = Collectors.toList();
        show("teeing all null", () -> Collectors.teeing(null, null, null));
        show("teeing second and merger null", () -> Collectors.teeing(list, null, null));
        show("teeing first and merger null", () -> Collectors.teeing(null, list, null));
        show("then both null", () -> Collectors.collectingAndThen(null, null));
        show("then finisher null", () -> Collectors.collectingAndThen(list, null));
        show("partitioningBy null predicate used", () -> Stream.of(1).collect(Collectors.partitioningBy(null, list)));
        show("groupingBy null classifier used", () -> Stream.of(1).collect(Collectors.groupingBy(null, list)));
        show("groupingBy null factory used", () -> Stream.of(1).collect(Collectors.groupingBy(x -> x, null, list)));
        show("groupingBy null classifier empty", () -> Stream.<Integer>empty().collect(Collectors.groupingBy(null, list)));
        show("partitioningBy null predicate empty", () -> Stream.<Integer>empty().collect(Collectors.partitioningBy(null, list)));
        show("mapping null", () -> Collectors.mapping(null, list).characteristics());
        show("mapping null downstream", () -> Collectors.mapping(x -> x, null));
        show("filtering null", () -> Collectors.filtering(null, list).characteristics());
        show("flatMapping null", () -> Collectors.flatMapping(null, list).characteristics());
        show("reducing null", () -> Collectors.reducing(null).characteristics());
        show("toMap null", () -> Collectors.toMap(null, null).characteristics());
        show("joining null", () -> Collectors.joining(null).characteristics());
        show("toCollection null", () -> Collectors.toCollection(null).characteristics());
        show("minBy null", () -> Collectors.minBy(null).characteristics());
        show("summingInt null", () -> Collectors.summingInt(null).characteristics());
        show("counting", () -> Collectors.counting().characteristics());
    }
}
