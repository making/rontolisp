import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import java.util.regex.*;
import java.util.stream.*;

public class Rest {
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
    static void tell(String name, Supplier<? extends BaseStream<?, ?>> made) {
        for (int kind = 0; kind < 2; kind++) {
            BaseStream<?, ?> stream = made.get();
            if (kind == 1) {
                stream = stream instanceof Stream<?> s ? s.peek(x -> { }) : stream instanceof IntStream i ? i.peek(x -> { })
                        : stream instanceof LongStream l ? l.peek(x -> { }) : ((DoubleStream) stream).peek(x -> { });
            }
            Spliterator<?> s = stream.spliterator();
            StringBuilder line = new StringBuilder(name + (kind == 1 ? " peek" : "") + " = " + named(s.characteristics()) + "/" + s.estimateSize());
            List<Object> taken = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                line.append(' ').append(s.tryAdvance(taken::add)).append(' ').append(s.estimateSize());
            }
            System.out.println(line);
        }
    }
    public static void main(String[] args) throws IOException {
        Path dir = Files.createTempDirectory("marks");
        Path file = dir.resolve("a.txt");
        Files.writeString(file, "one\ntwo\nthree\n");
        Map<String, Integer> weak = new WeakHashMap<>();
        String key = "k1", other = "k2";
        weak.put(key, 1);
        weak.put(other, 2);
        tell("chars", () -> "abc".chars());
        tell("codePoints", () -> "abc".codePoints());
        tell("builder chars", () -> new StringBuilder("abc").chars());
        tell("builder codePoints", () -> new StringBuilder("abc").codePoints());
        tell("lines", () -> "a\nbcd\n\ne".lines());
        tell("empty lines", () -> "".lines());
        tell("bits", () -> BitSet.valueOf(new long[] {5}).stream());
        tell("split", () -> Pattern.compile(",").splitAsStream("a,b"));
        tell("results", () -> Pattern.compile("a").matcher("aba").results());
        tell("tokens", () -> new Scanner("a b c").tokens());
        tell("findAll", () -> new Scanner("a b c").findAll("[a-c]"));
        tell("reader", () -> new BufferedReader(new StringReader("a\nb")).lines());
        tell("list", () -> { try { return Files.list(dir); } catch (IOException e) { throw new UncheckedIOException(e); } });
        tell("walk", () -> { try { return Files.walk(dir); } catch (IOException e) { throw new UncheckedIOException(e); } });
        tell("find", () -> { try { return Files.find(dir, 2, (p, a) -> true); } catch (IOException e) { throw new UncheckedIOException(e); } });
        tell("file lines", () -> { try { return Files.lines(file); } catch (IOException e) { throw new UncheckedIOException(e); } });
        tell("weak keys", () -> weak.keySet().stream());
        tell("weak values", () -> weak.values().stream());
        tell("weak entries", () -> weak.entrySet().stream());
        tell("longs", () -> new Random(3).longs(4));
        tell("doubles", () -> new Random(3).doubles());
        tell("ints between", () -> new Random(3).ints(4, 1, 5));
        tell("concurrent keys", () -> new ConcurrentHashMap<>(Map.of(1, 2)).keySet().stream());
        tell("concurrent values", () -> new ConcurrentHashMap<>(Map.of(1, 2)).values().stream());
        tell("concurrent entries", () -> new ConcurrentHashMap<>(Map.of(1, 2)).entrySet().stream());
        tell("blocking", () -> new LinkedBlockingQueue<>(List.of(1, 2)).stream());
        tell("array blocking", () -> new ArrayBlockingQueue<>(3, false, List.of(1, 2)).stream());
        tell("priority blocking", () -> new PriorityBlockingQueue<>(List.of(1, 2)).stream());
        tell("blocking deque", () -> new LinkedBlockingDeque<>(List.of(1, 2)).stream());
        tell("concurrent deque", () -> new ConcurrentLinkedDeque<>(List.of(1, 2)).stream());
        tell("transfer", () -> new LinkedTransferQueue<>(List.of(1, 2)).stream());
        tell("delay", () -> new DelayQueue<>().stream());
        tell("copy set", () -> new CopyOnWriteArraySet<>(List.of(1, 2)).stream());
        tell("linked entries", () -> new LinkedHashMap<>(Map.of(1, 2)).entrySet().stream());
        tell("sequenced", () -> new LinkedHashMap<>(Map.of(1, 2)).sequencedKeySet().reversed().stream());
        tell("synchronized", () -> Collections.synchronizedList(new ArrayList<>(List.of(1, 2))).stream());
        tell("synchronized set", () -> Collections.synchronizedSet(new HashSet<>(List.of(1, 2))).stream());
        tell("unmodifiable set", () -> Collections.unmodifiableSet(new HashSet<>(List.of(1, 2))).stream());
        tell("map entries", () -> Map.of(1, 2).entrySet().stream());
        tell("ofEntries", () -> Map.of(1, 2, 3, 4).values().stream());
        tell("enum set", () -> EnumSet.allOf(TimeUnit.class).stream());
        tell("enum map", () -> new EnumMap<>(Map.of(TimeUnit.DAYS, 1)).keySet().stream());
        tell("properties", () -> { Properties p = new Properties(); p.setProperty("a", "b"); return p.keySet().stream(); });
        tell("vector", () -> new Vector<>(List.of(1, 2)).stream());
        tell("stack", () -> { Stack<Integer> s = new Stack<>(); s.push(1); return s.stream(); });
        tell("hashtable", () -> new Hashtable<>(Map.of(1, 2)).keySet().stream());
        tell("singleton", () -> Collections.singleton(1).stream());
        tell("singletonList", () -> Collections.singletonList(1).stream());
        tell("identity", () -> new IdentityHashMap<>(Map.of(1, 2)).keySet().stream());
        tell("abstract list", () -> new AbstractList<Integer>() { public Integer get(int i) { return i; } public int size() { return 3; } }.stream());
        tell("abstract set", () -> new AbstractSet<Integer>() { public Iterator<Integer> iterator() { return List.of(1, 2).iterator(); } public int size() { return 2; } }.stream());
        // a collection's own spliterator
        class Own extends ArrayList<Integer> {
            Own() { super(List.of(1, 2, 3)); }
            @Override public Spliterator<Integer> spliterator() { System.out.print("asked "); return List.of(7, 8).spliterator(); }
        }
        System.out.println(new Own().stream().map(x -> x + 1).toList());
        tell("own", () -> new Own().stream());
    }
}
