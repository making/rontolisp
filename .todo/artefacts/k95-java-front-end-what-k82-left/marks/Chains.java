import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import java.util.stream.*;

// Seeded chains of stages over every kind of source: what the spliterator reports before,
// while and after its elements are taken, and in which order the stages see them.
public class Chains {

    static final Random random = new Random(20261224);

    static StringBuilder seen = new StringBuilder();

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

    static String state(Spliterator<?> s) {
        String order;
        try {
            order = s.getComparator() == null ? "null" : "cmp";
        }
        catch (IllegalStateException e) {
            order = "";
        }
        return named(s.characteristics()) + "/" + (s.estimateSize() == Long.MAX_VALUE ? "max" : "" + s.estimateSize())
                + "/" + s.getExactSizeIfKnown() + "/" + order;
    }

    static List<Integer> numbers(int n) {
        List<Integer> l = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            l.add(random.nextInt(9));
        }
        return l;
    }

    static BaseStream<?, ?> source(int kind, StringBuilder name) {
        List<Integer> l = numbers(random.nextInt(6));
        switch (kind) {
            case 0: name.append("list").append(l); return l.stream();
            case 1: name.append("set").append(l); return new HashSet<>(l).stream();
            case 2: name.append("linked").append(l); return new LinkedHashSet<>(l).stream();
            case 3: name.append("tree").append(l); return new TreeSet<>(l).stream();
            case 4: {
                name.append("reverse").append(l);
                TreeSet<Integer> t = new TreeSet<>(Comparator.reverseOrder());
                t.addAll(l);
                return t.stream();
            }
            case 5: name.append("deque").append(l); return new ArrayDeque<>(l).stream();
            case 6: name.append("array").append(l); return Arrays.stream(l.toArray(new Integer[0]));
            case 7: name.append("iterate"); return Stream.iterate(1, x -> x < 6, x -> x + 1);
            case 8: name.append("endless"); return Stream.iterate(1, x -> x + 1);
            case 9: name.append("generate"); return Stream.generate(() -> 1);
            case 10: name.append("queue").append(l); return new PriorityQueue<>(l).stream();
            case 11: name.append("concurrent").append(l); return new ConcurrentLinkedQueue<>(l).stream();
            case 12: name.append("one"); return Stream.of(4);
            case 13: name.append("none"); return Stream.<Integer>empty();
            case 14: name.append("builder").append(l); { Stream.Builder<Integer> b = Stream.builder(); l.forEach(b); return b.build(); }
            case 15: name.append("range"); return IntStream.range(0, 5);
            case 16: name.append("closed"); return IntStream.rangeClosed(2, 5);
            case 17: name.append("ints"); return IntStream.of(3, 1, 3);
            case 18: name.append("longs"); return LongStream.range(1, 4);
            case 19: name.append("doubles"); return DoubleStream.of(2, 1.5, 2);
            case 20: name.append("intiterate"); return IntStream.iterate(1, x -> x < 5, x -> x + 1);
            case 21: name.append("concat"); return Stream.concat(l.stream(), numbers(2).stream());
            case 22: name.append("concattree"); return Stream.concat(new TreeSet<>(l).stream(), numbers(2).stream().filter(x -> x > 2));
            case 23: name.append("intconcat"); return IntStream.concat(IntStream.range(0, 3), IntStream.of(1, 2).filter(x -> x > 0));
            case 24: name.append("sublist"); return new ArrayList<>(List.of(5, 6, 7, 8)).subList(1, 3).stream();
            case 25: name.append("keys").append(l); { Map<Integer, Integer> m = new HashMap<>(); l.forEach(x -> m.put(x, x)); return m.keySet().stream(); }
            case 26: name.append("values").append(l); { Map<Integer, Integer> m = new TreeMap<>(); l.forEach(x -> m.put(x, x)); return m.values().stream(); }
            case 27: name.append("head").append(l); return new TreeSet<>(l).headSet(5).stream();
            case 28: name.append("copy").append(l); return new CopyOnWriteArrayList<>(l).stream();
            case 29: name.append("set.of"); return Set.of(7).stream();
            case 30: name.append("concatsized"); return Stream.concat(Stream.of(1, 2), List.of(3).stream());
            case 31: name.append("concatset"); return Stream.concat(new HashSet<>(l).stream(), new LinkedHashSet<>(l).stream());
            case 32: name.append("closed longs"); return LongStream.rangeClosed(1, 4);
            case 33: name.append("doubleiterate"); return DoubleStream.iterate(1, x -> x < 5, x -> x + 1);
            case 34: name.append("empty ints"); return IntStream.empty();
            default: name.append("skip").append(l); return new ConcurrentSkipListSet<>(l).stream();
        }
    }

    @SuppressWarnings("unchecked")
    static BaseStream<?, ?> stage(BaseStream<?, ?> before, int kind, StringBuilder name, int at) {
        int n = random.nextInt(4);
        if (before instanceof Stream<?> any) {
            Stream<Integer> s = (Stream<Integer>) any;
            switch (kind) {
                case 0: name.append(" filter"); return s.filter(x -> x % 2 == 1);
                case 1: name.append(" map"); return s.map(x -> x + 1);
                case 2: name.append(" ints"); return s.mapToInt(x -> x);
                case 3: name.append(" flat"); return s.flatMap(x -> Stream.of(x, x));
                case 4: name.append(" multi"); return s.<Integer>mapMulti((x, c) -> { c.accept(x); });
                case 5: name.append(" distinct"); return s.distinct();
                case 6: name.append(" sorted"); return s.sorted();
                case 7: name.append(" sortedby"); return s.sorted(Comparator.reverseOrder());
                case 8: name.append(" peek"); return s.peek(x -> seen.append(at).append(':').append(x).append(' '));
                case 9: name.append(" limit").append(n); return s.limit(n);
                case 10: name.append(" skip").append(n); return s.skip(n);
                case 11: name.append(" take"); return s.takeWhile(x -> x < 6);
                case 12: name.append(" drop"); return s.dropWhile(x -> x < 3);
                case 13: name.append(" unordered"); return s.unordered();
                case 14: name.append(" parallel"); return s.parallel().sequential();
                case 15: name.append(" onClose"); return s.onClose(() -> { });
                case 16: name.append(" longs"); return s.mapToLong(x -> x);
                case 17: name.append(" doubles"); return s.mapToDouble(x -> x);
                case 18: name.append(" sorted"); return s.sorted();
                default: name.append(" gather"); return s.gather(Gatherer.<Integer, Integer>of((state, x, down) -> down.push(x)));
            }
        }
        if (before instanceof IntStream s) {
            switch (kind) {
                case 0: name.append(" filter"); return s.filter(x -> x % 2 == 1);
                case 1: name.append(" map"); return s.map(x -> x + 1);
                case 2: name.append(" boxed"); return s.boxed();
                case 3: name.append(" flat"); return s.flatMap(x -> IntStream.of(x, x));
                case 4: name.append(" multi"); return s.mapMulti((x, c) -> { c.accept(x); });
                case 5: name.append(" distinct"); return s.distinct();
                case 6: case 18: name.append(" sorted"); return s.sorted();
                case 7: name.append(" long"); return s.asLongStream();
                case 8: name.append(" peek"); return s.peek(x -> seen.append(at).append(':').append(x).append(' '));
                case 9: name.append(" limit").append(n); return s.limit(n);
                case 10: name.append(" skip").append(n); return s.skip(n);
                case 11: name.append(" take"); return s.takeWhile(x -> x < 6);
                case 12: name.append(" drop"); return s.dropWhile(x -> x < 3);
                case 13: name.append(" unordered"); return s.unordered();
                case 14: name.append(" double"); return s.asDoubleStream();
                case 15: name.append(" longs"); return s.mapToLong(x -> x);
                case 16: name.append(" doubles"); return s.mapToDouble(x -> x);
                default: name.append(" obj"); return s.mapToObj(x -> x);
            }
        }
        if (before instanceof LongStream s) {
            switch (kind) {
                case 0: name.append(" filter"); return s.filter(x -> x % 2 == 1);
                case 1: name.append(" map"); return s.map(x -> x + 1);
                case 2: name.append(" objects"); return s.mapToObj(x -> (int) x);
                case 3: name.append(" flat"); return s.flatMap(x -> LongStream.of(x, x));
                case 4: name.append(" multi"); return s.mapMulti((x, c) -> { c.accept(x); });
                case 5: name.append(" distinct"); return s.distinct();
                case 6: case 18: name.append(" sorted"); return s.sorted();
                case 7: name.append(" double"); return s.asDoubleStream();
                case 8: name.append(" peek"); return s.peek(x -> seen.append(at).append(':').append(x).append(' '));
                case 9: name.append(" limit").append(n); return s.limit(n);
                case 10: name.append(" skip").append(n); return s.skip(n);
                case 11: name.append(" take"); return s.takeWhile(x -> x < 6);
                case 12: name.append(" drop"); return s.dropWhile(x -> x < 3);
                case 13: name.append(" unordered"); return s.unordered();
                case 14: name.append(" ints"); return s.mapToInt(x -> (int) x);
                default: name.append(" doubles"); return s.mapToDouble(x -> x);
            }
        }
        DoubleStream s = (DoubleStream) before;
        switch (kind) {
            case 0: name.append(" filter"); return s.filter(x -> x > 1);
            case 1: name.append(" map"); return s.map(x -> x + 1);
            case 2: name.append(" objects"); return s.mapToObj(x -> (int) x);
            case 3: name.append(" flat"); return s.flatMap(x -> DoubleStream.of(x, x));
            case 4: name.append(" multi"); return s.mapMulti((x, c) -> { c.accept(x); });
            case 5: name.append(" distinct"); return s.distinct();
            case 6: case 18: name.append(" sorted"); return s.sorted();
            case 8: name.append(" peek"); return s.peek(x -> seen.append(at).append(':').append((int) x).append(' '));
            case 9: name.append(" limit").append(n); return s.limit(n);
            case 10: name.append(" skip").append(n); return s.skip(n);
            case 11: name.append(" take"); return s.takeWhile(x -> x < 6);
            case 12: name.append(" drop"); return s.dropWhile(x -> x < 3);
            case 13: name.append(" unordered"); return s.unordered();
            case 14: name.append(" ints"); return s.mapToInt(x -> (int) x);
            default: name.append(" longs"); return s.mapToLong(x -> (long) x);
        }
    }

    public static void main(String[] args) {
        for (int round = 0; round < 3000; round++) {
            StringBuilder name = new StringBuilder();
            BaseStream<?, ?> stream = source(round % 36, name);
            boolean endless = name.indexOf("endless") == 0 || name.indexOf("generate") == 0;
            int stages = random.nextInt(6);
            for (int i = 0; i < stages; i++) {
                int kind = random.nextInt(20);
                if (endless && (kind == 0 || kind == 6 || kind == 7 || kind == 18 || kind == 5 || kind == 11 || kind == 12)) {
                    continue;
                }
                stream = stage(stream, kind, name, i);
            }
            seen = new StringBuilder();
            Spliterator<?> s = stream.spliterator();
            StringBuilder line = new StringBuilder(state(s));
            List<Object> taken = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                boolean more = s.tryAdvance(taken::add);
                line.append(' ').append(more).append(' ').append(state(s));
                if (!more) {
                    break;
                }
            }
            if (!endless) {
                s.forEachRemaining(taken::add);
                line.append(" end ").append(state(s));
            }
            System.out.println(name + " = " + line + " " + taken + " " + seen);
        }
    }
}
