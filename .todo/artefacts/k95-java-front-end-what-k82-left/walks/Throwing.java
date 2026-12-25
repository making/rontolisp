import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import java.util.stream.*;
public class Throwing {
    // what a collection holds after a callback of the program's threw part-way
    static class Stop extends RuntimeException { Stop(String m) { super(m); } }
    static String log = "";
    static String shown(Object o) { try { return o.toString(); } catch (RuntimeException e) { return e.getClass().getSimpleName(); } }
    static <T> T at(Object x, Object stop, T v) { log += x + " "; if (x.equals(stop)) throw new Stop("at " + x); return v; }
    static void lists(String name, Supplier<? extends Collection<Integer>> make) {
        Map<String, Consumer<Collection<Integer>>> ops = new LinkedHashMap<>();
        ops.put("removeIf", l -> l.removeIf(x -> at(x, 5, x % 2 == 1)));
        ops.put("removeIf first", l -> l.removeIf(x -> at(x, 1, true)));
        ops.put("removeIf last", l -> l.removeIf(x -> at(x, 8, x < 4)));
        ops.put("forEach", l -> l.forEach(x -> at(x, 4, 0)));
        ops.put("replaceAll", l -> { if (l instanceof List<Integer> m) m.replaceAll(x -> at(x, 4, x * 10)); });
        ops.put("removeAll", l -> l.removeAll(new AbstractCollection<Integer>() { public Iterator<Integer> iterator() { return List.of(1, 3).iterator(); } public int size() { return 2; } public boolean contains(Object o) { return at(o, 5, ((Integer) o) % 2 == 1); } }));
        ops.put("removeAll big", l -> l.removeAll(new AbstractCollection<Integer>() { public Iterator<Integer> iterator() { return Collections.nCopies(20, 1).iterator(); } public int size() { return 20; } public boolean contains(Object o) { return at(o, 5, ((Integer) o) % 2 == 1); } }));
        ops.put("retainAll", l -> l.retainAll(new AbstractCollection<Integer>() { public Iterator<Integer> iterator() { return List.of(1, 3).iterator(); } public int size() { return 2; } public boolean contains(Object o) { return at(o, 5, ((Integer) o) % 2 == 0); } }));
        ops.put("addAll", l -> l.addAll(new AbstractCollection<Integer>() { public Iterator<Integer> iterator() { return new Iterator<>() { int n = 20; public boolean hasNext() { return n < 25; } public Integer next() { return at(n, 23, n++); } }; } public int size() { return 5; } }));
        ops.put("addAll at", l -> { if (l instanceof List<Integer> m) m.addAll(2, new AbstractCollection<Integer>() { public Iterator<Integer> iterator() { return new Iterator<>() { int n = 20; public boolean hasNext() { return n < 25; } public Integer next() { return at(n, 23, n++); } }; } public int size() { return 5; } }); });
        ops.put("sort unlike", l -> { if (l instanceof List<Integer> m) m.sort((a, b) -> { throw new Stop("cmp"); }); });
        ops.put("sort", l -> { if (l instanceof List<Integer> m) m.sort(Comparator.comparing(x -> at(x, 6, -x))); });
        ops.put("toArray", l -> l.toArray(n -> { throw new Stop("array " + n); }));
        ops.put("stream", l -> l.stream().map(x -> at(x, 6, x)).toList());
        ops.put("collect", l -> l.stream().collect(Collectors.toMap(x -> x % 4, x -> at(x, 20, x))));
        ops.put("addNull", l -> l.addAll(Arrays.asList(30, null, 31)));
        ops.put("removeNull", l -> l.remove(null));
        ops.put("containsNull", l -> { System.out.print(l.contains(null) + " "); });
        ops.forEach((op, change) -> {
            Collection<Integer> l = make.get(); l.addAll(List.of(1, 2, 3, 4, 5, 6, 7, 8)); log = "";
            String end;
            try { change.accept(l); end = "ok"; } catch (RuntimeException e) { end = e.getClass().getSimpleName() + (e instanceof Stop ? " " + e.getMessage() : ""); }
            System.out.println(name + " " + op + ": " + log + end + " " + shown(l));
        });
    }
    static void maps(String name, Supplier<? extends Map<Integer, String>> make) {
        Map<String, Consumer<Map<Integer, String>>> ops = new LinkedHashMap<>();
        ops.put("replaceAll", m -> m.replaceAll((k, v) -> at(k, 3, v + v)));
        ops.put("compute", m -> m.compute(2, (k, v) -> at(k, 2, v + v)));
        ops.put("computeIfAbsent", m -> m.computeIfAbsent(9, k -> at(k, 9, "x")));
        ops.put("computeIfPresent", m -> m.computeIfPresent(2, (k, v) -> at(k, 2, v + v)));
        ops.put("merge", m -> m.merge(2, "z", (a, b) -> at(a, "b", a + b)));
        ops.put("keys removeIf", m -> m.keySet().removeIf(k -> at(k, 4, k % 2 == 1)));
        ops.put("values removeIf", m -> m.values().removeIf(k -> at(k, "c", true)));
        ops.put("entries removeIf", m -> m.entrySet().removeIf(k -> at(k.getKey(), 3, true)));
        ops.put("forEach", m -> m.forEach((k, v) -> at(k, 3, 0)));
        ops.put("putAll", m -> m.putAll(new AbstractMap<Integer, String>() { public Set<Map.Entry<Integer, String>> entrySet() { return new AbstractSet<>() { public int size() { return 3; } public Iterator<Map.Entry<Integer, String>> iterator() { return new Iterator<>() { int n = 20; public boolean hasNext() { return n < 23; } public Map.Entry<Integer, String> next() { return at(n, 22, Map.entry(n++, "p")); } }; } }; } }));
        ops.put("put null", m -> m.put(null, "n")); ops.put("put null value", m -> m.put(7, null)); ops.put("get null", m -> log += m.get(null)); ops.put("contains null", m -> log += m.containsKey(null)); ops.put("remove null", m -> log += m.remove(null)); ops.put("containsValue null", m -> log += m.containsValue(null)); ops.put("getOrDefault null", m -> log += m.getOrDefault(null, "d"));
        ops.put("merge null", m -> m.merge(2, null, (a, b) -> a)); ops.put("putIfAbsent null", m -> log += m.putIfAbsent(null, "q")); ops.put("compute null", m -> log += m.compute(null, (k, v) -> "q")); ops.put("replace null", m -> log += m.replace(2, null)); ops.put("putAll null", m -> m.putAll(null)); ops.put("setValue null", m -> m.entrySet().iterator().next().setValue(null));
        ops.forEach((op, change) -> {
            Map<Integer, String> l = make.get(); l.put(1, "a"); l.put(2, "b"); l.put(3, "c"); l.put(4, "d"); log = "";
            String end;
            try { change.accept(l); end = "ok"; } catch (RuntimeException e) { end = e.getClass().getSimpleName() + (e instanceof Stop ? " " + e.getMessage() : ""); }
            System.out.println(name + " " + op + ": " + log + " " + end + " " + shown(l));
        });
    }
    public static void main(String[] args) {
        lists("ArrayList", ArrayList::new); lists("LinkedList", LinkedList::new); lists("Vector", Vector::new); lists("SubList", () -> new ArrayList<>(List.of(7, 8)).subList(1, 1)); lists("LinkedSub", () -> new LinkedList<Integer>().subList(0, 0)); lists("COW", CopyOnWriteArrayList::new);
        lists("HashSet", HashSet::new); lists("TreeSet", TreeSet::new); lists("ArrayDeque", ArrayDeque::new); lists("PriorityQueue", PriorityQueue::new); lists("LinkedHashSet", LinkedHashSet::new); lists("COWSet", CopyOnWriteArraySet::new); lists("CLQ", ConcurrentLinkedQueue::new); lists("LBD", LinkedBlockingDeque::new); lists("Skip", ConcurrentSkipListSet::new); lists("keySet", ConcurrentHashMap::newKeySet);
        maps("HashMap", HashMap::new); maps("LinkedHashMap", LinkedHashMap::new); maps("TreeMap", TreeMap::new); maps("SubMap", () -> new TreeMap<Integer, String>().headMap(50)); maps("Descending", () -> new TreeMap<Integer, String>().descendingMap()); maps("Hashtable", Hashtable::new); maps("CHM", ConcurrentHashMap::new); maps("SkipMap", ConcurrentSkipListMap::new); maps("Weak", WeakHashMap::new); maps("Identity", IdentityHashMap::new);
    }
}
