import java.util.*;
import java.util.function.*;
public class TableForEach {
    static int next(int[] r, int bound) { r[0] = r[0] * 1103515245 + 12345; return ((r[0] >>> 16) & 0x7fff) % bound; }
    static String tried(Runnable r) { try { r.run(); return "ok"; } catch (RuntimeException e) { return e.toString(); } }
    public static void main(String[] args) {
        for (int seed = 0; seed < 40; seed++) {
            int[] r = {seed * 7919 + 13};
            Hashtable<Integer, String> h = seed % 3 == 2 ? new Hashtable<>(3) : new Hashtable<>();
            int n = seed;
            for (int i = 0; i < n; i++) h.put(next(r, 90) - 20, "v" + i);
            StringBuilder out = new StringBuilder();
            h.forEach((k, v) -> out.append(k).append(v).append(' '));
            StringBuilder replaced = new StringBuilder();
            h.replaceAll((k, v) -> { replaced.append(k).append(' '); return v + "!"; });
            StringBuilder keys = new StringBuilder(), values = new StringBuilder(), entries = new StringBuilder();
            h.keySet().forEach(k -> keys.append(k).append(' '));
            h.values().forEach(k -> values.append(k).append(' '));
            h.entrySet().forEach(k -> entries.append(k).append(' '));
            System.out.println(seed + " " + out + "| " + replaced + "| " + keys + "| " + values + "| " + entries + "| " + h.keySet().stream().map(String::valueOf).toList() + h.keySet().spliterator().tryAdvance(k -> System.out.print(k + " ")));
        }
        Hashtable<Integer, String> h = new Hashtable<>(Map.of(1, "a", 2, "b", 3, "c"));
        System.out.println(tried(() -> h.forEach(null)) + " " + tried(() -> new Hashtable<>().forEach(null)) + " " + tried(() -> h.replaceAll(null)) + " " + tried(() -> new Hashtable<>().replaceAll(null)));
        System.out.println(tried(() -> h.replaceAll((k, v) -> k == 2 ? null : v + "x")) + " " + h);
        System.out.println(tried(() -> h.replaceAll((k, v) -> { if (k == 2) h.remove(3); return v + "y"; })) + " " + h);
        System.out.println(tried(() -> h.forEach((k, v) -> h.put(k, "same"))) + " " + h);
        Properties p = new Properties();
        for (int i = 0; i < 20; i++) p.setProperty("key" + i, "" + i);
        StringBuilder out = new StringBuilder();
        p.forEach((k, v) -> out.append(k).append(v).append(' '));
        System.out.println(out + " " + p.keySet());
        Hashtable<Object, Object> t = p;
        out.setLength(0);
        t.forEach((k, v) -> out.append(k).append(v).append(' '));
        System.out.println(out);
        Hashtable<String, Integer> own = new Hashtable<>() { public synchronized Set<Map.Entry<String, Integer>> entrySet() { System.out.print("entrySet "); return super.entrySet(); } };
        own.put("a", 1); own.put("b", 2);
        own.forEach((k, v) -> System.out.print(k + v + " "));
        own.replaceAll((k, v) -> v + 1);
        System.out.println(own.get("a"));
    }
}
