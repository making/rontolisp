import java.util.*;
import java.util.function.Supplier;
import java.util.stream.*;

public class OneEntry {
    static void show(String name, Supplier<Object> s) {
        String t;
        try {
            t = String.valueOf(s.get());
        } catch (RuntimeException e) {
            t = e.getClass().getSimpleName() + " " + (e instanceof NullPointerException ? "" : e.getMessage());
        }
        System.out.println(name + " " + t);
    }
    public static void main(String[] args) {
        Map<String, Map<Integer, Integer>> maps = new LinkedHashMap<>();
        maps.put("of0", Map.of());
        maps.put("of1", Map.of(1, 2));
        maps.put("of2", Map.of(1, 2, 3, 4));
        maps.put("ofEntries1", Map.ofEntries(Map.entry(1, 2)));
        maps.put("ofEntries2", Map.ofEntries(Map.entry(1, 2), Map.entry(3, 4)));
        maps.put("copyOf1", Map.copyOf(new HashMap<>(Map.of(1, 2))));
        maps.put("copyOf2", Map.copyOf(new HashMap<>(Map.of(1, 2, 3, 4))));
        maps.put("collected1", Stream.of(1).collect(Collectors.toUnmodifiableMap(x -> x, x -> x)));
        maps.put("collected2", Stream.of(1, 2).collect(Collectors.toUnmodifiableMap(x -> x, x -> x)));
        for (Map.Entry<String, Map<Integer, Integer>> each : maps.entrySet()) {
            Map<Integer, Integer> m = each.getValue();
            show(each.getKey() + " entrySet.contains(null)", () -> m.entrySet().contains(null));
            show(each.getKey() + " entrySet.containsAll(null)", () -> m.entrySet().containsAll(Arrays.asList((Object) null)));
            show(each.getKey() + " keySet.contains(null)", () -> m.keySet().contains(null));
            show(each.getKey() + " values.contains(null)", () -> m.values().contains(null));
            show(each.getKey() + " entrySet.contains(1)", () -> m.entrySet().contains(1));
            show(each.getKey() + " entrySet.equals", () -> m.entrySet().equals(new HashSet<>(Arrays.asList(null, null, 1).subList(0, 1))));
        }
        show("unmodifiableList iterator remove", () -> { Collections.unmodifiableList(new ArrayList<>(List.of(1))).iterator().remove(); return "ok"; });
        show("unmodifiableList iterator next remove", () -> { Iterator<Integer> i = Collections.unmodifiableList(new ArrayList<>(List.of(1))).iterator(); i.next(); i.remove(); return "ok"; });
        show("unmodifiableList listIterator remove", () -> { ListIterator<Integer> i = Collections.unmodifiableList(new ArrayList<>(List.of(1))).listIterator(); i.next(); i.remove(); return "ok"; });
        show("unmodifiableSet iterator remove", () -> { Iterator<Integer> i = Collections.unmodifiableSet(new HashSet<>(List.of(1))).iterator(); i.next(); i.remove(); return "ok"; });
        show("unmodifiableCollection iterator remove", () -> { Iterator<Integer> i = Collections.unmodifiableCollection(new HashSet<>(List.of(1))).iterator(); i.next(); i.remove(); return "ok"; });
        show("unmodifiableMap keySet iterator remove", () -> { Iterator<Integer> i = Collections.unmodifiableMap(new HashMap<>(Map.of(1, 2))).keySet().iterator(); i.next(); i.remove(); return "ok"; });
        show("unmodifiableMap entrySet iterator remove", () -> { Iterator<?> i = Collections.unmodifiableMap(new HashMap<>(Map.of(1, 2))).entrySet().iterator(); i.next(); i.remove(); return "ok"; });
        show("setOf iterator remove", () -> { Iterator<Integer> i = Set.of(1).iterator(); i.next(); i.remove(); return "ok"; });
        show("setOf3 iterator remove", () -> { Iterator<Integer> i = Set.of(1, 2, 3).iterator(); i.next(); i.remove(); return "ok"; });
        show("mapOf keySet iterator remove", () -> { Iterator<Integer> i = Map.of(1, 2).keySet().iterator(); i.next(); i.remove(); return "ok"; });
        show("mapOf2 entrySet iterator remove", () -> { Iterator<?> i = Map.of(1, 2, 3, 4).entrySet().iterator(); i.next(); i.remove(); return "ok"; });
        show("window iterator remove", () -> { Iterator<Integer> i = Stream.of(1, 2, 3).gather(Gatherers.windowFixed(2)).toList().get(0).iterator(); i.remove(); return "ok"; });
        show("toList iterator remove", () -> { Iterator<Integer> i = Stream.of(1, 2, 3).toList().iterator(); i.remove(); return "ok"; });
        show("subList iterator remove", () -> { Iterator<Integer> i = List.of(1, 2, 3).subList(0, 2).iterator(); i.remove(); return "ok"; });
        show("subList listIterator set", () -> { ListIterator<Integer> i = List.of(1, 2, 3).subList(0, 2).listIterator(); i.set(1); return "ok"; });
        show("listOf listIterator add", () -> { ListIterator<Integer> i = List.of(1, 2, 3).listIterator(); i.add(1); return "ok"; });
        show("emptyList == ", () -> (Object) List.of(new Integer[0]) == List.of());
        show("copyOf empty == ", () -> (Object) List.copyOf(new ArrayList<Integer>()) == List.of());
        show("toList empty == ", () -> (Object) Stream.of().toList() == List.of());
        show("toUnmodifiableList empty == ", () -> (Object) Stream.of().collect(Collectors.toUnmodifiableList()) == List.of());
        show("set copyOf empty == ", () -> (Object) Set.copyOf(new ArrayList<Integer>()) == Set.of());
        show("map copyOf empty == ", () -> (Object) Map.copyOf(new HashMap<Integer, Integer>()) == Map.of());
        show("map ofEntries empty == ", () -> Map.ofEntries() == Map.of());
    }
}
