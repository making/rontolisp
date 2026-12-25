import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;

// What each map answers a member of functions given a null in a function's or a value's
// place, for a key it holds and one it does not: the class thrown and its message.
public class MapNulls {
    enum Color { RED, GREEN }

    static String tried(Supplier<Object> body) {
        try {
            return String.valueOf(body.get());
        }
        catch (RuntimeException e) {
            String name = e.getClass().getName();
            return name.substring(name.lastIndexOf('.') + 1) + (e.getMessage() == null ? "" : "(" + e.getMessage() + ")");
        }
    }

    static <K> void ask(String name, Supplier<Map<K, String>> made, K held, K absent) {
        BiFunction<String, String, String> join = (a, b) -> a + b;
        BiFunction<String, String, String> none = (a, b) -> null;
        IO.println(name + " merge: absent-null-value=" + tried(() -> made.get().merge(absent, null, join))
                + " held-null-value=" + tried(() -> made.get().merge(held, null, join))
                + " absent-null-function=" + tried(() -> made.get().merge(absent, "v", null))
                + " held-null-function=" + tried(() -> made.get().merge(held, "v", null))
                + " both=" + tried(() -> made.get().merge(absent, null, null))
                + " merged=" + tried(() -> made.get().merge(held, "w", join))
                + " removed=" + tried(() -> made.get().merge(held, "w", none))
                + " added=" + tried(() -> made.get().merge(absent, "w", none)));
        IO.println(name + " compute: absent=" + tried(() -> made.get().compute(absent, null))
                + " held=" + tried(() -> made.get().compute(held, null))
                + " ifAbsent-absent=" + tried(() -> made.get().computeIfAbsent(absent, null))
                + " ifAbsent-held=" + tried(() -> made.get().computeIfAbsent(held, null))
                + " ifPresent-absent=" + tried(() -> made.get().computeIfPresent(absent, null))
                + " ifPresent-held=" + tried(() -> made.get().computeIfPresent(held, null)));
        IO.println(name + " others: replaceAll=" + tried(() -> {
            made.get().replaceAll(null);
            return "done";
        }) + " forEach=" + tried(() -> {
            made.get().forEach(null);
            return "done";
        }) + " putIfAbsent-null=" + tried(() -> made.get().putIfAbsent(absent, null))
                + " putIfAbsent-held=" + tried(() -> made.get().putIfAbsent(held, null))
                + " replace-null=" + tried(() -> made.get().replace(held, null))
                + " replace-absent=" + tried(() -> made.get().replace(absent, null))
                + " replace3=" + tried(() -> made.get().replace(held, "a", null))
                + " getOrDefault=" + tried(() -> made.get().getOrDefault(absent, null))
                + " remove2=" + tried(() -> made.get().remove(held, null)));
    }

    static class Own extends AbstractMap<String, String> {
        private final Map<String, String> held = new HashMap<>();

        @Override
        public Set<Map.Entry<String, String>> entrySet() {
            return held.entrySet();
        }

        @Override
        public String put(String key, String value) {
            return held.put(key, value);
        }
    }

    static <M extends Map<String, String>> M with(M map) {
        map.put("k", "a");
        return map;
    }

    public static void main(String[] args) {
        ask("HashMap", () -> with(new HashMap<>()), "k", "x");
        ask("LinkedHashMap", () -> with(new LinkedHashMap<>()), "k", "x");
        ask("TreeMap", () -> with(new TreeMap<>()), "k", "x");
        ask("Hashtable", () -> with(new Hashtable<>()), "k", "x");
        ask("ConcurrentHashMap", () -> with(new ConcurrentHashMap<>()), "k", "x");
        ask("ConcurrentSkipListMap", () -> with(new ConcurrentSkipListMap<>()), "k", "x");
        ask("IdentityHashMap", () -> with(new IdentityHashMap<>()), "k", "x");
        ask("WeakHashMap", () -> with(new WeakHashMap<>()), "k", "x");
        ask("EnumMap", () -> {
            Map<Color, String> map = new EnumMap<>(Color.class);
            map.put(Color.RED, "a");
            return map;
        }, Color.RED, Color.GREEN);
        ask("Own", () -> with(new Own()), "k", "x");
        ask("synchronizedMap", () -> Collections.synchronizedMap(with(new HashMap<>())), "k", "x");
        ask("unmodifiableMap", () -> Collections.unmodifiableMap(with(new HashMap<>())), "k", "x");
        ask("emptyMap", () -> Collections.<String, String>emptyMap(), "k", "x");
        ask("singletonMap", () -> Collections.singletonMap("k", "a"), "k", "x");
        ask("Map.of", () -> Map.of("k", "a"), "k", "x");
        ask("Map.of2", () -> Map.of("k", "a", "l", "b"), "k", "x");
        ask("TreeMap.headMap", () -> with(new TreeMap<String, String>()).headMap("z"), "k", "x");
        ask("TreeMap.descendingMap", () -> with(new TreeMap<String, String>()).descendingMap(), "k", "x");
        ask("LinkedHashMap.reversed", () -> with(new LinkedHashMap<String, String>()).reversed(), "k", "x");
        ask("checkedless synchronizedSortedMap", () -> Collections.synchronizedSortedMap(with(new TreeMap<String, String>())), "k", "x");
        ask("unmodifiableSortedMap", () -> Collections.unmodifiableSortedMap(with(new TreeMap<String, String>())), "k", "x");
        ask("emptySortedMap", () -> Collections.<String, String>emptySortedMap(), "k", "x");
        Properties properties = new Properties();
        properties.put("k", "a");
        Map<Object, Object> plain = properties;
        IO.println("Properties " + tried(() -> plain.merge("x", "v", null)) + " " + tried(() -> plain.merge("x", null, (a, b) -> a))
                + " " + tried(() -> plain.compute("x", null)) + " " + tried(() -> plain.computeIfAbsent("x", null)) + " "
                + tried(() -> plain.computeIfPresent("k", null)));
    }
}
