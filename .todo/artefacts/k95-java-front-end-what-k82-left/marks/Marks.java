import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import java.util.stream.*;

// What the spliterator of a stream reports: each source by each stage, and pairs of stages.
public class Marks {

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

    static String tell(Supplier<? extends BaseStream<?, ?>> made) {
        try {
            Spliterator<?> s = made.get().spliterator();
            String size = s.estimateSize() == Long.MAX_VALUE ? "max" : "" + s.estimateSize();
            String exact = s.getExactSizeIfKnown() == -1 ? "-" : "" + s.getExactSizeIfKnown();
            String order;
            try {
                order = s.getComparator() == null ? "null" : "cmp";
            }
            catch (IllegalStateException e) {
                order = "";
            }
            return named(s.characteristics()) + "/" + size + "/" + exact + "/" + order;
        }
        catch (RuntimeException e) {
            return e.getClass().getSimpleName();
        }
    }

    static Map<String, Supplier<Stream<Integer>>> sources() {
        Map<String, Supplier<Stream<Integer>>> all = new LinkedHashMap<>();
        List<Integer> l = List.of(3, 1, 2, 3);
        all.put("List.of", () -> l.stream());
        all.put("ArrayList", () -> new ArrayList<>(l).stream());
        all.put("Arrays.asList", () -> Arrays.asList(3, 1, 2).stream());
        all.put("LinkedList", () -> new LinkedList<>(l).stream());
        all.put("ArrayDeque", () -> new ArrayDeque<>(l).stream());
        all.put("HashSet", () -> new HashSet<>(l).stream());
        all.put("LinkedHashSet", () -> new LinkedHashSet<>(l).stream());
        all.put("TreeSet", () -> new TreeSet<>(l).stream());
        all.put("TreeSet reversed", () -> { TreeSet<Integer> t = new TreeSet<>(Comparator.reverseOrder()); t.addAll(l); return t.stream(); });
        all.put("TreeSet.tailSet", () -> new TreeSet<>(l).tailSet(2).stream());
        all.put("Set.of", () -> Set.of(1, 2, 3).stream());
        all.put("PriorityQueue", () -> new PriorityQueue<>(l).stream());
        all.put("HashMap.keySet", () -> new HashMap<>(Map.of(1, 2, 3, 4)).keySet().stream());
        all.put("HashMap.values", () -> new HashMap<>(Map.of(1, 2, 3, 4)).values().stream());
        all.put("TreeMap.keySet", () -> new TreeMap<>(Map.of(1, 2, 3, 4)).keySet().stream());
        all.put("CopyOnWriteArrayList", () -> new CopyOnWriteArrayList<>(l).stream());
        all.put("ConcurrentLinkedQueue", () -> new ConcurrentLinkedQueue<>(l).stream());
        all.put("ConcurrentSkipListSet", () -> new ConcurrentSkipListSet<>(l).stream());
        all.put("unmodifiableList", () -> Collections.unmodifiableList(new ArrayList<>(l)).stream());
        all.put("emptyList", () -> Collections.<Integer>emptyList().stream());
        all.put("List.of()", () -> List.<Integer>of().stream());
        all.put("Stream.of one", () -> Stream.of(5));
        all.put("Stream.of", () -> Stream.of(5, 6, 5));
        all.put("Stream.empty", () -> Stream.<Integer>empty());
        all.put("Arrays.stream", () -> Arrays.stream(new Integer[] {4, 5, 6}));
        all.put("Arrays.stream range", () -> Arrays.stream(new Integer[] {4, 5, 6}, 1, 3));
        all.put("iterate", () -> Stream.iterate(1, x -> x + 1));
        all.put("iterate until", () -> Stream.iterate(1, x -> x < 4, x -> x + 1));
        all.put("generate", () -> Stream.generate(() -> 1));
        all.put("concat", () -> Stream.concat(l.stream(), l.stream()));
        all.put("concat sorted", () -> Stream.concat(new TreeSet<>(l).stream(), new TreeSet<>(l).stream()));
        all.put("concat filtered", () -> Stream.concat(l.stream().filter(x -> x > 1), l.stream()));
        all.put("builder", () -> Stream.<Integer>builder().add(1).add(2).build());
        all.put("ofNullable", () -> Stream.ofNullable(1));
        all.put("range boxed", () -> IntStream.range(0, 5).boxed());
        all.put("rangeClosed boxed", () -> IntStream.rangeClosed(0, 5).boxed());
        all.put("IntStream.of boxed", () -> IntStream.of(3, 4).boxed());
        all.put("StreamSupport", () -> StreamSupport.stream(Spliterators.spliterator(List.of(1, 2).iterator(), 2, Spliterator.NONNULL), false));
        all.put("StreamSupport unknown", () -> StreamSupport.stream(Spliterators.spliteratorUnknownSize(List.of(1, 2).iterator(), Spliterator.ORDERED | Spliterator.IMMUTABLE), false));
        all.put("StreamSupport iterable", () -> { Iterable<Integer> i = () -> l.iterator(); return StreamSupport.stream(i.spliterator(), false); });
        all.put("nCopies", () -> Collections.nCopies(3, 1).stream());
        all.put("subList", () -> new ArrayList<>(l).subList(1, 3).stream());
        all.put("reversed", () -> new ArrayList<>(l).reversed().stream());
        all.put("optional", () -> Optional.of(1).stream());
        return all;
    }

    static Map<String, Function<Stream<Integer>, ? extends BaseStream<?, ?>>> stages() {
        Map<String, Function<Stream<Integer>, ? extends BaseStream<?, ?>>> all = new LinkedHashMap<>();
        all.put("none", s -> s);
        all.put("filter", s -> s.filter(x -> x > 1));
        all.put("map", s -> s.map(x -> x + 1));
        all.put("mapToInt", s -> s.mapToInt(x -> x));
        all.put("mapToLong", s -> s.mapToLong(x -> x));
        all.put("mapToDouble", s -> s.mapToDouble(x -> x));
        all.put("mapToObj", s -> s.mapToInt(x -> x).mapToObj(x -> "" + x));
        all.put("flatMap", s -> s.flatMap(x -> Stream.of(x, x)));
        all.put("flatMapToInt", s -> s.flatMapToInt(x -> IntStream.of(x, x)));
        all.put("mapMulti", s -> s.<Integer>mapMulti((x, c) -> c.accept(x)));
        all.put("distinct", s -> s.distinct());
        all.put("sorted", s -> s.sorted());
        all.put("sorted by", s -> s.sorted(Comparator.reverseOrder()));
        all.put("sorted natural", s -> s.sorted(Comparator.naturalOrder()));
        all.put("sorted null", s -> s.sorted((Comparator<Integer>) null));
        all.put("peek", s -> s.peek(x -> { }));
        all.put("limit", s -> s.limit(2));
        all.put("skip", s -> s.skip(1));
        all.put("skip 0", s -> s.skip(0));
        all.put("takeWhile", s -> s.takeWhile(x -> x < 9));
        all.put("dropWhile", s -> s.dropWhile(x -> x < 2));
        all.put("unordered", s -> s.unordered());
        all.put("parallel", s -> s.parallel());
        all.put("sequential", s -> s.sequential());
        all.put("onClose", s -> s.onClose(() -> { }));
        all.put("gather", s -> s.gather(Gatherers.windowFixed(2)));
        all.put("sorted map", s -> s.sorted().map(x -> x));
        all.put("sorted filter", s -> s.sorted().filter(x -> x > 0));
        all.put("sorted distinct", s -> s.sorted().distinct());
        all.put("distinct sorted", s -> s.distinct().sorted());
        all.put("sorted limit", s -> s.sorted().limit(3));
        all.put("sorted by filter", s -> s.sorted(Comparator.reverseOrder()).filter(x -> x > 0));
        all.put("map skip", s -> s.map(x -> x).skip(1));
        all.put("unordered distinct", s -> s.unordered().distinct());
        all.put("unordered sorted", s -> s.unordered().sorted());
        all.put("mapToInt boxed", s -> s.mapToInt(x -> x).boxed());
        all.put("mapToInt sorted", s -> s.mapToInt(x -> x).sorted());
        all.put("mapToInt distinct", s -> s.mapToInt(x -> x).distinct());
        all.put("mapToInt asLong", s -> s.mapToInt(x -> x).asLongStream());
        all.put("mapToInt sorted asDouble", s -> s.mapToInt(x -> x).sorted().asDoubleStream());
        all.put("mapToInt filter", s -> s.mapToInt(x -> x).filter(x -> x > 1));
        all.put("mapToInt limit", s -> s.mapToInt(x -> x).limit(1));
        all.put("mapToInt unordered", s -> s.mapToInt(x -> x).unordered());
        return all;
    }

    public static void main(String[] args) {
        sources().forEach((from, source) -> stages().forEach((name, stage) -> System.out.println(
                from + " " + name + " = " + tell(() -> stage.apply(source.get())))));
        Map<String, Supplier<BaseStream<?, ?>>> numbers = new LinkedHashMap<>();
        numbers.put("range", () -> IntStream.range(0, 5));
        numbers.put("range empty", () -> IntStream.range(5, 0));
        numbers.put("rangeClosed", () -> IntStream.rangeClosed(0, 5));
        numbers.put("range sorted", () -> IntStream.range(0, 5).sorted());
        numbers.put("range map", () -> IntStream.range(0, 5).map(x -> x));
        numbers.put("range filter", () -> IntStream.range(0, 5).filter(x -> x > 2));
        numbers.put("range limit", () -> IntStream.range(0, 5).limit(2));
        numbers.put("range asLong", () -> IntStream.range(0, 5).asLongStream());
        numbers.put("long range", () -> LongStream.range(0, 5));
        numbers.put("long rangeClosed", () -> LongStream.rangeClosed(0, 5));
        numbers.put("IntStream.of", () -> IntStream.of(1, 2));
        numbers.put("IntStream.of one", () -> IntStream.of(1));
        numbers.put("IntStream.empty", () -> IntStream.empty());
        numbers.put("LongStream.of one", () -> LongStream.of(1));
        numbers.put("DoubleStream.of", () -> DoubleStream.of(1, 2));
        numbers.put("DoubleStream.of one", () -> DoubleStream.of(1));
        numbers.put("Arrays.stream int", () -> Arrays.stream(new int[] {1, 2, 3}));
        numbers.put("Arrays.stream double", () -> Arrays.stream(new double[] {1, 2, 3}, 0, 2));
        numbers.put("int iterate", () -> IntStream.iterate(1, x -> x + 1));
        numbers.put("int iterate until", () -> IntStream.iterate(1, x -> x < 3, x -> x + 1));
        numbers.put("int generate", () -> IntStream.generate(() -> 1));
        numbers.put("double generate", () -> DoubleStream.generate(() -> 1));
        numbers.put("int concat", () -> IntStream.concat(IntStream.range(0, 2), IntStream.range(0, 3)));
        numbers.put("int builder", () -> IntStream.builder().add(1).build());
        numbers.put("random ints", () -> new Random(1).ints());
        numbers.put("random ints 5", () -> new Random(1).ints(5));
        numbers.put("random doubles 5", () -> new Random(1).doubles(5));
        numbers.put("chars", () -> "abc".chars());
        numbers.put("codePoints", () -> "abc".codePoints());
        numbers.put("lines", () -> "a\nb".lines());
        numbers.put("bits", () -> BitSet.valueOf(new long[] {5}).stream());
        numbers.put("split", () -> java.util.regex.Pattern.compile(",").splitAsStream("a,b"));
        numbers.put("results", () -> java.util.regex.Pattern.compile("a").matcher("aba").results());
        numbers.put("tokens", () -> new Scanner("a b").tokens());
        numbers.put("reader", () -> new java.io.BufferedReader(new java.io.StringReader("a\nb")).lines());
        numbers.forEach((name, made) -> System.out.println(name + " = " + tell(made)));
    }
}
