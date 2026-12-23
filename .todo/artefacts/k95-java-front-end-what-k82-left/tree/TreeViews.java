import java.util.*;
import java.util.function.*;

// Every member of a TreeMap, of its views and of a TreeSet over the same twelve keys: the pairs
// the comparator is asked about, one member a line.
public class TreeViews {

    static StringBuilder text = new StringBuilder();

    static int by(int x, int y) {
        text.append(' ').append(x).append(':').append(y);
        return Integer.compare(x, y);
    }

    interface Act<T> {
        Object on(T t);
    }

    static TreeMap<Integer, Integer> tree() {
        TreeMap<Integer, Integer> m = new TreeMap<>(TreeViews::by);
        int[] keys = {50, 20, 80, 10, 30, 70, 90, 25, 35, 60, 75, 95};
        for (int k : keys) {
            m.put(k, k + 1);
        }
        return m;
    }

    static <T> void ask(String what, Supplier<T> make, Act<T> act) {
        T t = make.get();
        text.setLength(0);
        String said;
        try {
            said = String.valueOf(act.on(t));
        }
        catch (RuntimeException e) {
            said = e.getClass().getSimpleName() + " " + e.getMessage();
        }
        System.out.println(what + " = " + said + " |" + text);
    }

    static Object walk(Iterator<?> it) {
        StringBuilder b = new StringBuilder();
        while (it.hasNext()) {
            b.append(it.next()).append(' ');
        }
        return b;
    }

    static void map(String name, Supplier<NavigableMap<Integer, Integer>> make, int in, int absent, int out) {
        ask(name + ".size", make, m -> m.size());
        ask(name + ".isEmpty", make, m -> m.isEmpty());
        for (int k : new int[] {in, absent, out}) {
            ask(name + ".get " + k, make, m -> m.get(k));
            ask(name + ".containsKey " + k, make, m -> m.containsKey(k));
            ask(name + ".getOrDefault " + k, make, m -> m.getOrDefault(k, 7));
            ask(name + ".put " + k, make, m -> m.put(k, 1));
            ask(name + ".putIfAbsent " + k, make, m -> m.putIfAbsent(k, 1));
            ask(name + ".remove " + k, make, m -> m.remove(k));
            ask(name + ".remove2 " + k, make, m -> m.remove(k, k + 1));
            ask(name + ".remove2 other " + k, make, m -> m.remove(k, k));
            ask(name + ".replace " + k, make, m -> m.replace(k, 3));
            ask(name + ".replace3 " + k, make, m -> m.replace(k, k + 1, 3));
            ask(name + ".computeIfAbsent " + k, make, m -> m.computeIfAbsent(k, x -> 4));
            ask(name + ".computeIfAbsent null " + k, make, m -> m.computeIfAbsent(k, x -> null));
            ask(name + ".computeIfPresent " + k, make, m -> m.computeIfPresent(k, (x, y) -> 5));
            ask(name + ".computeIfPresent null " + k, make, m -> m.computeIfPresent(k, (x, y) -> null));
            ask(name + ".compute " + k, make, m -> m.compute(k, (x, y) -> 6));
            ask(name + ".compute null " + k, make, m -> m.compute(k, (x, y) -> null));
            ask(name + ".merge " + k, make, m -> m.merge(k, 1, (x, y) -> x + y));
            ask(name + ".merge null " + k, make, m -> m.merge(k, 1, (x, y) -> null));
            ask(name + ".lowerKey " + k, make, m -> m.lowerKey(k));
            ask(name + ".floorKey " + k, make, m -> m.floorKey(k));
            ask(name + ".ceilingKey " + k, make, m -> m.ceilingKey(k));
            ask(name + ".higherKey " + k, make, m -> m.higherKey(k));
            ask(name + ".floorEntry " + k, make, m -> m.floorEntry(k));
            ask(name + ".keySet.contains " + k, make, m -> m.keySet().contains(k));
            ask(name + ".keySet.remove " + k, make, m -> m.keySet().remove(k));
            ask(name + ".keySet.floor " + k, make, m -> m.navigableKeySet().floor(k));
            ask(name + ".entrySet.contains " + k, make, m -> m.entrySet().contains(new AbstractMap.SimpleEntry<>(k, k + 1)));
            ask(name + ".entrySet.remove " + k, make, m -> m.entrySet().remove(new AbstractMap.SimpleEntry<>(k, k + 1)));
            ask(name + ".values.contains " + k, make, m -> m.values().contains(k + 1));
            ask(name + ".values.remove " + k, make, m -> m.values().remove(k + 1));
            ask(name + ".containsValue " + k, make, m -> m.containsValue(k + 1));
            ask(name + ".headMap " + k, make, m -> m.headMap(k).keySet());
            ask(name + ".headMap+ " + k, make, m -> m.headMap(k, true).keySet());
            ask(name + ".tailMap " + k, make, m -> m.tailMap(k).keySet());
            ask(name + ".tailMap- " + k, make, m -> m.tailMap(k, false).keySet());
            ask(name + ".subMap " + k, make, m -> m.subMap(k, k).keySet());
            ask(name + ".subMap+ " + k, make, m -> m.subMap(k, true, k, true).keySet());
        }
        ask(name + ".firstKey", make, m -> m.firstKey());
        ask(name + ".lastKey", make, m -> m.lastKey());
        ask(name + ".firstEntry", make, m -> m.firstEntry());
        ask(name + ".lastEntry", make, m -> m.lastEntry());
        ask(name + ".pollFirstEntry", make, m -> m.pollFirstEntry());
        ask(name + ".pollLastEntry", make, m -> m.pollLastEntry());
        ask(name + ".keySet", make, m -> walk(m.keySet().iterator()));
        ask(name + ".keySet.size", make, m -> m.keySet().size());
        ask(name + ".keySet.isEmpty", make, m -> m.keySet().isEmpty());
        ask(name + ".keySet.first", make, m -> m.navigableKeySet().first());
        ask(name + ".keySet.last", make, m -> m.navigableKeySet().last());
        ask(name + ".keySet.pollFirst", make, m -> m.navigableKeySet().pollFirst());
        ask(name + ".keySet.descendingIterator", make, m -> walk(m.navigableKeySet().descendingIterator()));
        ask(name + ".keySet.descendingSet", make, m -> m.navigableKeySet().descendingSet());
        ask(name + ".descendingKeySet", make, m -> walk(m.descendingKeySet().iterator()));
        ask(name + ".descendingMap", make, m -> m.descendingMap());
        ask(name + ".descendingMap.descendingMap", make, m -> m.descendingMap().descendingMap());
        ask(name + ".values", make, m -> walk(m.values().iterator()));
        ask(name + ".values.size", make, m -> m.values().size());
        ask(name + ".values.isEmpty", make, m -> m.values().isEmpty());
        ask(name + ".entrySet", make, m -> walk(m.entrySet().iterator()));
        ask(name + ".entrySet.size", make, m -> m.entrySet().size());
        ask(name + ".entrySet.isEmpty", make, m -> m.entrySet().isEmpty());
        ask(name + ".forEach", make, m -> {
            int[] sum = {0};
            m.forEach((k, v) -> sum[0] += v);
            return sum[0];
        });
        ask(name + ".replaceAll", make, m -> {
            m.replaceAll((k, v) -> v + 1);
            return "done";
        });
        ask(name + ".toString", make, m -> m.toString());
        ask(name + ".hashCode", make, m -> m.hashCode());
        ask(name + ".equals", make, m -> m.equals(new HashMap<>(Map.of(1, 2))) + " " + m.equals(m));
        ask(name + ".equals same", make, m -> m.equals(new HashMap<>(m)));
        ask(name + ".putAll", make, m -> {
            m.putAll(new LinkedHashMap<>(Map.of(in, 2)));
            return m.size();
        });
        ask(name + ".clear", make, m -> {
            m.clear();
            return m.size();
        });
        ask(name + ".keySet.clear", make, m -> {
            m.keySet().clear();
            return m.size();
        });
        ask(name + ".keySet.retainAll", make, m -> m.keySet().retainAll(List.of(in)));
        ask(name + ".keySet.removeAll", make, m -> m.keySet().removeAll(List.of(in)));
        ask(name + ".keySet.removeIf", make, m -> m.keySet().removeIf(k -> k == in));
        ask(name + ".iterator remove", make, m -> {
            Iterator<Integer> i = m.keySet().iterator();
            i.next();
            i.remove();
            return m.size();
        });
    }

    static void set(String name, Supplier<NavigableSet<Integer>> make, int in, int absent, int out) {
        ask(name + ".size", make, s -> s.size());
        ask(name + ".isEmpty", make, s -> s.isEmpty());
        for (int k : new int[] {in, absent, out}) {
            ask(name + ".contains " + k, make, s -> s.contains(k));
            ask(name + ".add " + k, make, s -> s.add(k));
            ask(name + ".remove " + k, make, s -> s.remove(k));
            ask(name + ".lower " + k, make, s -> s.lower(k));
            ask(name + ".floor " + k, make, s -> s.floor(k));
            ask(name + ".ceiling " + k, make, s -> s.ceiling(k));
            ask(name + ".higher " + k, make, s -> s.higher(k));
            ask(name + ".headSet " + k, make, s -> s.headSet(k));
            ask(name + ".tailSet " + k, make, s -> s.tailSet(k));
            ask(name + ".subSet " + k, make, s -> s.subSet(k, true, k, true));
        }
        ask(name + ".first", make, s -> s.first());
        ask(name + ".last", make, s -> s.last());
        ask(name + ".getFirst", make, s -> s.getFirst());
        ask(name + ".pollFirst", make, s -> s.pollFirst());
        ask(name + ".pollLast", make, s -> s.pollLast());
        ask(name + ".walk", make, s -> walk(s.iterator()));
        ask(name + ".descendingIterator", make, s -> walk(s.descendingIterator()));
        ask(name + ".descendingSet", make, s -> s.descendingSet());
        ask(name + ".reversed", make, s -> s.reversed());
        ask(name + ".toString", make, s -> s.toString());
        ask(name + ".hashCode", make, s -> s.hashCode());
        ask(name + ".equals", make, s -> s.equals(Set.of(1)) + " " + s.equals(new HashSet<>(s)));
        ask(name + ".containsAll", make, s -> s.containsAll(List.of(in, absent)));
        ask(name + ".addAll", make, s -> s.addAll(List.of(in)));
        ask(name + ".addAll sorted", make, s -> s.addAll(new TreeSet<>(List.of(in))));
        ask(name + ".retainAll", make, s -> s.retainAll(List.of(in)));
        ask(name + ".removeAll", make, s -> s.removeAll(List.of(in, absent)));
        ask(name + ".removeAll many", make, s -> s.removeAll(List.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, in)));
        ask(name + ".removeIf", make, s -> s.removeIf(k -> k == in));
        ask(name + ".clear", make, s -> {
            s.clear();
            return s.size();
        });
        ask(name + ".stream", make, s -> s.stream().sorted().count() + " " + s.stream().map(x -> x + 1).toList());
    }

    public static void main(String[] args) {
        map("tree", () -> tree(), 30, 33, 99);
        map("empty", () -> new TreeMap<>(TreeViews::by), 30, 33, 99);
        map("head", () -> tree().headMap(60, false), 30, 33, 99);
        map("head+", () -> tree().headMap(60, true), 60, 33, 99);
        map("tail", () -> tree().tailMap(30, true), 60, 33, 10);
        map("tail-", () -> tree().tailMap(30, false), 60, 33, 30);
        map("sub", () -> tree().subMap(20, true, 80, false), 30, 33, 99);
        map("sub-", () -> tree().subMap(21, false, 79, true), 30, 33, 5);
        map("none", () -> tree().subMap(36, true, 37, false), 36, 36, 5);
        map("down", () -> tree().descendingMap(), 30, 33, 99);
        map("down head", () -> tree().descendingMap().headMap(30, true), 60, 33, 5);
        map("down sub", () -> tree().descendingMap().subMap(80, false, 20, true), 60, 33, 5);
        map("sub down", () -> tree().subMap(20, true, 80, false).descendingMap(), 60, 33, 5);
        map("sub sub", () -> tree().subMap(20, true, 80, false).subMap(25, true, 70, true), 60, 33, 5);
        set("set", () -> new TreeSet<>(tree().navigableKeySet()), 30, 33, 99);
        set("headSet", () -> new TreeSet<>(tree().navigableKeySet()).headSet(60, true), 30, 33, 99);
        set("tailSet", () -> new TreeSet<>(tree().navigableKeySet()).tailSet(30, true), 60, 33, 10);
        set("subSet", () -> new TreeSet<>(tree().navigableKeySet()).subSet(20, true, 80, false), 60, 33, 10);
        set("downSet", () -> new TreeSet<>(tree().navigableKeySet()).descendingSet(), 60, 33, 99);
    }
}
