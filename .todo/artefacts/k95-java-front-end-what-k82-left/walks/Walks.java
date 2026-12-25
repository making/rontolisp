import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
public class Walks {
    // every collection's iterator while the collection changes under it
    static int next(int[] r, int bound) { r[0] = r[0] * 1103515245 + 12345; return ((r[0] >>> 16) & 0x7fff) % bound; }
    enum E { A, B, C, D, E, F, G, H }
    record Kind(String name, Supplier<Object> make, BiFunction<Object, Integer, Iterator<?>> walk) { }
    static Iterator<?> of(Object c, int way) {
        if (c instanceof Map<?, ?> m) {
            if (m instanceof NavigableMap<?, ?> n && way >= 3) {
                return switch (way) { case 3 -> n.descendingMap().keySet().iterator(); case 4 -> n.descendingKeySet().iterator(); default -> n.navigableKeySet().iterator(); };
            }
            return switch (way % 3) { case 0 -> m.keySet().iterator(); case 1 -> m.values().iterator(); default -> m.entrySet().iterator(); };
        }
        if (c instanceof Deque<?> d && way >= 3) return d.descendingIterator();
        if (c instanceof NavigableSet<?> n && way >= 3) return n.descendingIterator();
        if (c instanceof List<?> l && way >= 3) return l.listIterator();
        return ((Collection<?>) c).iterator();
    }
    static void add(Object c, int k) {
        if (c instanceof EnumMap<?, ?>) { @SuppressWarnings("unchecked") Map<E, String> m = (Map<E, String>) c; m.put(E.values()[k % 8], "v" + k); }
        else if (c instanceof EnumSet<?>) { @SuppressWarnings("unchecked") Set<E> m = (Set<E>) c; m.add(E.values()[k % 8]); }
        else if (c instanceof Map<?, ?>) { @SuppressWarnings("unchecked") Map<Integer, String> m = (Map<Integer, String>) c; m.put(k, "v" + k); }
        else { @SuppressWarnings("unchecked") Collection<Integer> m = (Collection<Integer>) c; m.add(k); }
    }
    static void remove(Object c, int k) {
        Object key = c instanceof EnumMap<?, ?> || c instanceof EnumSet<?> ? E.values()[k % 8] : (Object) k;
        if (c instanceof Map<?, ?> m) m.remove(key); else ((Collection<?>) c).remove(key);
    }
    static int size(Object c) { return c instanceof Map<?, ?> m ? m.size() : ((Collection<?>) c).size(); }
    static void clear(Object c) { if (c instanceof Map<?, ?> m) m.clear(); else ((Collection<?>) c).clear(); }
    public static void main(String[] args) {
        Map<String, Supplier<Object>> kinds = new LinkedHashMap<>();
        kinds.put("ArrayList", ArrayList::new); kinds.put("LinkedList", LinkedList::new); kinds.put("Vector", Vector::new); kinds.put("ArrayDeque", ArrayDeque::new);
        kinds.put("PriorityQueue", PriorityQueue::new); kinds.put("HashSet", HashSet::new); kinds.put("LinkedHashSet", LinkedHashSet::new); kinds.put("TreeSet", TreeSet::new);
        kinds.put("HashMap", HashMap::new); kinds.put("LinkedHashMap", LinkedHashMap::new); kinds.put("access", () -> new LinkedHashMap<Integer, String>(16, 0.75f, true)); kinds.put("TreeMap", TreeMap::new);
        kinds.put("TreeSub", () -> new TreeMap<Integer, String>().subMap(-5, 100)); kinds.put("EnumMap", () -> new EnumMap<E, String>(E.class)); kinds.put("EnumSet", () -> EnumSet.noneOf(E.class));
        kinds.put("COW", CopyOnWriteArrayList::new); kinds.put("COWSet", CopyOnWriteArraySet::new); kinds.put("CHM", ConcurrentHashMap::new); kinds.put("Skip", ConcurrentSkipListMap::new); kinds.put("SkipSet", ConcurrentSkipListSet::new);
        kinds.put("LBD", LinkedBlockingDeque::new); kinds.put("CLQ", ConcurrentLinkedQueue::new); kinds.put("CLD", ConcurrentLinkedDeque::new); kinds.put("LBQ", LinkedBlockingQueue::new); kinds.put("ABQ", () -> new ArrayBlockingQueue<Integer>(100)); kinds.put("Stack", Stack::new);
        kinds.put("SubList", () -> new ArrayList<>(List.of(1, 2)).subList(1, 2)); kinds.put("Sync", () -> Collections.synchronizedList(new ArrayList<Integer>())); kinds.put("Checked", () -> new LinkedList<Integer>().subList(0, 0));
        for (var kind : kinds.entrySet()) {
            for (int seed = 0; seed < 36; seed++) {
                int[] r = {seed * 7919 + 13};
                Object h = kind.getValue().get();
                int n = seed % 7;
                for (int i = 0; i < n; i++) add(h, next(r, 40));
                int way = seed % 6;
                StringBuilder out = new StringBuilder(kind.getKey() + " s" + seed + " w" + way + " " + h + ":");
                Iterator<?> it;
                try { it = of(h, way); } catch (RuntimeException x) { System.out.println(out + " " + x); continue; }
                int steps = 0;
                while (steps++ < 30) {
                    if (next(r, 4) != 0) out.append(it.hasNext() ? "+" : "-");
                    try { out.append(it.next()); }
                    catch (RuntimeException x) { out.append(x.getClass().getSimpleName()).append(x.getMessage()); if (next(r, 2) == 0) break; }
                    switch (next(r, 12)) {
                        case 0 -> { int k = next(r, 40); remove(h, k); out.append("R" + k); }
                        case 1 -> { int k = next(r, 40); add(h, k); out.append("a" + k); }
                        case 2 -> { if (next(r, 4) == 0) { clear(h); out.append("C"); } }
                        case 3, 4 -> { try { it.remove(); out.append("I"); } catch (RuntimeException x) { out.append("I" + x.getClass().getSimpleName()).append(x.getMessage()); } }
                        case 5 -> { if (it instanceof ListIterator<?> l) { try { out.append("P" + l.hasPrevious() + l.previousIndex() + l.previous()); } catch (RuntimeException x) { out.append("P" + x.getClass().getSimpleName()).append(x.getMessage()); } } }
                        case 6 -> { if (next(r, 3) == 0) { out.append("F"); try { it.forEachRemaining(x -> out.append(x).append(',')); } catch (RuntimeException x) { out.append(x.getClass().getSimpleName()).append(x.getMessage()); } } }
                        case 7 -> { if (it instanceof ListIterator<?> l) { @SuppressWarnings("unchecked") ListIterator<Object> w = (ListIterator<Object>) l; try { w.add(55); out.append("A"); } catch (RuntimeException x) { out.append("A" + x.getClass().getSimpleName()).append(x.getMessage()); } } }
                        case 8 -> { if (it instanceof ListIterator<?> l) { @SuppressWarnings("unchecked") ListIterator<Object> w = (ListIterator<Object>) l; try { w.set(66); out.append("S"); } catch (RuntimeException x) { out.append("S" + x.getClass().getSimpleName()).append(x.getMessage()); } } }
                        default -> { }
                    }
                    out.append(' ');
                }
                String after;
                try { after = h.toString(); } catch (RuntimeException x) { after = x.toString(); }
                System.out.println(out + " " + after);
            }
        }
    }
}
