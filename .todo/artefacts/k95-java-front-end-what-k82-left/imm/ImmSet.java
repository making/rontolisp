import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import java.util.stream.*;

public class ImmSet {

    interface Act {
        Object run() throws Exception;
    }

    static void ask(String what, Act act) {
        String said;
        try {
            Object o = act.run();
            said = String.valueOf(o);
        }
        catch (Throwable t) {
            said = t.getClass().getName() + ": " + t.getMessage() + (t.getCause() == null ? "" : " / " + t.getCause());
        }
        System.out.println(what + " -> " + said);
    }

    static <T> void coll(String name, Supplier<Collection<T>> make, T present, T absent) {
        ask(name + ".contains(null)", () -> make.get().contains(null));
        ask(name + ".contains(present)", () -> make.get().contains(present));
        ask(name + ".containsAll([null])", () -> make.get().containsAll(Arrays.asList((Object) null)));
        ask(name + ".containsAll([])", () -> make.get().containsAll(new ArrayList<>()));
        ask(name + ".containsAll(null)", () -> make.get().containsAll(null));
        ask(name + ".remove(null)", () -> make.get().remove(null));
        ask(name + ".remove(absent)", () -> make.get().remove(absent));
        ask(name + ".remove(present)", () -> make.get().remove(present));
        ask(name + ".removeIf(false)", () -> make.get().removeIf(x -> false));
        ask(name + ".removeIf(true)", () -> make.get().removeIf(x -> true));
        ask(name + ".removeIf(null)", () -> make.get().removeIf(null));
        ask(name + ".removeAll([])", () -> make.get().removeAll(new ArrayList<>()));
        ask(name + ".removeAll([absent])", () -> make.get().removeAll(new ArrayList<>(Arrays.asList(absent))));
        ask(name + ".removeAll([present])", () -> make.get().removeAll(new ArrayList<>(Arrays.asList(present))));
        ask(name + ".retainAll([])", () -> make.get().retainAll(new ArrayList<>()));
        ask(name + ".retainAll(all)", () -> make.get().retainAll(new ArrayList<>(make.get())));
        ask(name + ".clear()", () -> {
            make.get().clear();
            return "done";
        });
        ask(name + ".add", () -> make.get().add(present));
        ask(name + ".addAll([])", () -> make.get().addAll(new ArrayList<>()));
        ask(name + ".addAll([absent])", () -> make.get().addAll(Arrays.asList(absent)));
        ask(name + ".iterator past", () -> {
            Iterator<T> i = make.get().iterator();
            while (i.hasNext()) {
                i.next();
            }
            return i.next();
        });
        ask(name + ".iterator remove before", () -> {
            make.get().iterator().remove();
            return "done";
        });
        ask(name + ".iterator remove after", () -> {
            Iterator<T> i = make.get().iterator();
            i.next();
            i.remove();
            return "done";
        });
        ask(name + ".equals", () -> make.get().equals(null) + " " + make.get().equals(make.get()));
        ask(name + ".toString", () -> make.get().size() == 1 ? make.get().toString() : "");
    }

    static void map(String name, Supplier<Map<String, Integer>> make) {
        ask(name + ".get(null)", () -> make.get().get(null));
        ask(name + ".containsKey(null)", () -> make.get().containsKey(null));
        ask(name + ".containsValue(null)", () -> make.get().containsValue(null));
        ask(name + ".getOrDefault(null)", () -> make.get().getOrDefault(null, 7));
        ask(name + ".getOrDefault(zz)", () -> make.get().getOrDefault("zz", null));
        ask(name + ".remove(null)", () -> make.get().remove(null));
        ask(name + ".remove(absent)", () -> make.get().remove("absent"));
        ask(name + ".remove(absent, 1)", () -> make.get().remove("absent", 1));
        ask(name + ".put", () -> make.get().put("a", 1));
        ask(name + ".putAll({})", () -> {
            make.get().putAll(new HashMap<>());
            return "done";
        });
        ask(name + ".clear", () -> {
            make.get().clear();
            return "done";
        });
        ask(name + ".putIfAbsent", () -> make.get().putIfAbsent("a", 1));
        ask(name + ".computeIfAbsent", () -> make.get().computeIfAbsent("a", k -> 1));
        ask(name + ".computeIfPresent", () -> make.get().computeIfPresent("zz", (k, v) -> 1));
        ask(name + ".compute", () -> make.get().compute("zz", (k, v) -> null));
        ask(name + ".merge", () -> make.get().merge("a", 1, (k, v) -> null));
        ask(name + ".replace", () -> make.get().replace("zz", 1));
        ask(name + ".replace3", () -> make.get().replace("zz", 1, 2));
        ask(name + ".replaceAll", () -> {
            make.get().replaceAll((k, v) -> v);
            return "done";
        });
        ask(name + ".forEach(null)", () -> {
            make.get().forEach(null);
            return "done";
        });
        ask(name + ".equals", () -> make.get().equals(null) + " " + make.get().equals(make.get()));
        ask(name + ".entry setValue", () -> make.get().entrySet().iterator().next().setValue(9));
        coll(name + ".keySet()", () -> make.get().keySet(), "a", "zz");
        coll(name + ".values()", () -> make.get().values(), 1, 99);
        Map.Entry<String, Integer> present = new AbstractMap.SimpleEntry<>("a", 1);
        Map.Entry<String, Integer> absent = new AbstractMap.SimpleEntry<>("zz", 1);
        coll(name + ".entrySet()", () -> make.get().entrySet(), present, absent);
    }

    static void same(String name, Map<String, Integer> m) {
        System.out.println(name + " keySet same " + (m.keySet() == m.keySet()) + " values same " + (m.values() == m.values())
                + " values equal " + m.values().equals(m.values()) + " entrySet same " + (m.entrySet() == m.entrySet())
                + " values hash same " + (m.values().hashCode() == m.values().hashCode()));
    }

    enum Color {
        RED, GREEN
    }

    public static void main(String[] args) {
        coll("set0", () -> Set.of(), "a", "zz");
        coll("set1", () -> Set.of("a"), "a", "zz");
        coll("set2", () -> Set.of("a", "b"), "a", "zz");
        coll("set3", () -> Set.of("a", "b", "c"), "a", "zz");
        coll("setCopy", () -> Set.copyOf(Arrays.asList("a", "b", "c")), "a", "zz");
        coll("unmodSet", () -> Collections.unmodifiableSet(new HashSet<>(Arrays.asList("a", "b"))), "a", "zz");
        coll("unmodColl", () -> Collections.unmodifiableCollection(new ArrayList<>(Arrays.asList("a", "b"))), "a", "zz");
        coll("toUnmodSet", () -> Stream.of("a", "b").collect(Collectors.toUnmodifiableSet()), "a", "zz");
        map("map0", () -> Map.of());
        map("map1", () -> Map.of("a", 1));
        map("map2", () -> Map.of("a", 1, "b", 2));
        map("mapE", () -> Map.ofEntries(Map.entry("a", 1), Map.entry("b", 2)));
        map("mapCopy", () -> Map.copyOf(new HashMap<>(Map.of("a", 1, "b", 2))));
        map("unmodMap", () -> Collections.unmodifiableMap(new HashMap<>(Map.of("a", 1, "b", 2))));
        System.out.println("List.of()==List.of() " + (List.of() == List.of()) + " Set " + (Set.of() == Set.of()) + " Map " + (Map.of() == Map.of())
                + " toList " + (Stream.empty().toList() == Stream.empty().toList()) + " " + (Stream.empty().toList() == List.of())
                + " copy " + (List.copyOf(new ArrayList<>()) == List.of()) + " " + (Set.copyOf(new ArrayList<>()) == Set.of())
                + " " + (Map.copyOf(new HashMap<>()) == Map.of()) + " keySet0 " + (Map.of().keySet() == Map.of().keySet()));
        same("HashMap", new HashMap<>());
        same("LinkedHashMap", new LinkedHashMap<>());
        same("TreeMap", new TreeMap<>());
        same("Hashtable", new Hashtable<>());
        same("ConcurrentHashMap", new ConcurrentHashMap<>());
        same("ConcurrentSkipListMap", new ConcurrentSkipListMap<>());
        same("IdentityHashMap", new IdentityHashMap<>());
        same("WeakHashMap", new WeakHashMap<>());
        same("Map.of", Map.of("a", 1));
        same("Map.of2", Map.of("a", 1, "b", 2));
        same("unmodifiableMap", Collections.unmodifiableMap(new HashMap<>()));
        same("synchronizedMap", Collections.synchronizedMap(new HashMap<>()));
        same("emptyMap", Collections.emptyMap());
        same("singletonMap", Collections.singletonMap("a", 1));
        TreeMap<String, Integer> t = new TreeMap<>();
        System.out.println("TreeMap desc same " + (t.descendingMap() == t.descendingMap()) + " navKeys " + (t.navigableKeySet() == t.navigableKeySet())
                + " keySet nav " + (t.keySet() == t.navigableKeySet()) + " descKeys " + (t.descendingKeySet() == t.descendingKeySet()));
        EnumMap<Color, Integer> e = new EnumMap<>(Color.class);
        System.out.println("EnumMap keySet same " + (e.keySet() == e.keySet()) + " values same " + (e.values() == e.values())
                + " entrySet same " + (e.entrySet() == e.entrySet()));
    }
}
