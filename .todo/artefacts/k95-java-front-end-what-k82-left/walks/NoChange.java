import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
public class NoChange {
    // which members that change nothing an iterator refuses to go on after
    static void lists(String name, Supplier<List<Integer>> make) {
        Map<String, Consumer<List<Integer>>> ops = new LinkedHashMap<>();
        ops.put("remove absent", l -> l.remove((Object) 99)); ops.put("removeAll absent", l -> l.removeAll(List.of(99))); ops.put("removeAll none", l -> l.removeAll(List.of()));
        ops.put("retainAll all", l -> l.retainAll(List.of(1, 2, 3))); ops.put("removeIf false", l -> l.removeIf(x -> false)); ops.put("replaceAll", l -> l.replaceAll(x -> x)); ops.put("sort", l -> l.sort(null));
        ops.put("addAll none", l -> l.addAll(List.of())); ops.put("addAll at none", l -> l.addAll(1, List.of())); ops.put("set", l -> l.set(0, 1)); ops.put("Collections.sort", l -> Collections.sort(l)); ops.put("shuffle", l -> Collections.shuffle(l, new Random(1)));
        ops.put("reverse", l -> Collections.reverse(l)); ops.put("sub clear", l -> l.subList(1, 1).clear()); ops.put("sub sort", l -> l.subList(0, 2).sort(null)); ops.put("sub replaceAll", l -> l.subList(0, 2).replaceAll(x -> x)); ops.put("sub removeIf", l -> l.subList(0, 2).removeIf(x -> false));
        ops.put("add remove", l -> { l.add(5); l.remove(3); }); ops.put("ensure", l -> { if (l instanceof ArrayList<Integer> a) a.ensureCapacity(2); if (l instanceof Vector<Integer> a) a.ensureCapacity(2); });
        ops.put("ensure 100", l -> { if (l instanceof ArrayList<Integer> a) a.ensureCapacity(100); if (l instanceof Vector<Integer> a) a.ensureCapacity(100); }); ops.put("trim", l -> { if (l instanceof ArrayList<Integer> a) a.trimToSize(); if (l instanceof Vector<Integer> a) a.trimToSize(); });
        ops.put("setSize", l -> { if (l instanceof Vector<Integer> a) a.setSize(3); }); ops.put("poll", l -> { if (l instanceof LinkedList<Integer> a) { a.addFirst(0); a.pollFirst(); } }); ops.put("removeLastOccurrence", l -> { if (l instanceof LinkedList<Integer> a) a.removeLastOccurrence(99); });
        ops.put("remove throws", l -> { try { l.remove(7); } catch (IndexOutOfBoundsException e) { } }); ops.put("add throws", l -> { try { l.add(9, 7); } catch (IndexOutOfBoundsException e) { } }); ops.put("clone", l -> new ArrayList<>(l)); ops.put("stream", l -> l.stream().sorted().toList());
        ops.forEach((op, change) -> {
            List<Integer> l = make.get(); l.addAll(List.of(1, 2, 3));
            Iterator<Integer> it = l.iterator(); it.next();
            StringBuilder out = new StringBuilder(name + " " + op + ": ");
            try { change.accept(l); out.append(it.next()).append(it.next()).append(it.hasNext()); } catch (RuntimeException e) { out.append(e.getClass().getSimpleName()); }
            List<Integer> l2 = make.get(); l2.addAll(List.of(1, 2, 3)); List<Integer> sub = l2.subList(0, 2);
            try { change.accept(l2); out.append(" sub ").append(sub.size()); } catch (RuntimeException e) { out.append(" sub ").append(e.getClass().getSimpleName()); }
            System.out.println(out);
        });
        List<Integer> none = make.get(); Iterator<Integer> it = none.iterator(); none.clear();
        try { System.out.println(name + " clear none: " + it.next()); } catch (RuntimeException e) { System.out.println(name + " clear none: " + e.getClass().getSimpleName()); }
        List<Integer> l3 = make.get(); l3.addAll(List.of(1, 2, 3)); ListIterator<Integer> li = l3.listIterator(3); l3.clear();
        try { li.forEachRemaining(x -> System.out.print(x)); System.out.println(name + " remaining nothing"); } catch (RuntimeException e) { System.out.println(name + " remaining " + e.getClass().getSimpleName()); }
        l3.addAll(List.of(1, 2, 3)); li = l3.listIterator(2); l3.add(4);
        try { li.forEachRemaining(x -> System.out.print(x)); System.out.println(name + " remaining nothing"); } catch (RuntimeException e) { System.out.println(name + " remaining " + e.getClass().getSimpleName()); }
        l3.clear(); l3.addAll(List.of(1, 2, 3));
        try { l3.forEach(x -> { System.out.print(x); if (x == 2) l3.add(9); }); System.out.println(name + " forEach"); } catch (RuntimeException e) { System.out.println(name + " forEach " + e.getClass().getSimpleName()); }
        l3.clear(); l3.addAll(List.of(1, 2, 3));
        try { l3.removeIf(x -> { System.out.print(x); if (x == 2) l3.add(9); return x == 1; }); System.out.println(name + " removeIf " + l3); } catch (RuntimeException e) { System.out.println(name + " removeIf " + e.getClass().getSimpleName() + l3); }
        l3.clear(); l3.addAll(List.of(1, 2, 3));
        try { l3.replaceAll(x -> { System.out.print(x); if (x == 2) l3.add(9); return x + 1; }); System.out.println(name + " replaceAll " + l3); } catch (RuntimeException e) { System.out.println(name + " replaceAll " + e.getClass().getSimpleName() + l3); }
        l3.clear(); l3.addAll(List.of(1, 2, 3));
        try { l3.sort((a, b) -> { if (l3.size() < 9) l3.add(9); return b - a; }); System.out.println(name + " sort " + l3); } catch (RuntimeException e) { System.out.println(name + " sort " + e.getClass().getSimpleName()); }
    }
    static void maps(String name, Supplier<Map<Integer, String>> make) {
        Map<String, Consumer<Map<Integer, String>>> ops = new LinkedHashMap<>();
        ops.put("remove absent", m -> m.remove(99)); ops.put("put same", m -> m.put(2, "z")); ops.put("putIfAbsent", m -> m.putIfAbsent(2, "z")); ops.put("replace", m -> m.replace(2, "z")); ops.put("replaceAll", m -> m.replaceAll((k, v) -> v)); ops.put("computeIfAbsent held", m -> m.computeIfAbsent(2, k -> "z"));
        ops.put("computeIfAbsent null", m -> m.computeIfAbsent(9, k -> null)); ops.put("computeIfPresent", m -> m.computeIfPresent(2, (k, v) -> "z")); ops.put("computeIfPresent null", m -> m.computeIfPresent(9, (k, v) -> null)); ops.put("compute", m -> m.compute(2, (k, v) -> "z")); ops.put("compute none", m -> m.compute(9, (k, v) -> null));
        ops.put("merge", m -> m.merge(2, "z", (a, b) -> a + b)); ops.put("putAll none", m -> m.putAll(Map.of())); ops.put("keys removeAll", m -> m.keySet().removeAll(List.of(99))); ops.put("keys retainAll", m -> m.keySet().retainAll(List.of(1, 2, 3))); ops.put("values removeIf", m -> m.values().removeIf(v -> false));
        ops.put("entry setValue", m -> m.entrySet().iterator().next().setValue("z")); ops.put("get", m -> m.get(2)); ops.put("getOrDefault", m -> m.getOrDefault(1, "")); ops.put("remove put", m -> { m.remove(2); m.put(2, "b"); }); ops.put("remove k v", m -> m.remove(2, "nope"));
        ops.forEach((op, change) -> {
            Map<Integer, String> m = make.get(); m.put(1, "a"); m.put(2, "b"); m.put(3, "c");
            Iterator<Integer> it = m.keySet().iterator(); it.next();
            StringBuilder out = new StringBuilder(name + " " + op + ": ");
            try { change.accept(m); out.append(it.next()).append(it.next()).append(it.hasNext()); } catch (RuntimeException e) { out.append(e.getClass().getSimpleName()); }
            System.out.println(out);
        });
        Map<Integer, String> none = make.get(); Iterator<Integer> it = none.keySet().iterator(); none.clear();
        try { System.out.println(name + " clear none: " + it.next()); } catch (RuntimeException e) { System.out.println(name + " clear none: " + e.getClass().getSimpleName()); }
        Map<Integer, String> m = make.get(); m.put(1, "a"); m.put(2, "b"); m.put(3, "c");
        String[] did = {""};
        attempt(name + " forEach add", did, () -> m.forEach((k, v) -> { did[0] += k; if (m.size() < 9) m.put(k + 10, v); }));
        m.clear(); m.put(1, "a"); m.put(2, "b"); m.put(3, "c");
        attempt(name + " keys forEach add", did, () -> m.keySet().forEach(k -> { did[0] += k; if (k == 3) m.put(k + 10, ""); }));
        m.clear(); m.put(1, "a"); m.put(2, "b"); m.put(3, "c");
        attempt(name + " values forEach remove", did, () -> m.values().forEach(v -> { did[0] += v; m.remove(3); }));
        m.clear(); m.put(1, "a"); m.put(2, "b"); m.put(3, "c");
        attempt(name + " entries forEach remove", did, () -> m.entrySet().forEach(v -> { did[0] += v; m.remove(v.getKey()); }));
        m.clear(); m.put(1, "a"); m.put(2, "b"); m.put(3, "c");
        attempt(name + " replaceAll add", did, () -> m.replaceAll((k, v) -> { did[0] += k; if (k == 2) m.put(k + 10, v); return v + "!"; }));
        m.clear(); m.put(1, "a");
        attempt(name + " computeIfAbsent add", did, () -> m.computeIfAbsent(5, k -> { m.put(6, "x"); return "y"; }));
        m.clear(); m.put(1, "a");
        attempt(name + " compute add", did, () -> m.compute(1, (k, v) -> { m.put(6, "x"); return "y"; }));
        m.clear(); m.put(1, "a");
        attempt(name + " merge add", did, () -> m.merge(1, "q", (a, b) -> { m.put(6, "x"); return a + b; }));
        m.clear(); m.put(1, "a");
        attempt(name + " computeIfPresent remove", did, () -> m.computeIfPresent(1, (k, v) -> { m.remove(1); return "y"; }));
        m.clear(); m.put(1, "a"); m.put(2, "b"); m.put(3, "c");
        attempt(name + " values removeIf add", did, () -> m.values().removeIf(v -> { did[0] += v; if (v.equals("c")) m.put(7, "x"); return v.equals("a"); }));
        System.out.println(name + " " + m);
    }
    static void attempt(String name, String[] did, Runnable r) { did[0] = ""; String end; try { r.run(); end = "ok"; } catch (RuntimeException e) { end = e.getClass().getSimpleName(); } System.out.println(name + ": " + did[0] + " " + end); }
    public static void main(String[] args) {
        lists("ArrayList", ArrayList::new); lists("LinkedList", LinkedList::new); lists("Vector", Vector::new); lists("SubList", () -> new ArrayList<>(List.of(7, 8)).subList(1, 1)); lists("Sync", () -> Collections.synchronizedList(new ArrayList<>()));
        maps("HashMap", HashMap::new); maps("LinkedHashMap", LinkedHashMap::new); maps("Access", () -> new LinkedHashMap<>(16, 0.75f, true)); maps("TreeMap", TreeMap::new); maps("SubMap", () -> new TreeMap<Integer, String>().headMap(50)); maps("Descending", () -> new TreeMap<Integer, String>().descendingMap()); maps("Hashtable", Hashtable::new); maps("Identity", IdentityHashMap::new); maps("Weak", WeakHashMap::new);
        for (Supplier<Collection<Integer>> make : List.<Supplier<Collection<Integer>>>of(HashSet::new, LinkedHashSet::new, TreeSet::new, PriorityQueue::new, ArrayDeque::new)) {
            Map<String, Consumer<Collection<Integer>>> ops = new LinkedHashMap<>();
            ops.put("add held", c -> { if (c instanceof Set) c.add(2); }); ops.put("remove absent", c -> c.remove(99)); ops.put("removeAll absent", c -> c.removeAll(List.of(99))); ops.put("retainAll all", c -> c.retainAll(List.of(1, 2, 3))); ops.put("removeIf false", c -> c.removeIf(x -> false)); ops.put("addAll none", c -> c.addAll(List.of())); ops.put("add remove", c -> { c.add(4); c.remove(4); });
            ops.put("poll", c -> { if (c instanceof Queue<Integer> q) q.poll(); if (c instanceof TreeSet<Integer> q) q.pollFirst(); }); ops.put("pollLast", c -> { if (c instanceof Deque<Integer> q) q.pollLast(); if (c instanceof TreeSet<Integer> q) q.pollLast(); }); ops.put("add", c -> c.add(4));
            ops.forEach((op, change) -> {
                Collection<Integer> m = make.get(); m.add(1); m.add(2); m.add(3);
                Iterator<Integer> it = m.iterator(); it.next();
                StringBuilder out = new StringBuilder(m.getClass().getSimpleName() + " " + op + ": ");
                try { change.accept(m); out.append(it.next()).append(it.next()).append(it.hasNext()); } catch (RuntimeException e) { out.append(e.getClass().getSimpleName()); }
                System.out.println(out);
            });
            Collection<Integer> c = make.get(); c.add(1); c.add(2); c.add(3); String[] did = {""};
            attempt(c.getClass().getSimpleName() + " forEach add", did, () -> c.forEach(x -> { did[0] += x; if (x == 2) c.add(9); }));
            attempt(c.getClass().getSimpleName() + " forEach add last", did, () -> c.forEach(x -> { did[0] += x; if (x == 9) c.add(10); }));
            attempt(c.getClass().getSimpleName() + " removeIf add", did, () -> c.removeIf(x -> { did[0] += x; if (x == 2) c.add(11); return x == 1; }));
        }
    }
}
