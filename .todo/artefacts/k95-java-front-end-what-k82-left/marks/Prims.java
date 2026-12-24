import java.util.*;
import java.util.function.*;
import java.util.stream.*;

public class Prims {
    static String named(int c) {
        StringBuilder b = new StringBuilder();
        if ((c & Spliterator.ORDERED) != 0) b.append('O');
        if ((c & Spliterator.DISTINCT) != 0) b.append('D');
        if ((c & Spliterator.SORTED) != 0) b.append('S');
        if ((c & Spliterator.SIZED) != 0) b.append('Z');
        if ((c & Spliterator.SUBSIZED) != 0) b.append('B');
        if ((c & Spliterator.NONNULL) != 0) b.append('N');
        if ((c & Spliterator.IMMUTABLE) != 0) b.append('I');
        if ((c & Spliterator.CONCURRENT) != 0) b.append('C');
        return b.length() == 0 ? "-" : b.toString();
    }
    static void tell(String name, BaseStream<?, ?> stream) {
        Spliterator<?> s = stream.spliterator();
        System.out.println(name + " = " + named(s.characteristics()) + "/" + s.estimateSize() + "/" + s.getExactSizeIfKnown());
    }
    public static void main(String[] args) {
        tell("int boxed", IntStream.range(0, 3).boxed());
        tell("int long", IntStream.range(0, 3).asLongStream());
        tell("int double", IntStream.range(0, 3).asDoubleStream());
        tell("long boxed", LongStream.range(0, 3).boxed());
        tell("long double", LongStream.range(0, 3).asDoubleStream());
        tell("double boxed", DoubleStream.of(1, 2).sorted().boxed());
        tell("int long double", IntStream.range(0, 3).asLongStream().asDoubleStream());
        tell("int distinct", IntStream.range(0, 3).distinct());
        tell("long distinct", LongStream.range(0, 3).distinct());
        tell("double distinct", DoubleStream.of(1, 2).sorted().distinct());
        tell("boxed distinct", IntStream.range(0, 3).boxed().distinct());
        tell("empty int", IntStream.empty());
        tell("empty of", IntStream.of());
        tell("empty array", Arrays.stream(new int[0]));
        tell("empty long", LongStream.empty());
        tell("empty double", DoubleStream.empty());
        tell("empty map", IntStream.empty().map(x -> x));
        tell("long all", LongStream.range(Long.MIN_VALUE, Long.MAX_VALUE));
        tell("long most", LongStream.rangeClosed(0, Long.MAX_VALUE));
        tell("long half", LongStream.range(0, Long.MAX_VALUE));
        tell("long all boxed", LongStream.range(Long.MIN_VALUE, Long.MAX_VALUE).boxed());
        tell("long all limit", LongStream.range(Long.MIN_VALUE, Long.MAX_VALUE).limit(4));
        tell("long none", LongStream.range(3, 3));
        tell("long none closed", LongStream.rangeClosed(3, 2));
        tell("int none closed", IntStream.rangeClosed(3, 2));
        tell("int one closed", IntStream.rangeClosed(3, 3));
        tell("int all", IntStream.rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE));
        tell("concat all", LongStream.concat(LongStream.range(0, Long.MAX_VALUE), LongStream.range(0, Long.MAX_VALUE)));
        tell("concat ranges", IntStream.concat(IntStream.range(0, 2), IntStream.range(0, 2)));
        tell("supplied", StreamSupport.stream(() -> new TreeSet<>(Comparator.<Integer>reverseOrder()).spliterator(), Spliterator.SORTED | Spliterator.ORDERED | Spliterator.DISTINCT, false).filter(x -> true));
        tell("supplied tree", StreamSupport.stream(() -> new TreeSet<Integer>().spliterator(), new TreeSet<Integer>().spliterator().characteristics(), false).map(x -> x));
        tell("given tree", StreamSupport.stream(new TreeSet<>(Comparator.<Integer>reverseOrder()).spliterator(), false).filter(x -> true));
        tell("collected", Stream.of(1, 2).collect(Collectors.toList()).stream());
        tell("toList", Stream.of(1, 2).toList().stream());
        // each hash code asked for
        class Told {
            final int n;
            Told(int n) { this.n = n; }
            public int hashCode() { System.out.print("h" + n + " "); return n; }
            public boolean equals(Object o) { System.out.print("e" + n + " "); return o instanceof Told t && t.n == n; }
        }
        Set<Told> tolds = new LinkedHashSet<>(List.of(new Told(1), new Told(2)));
        System.out.println();
        Spliterator<Told> once = tolds.stream().distinct().spliterator();
        System.out.println(once.tryAdvance(x -> System.out.print(x.n + " ")));
        once.forEachRemaining(x -> System.out.print(x.n + " "));
        System.out.println();
        System.out.println(tolds.stream().distinct().count());
        System.out.println(new ArrayList<>(tolds).stream().distinct().count());
    }
}
