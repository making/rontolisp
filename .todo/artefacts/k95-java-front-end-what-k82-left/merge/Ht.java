import java.util.*;
import java.util.function.*;

// A Hashtable's members given a null value, for a key it holds and one it does not.
public class Ht {
    static String tried(Supplier<Object> body) {
        try {
            return String.valueOf(body.get());
        }
        catch (RuntimeException e) {
            String name = e.getClass().getName();
            return name.substring(name.lastIndexOf('.') + 1) + (e.getMessage() == null ? "" : "(" + e.getMessage() + ")");
        }
    }

    static Hashtable<String, String> made() {
        Hashtable<String, String> table = new Hashtable<>();
        table.put("k", "a");
        return table;
    }

    public static void main(String[] args) {
        IO.println("remove(k, null)=" + tried(() -> made().remove("k", null)) + " remove(x, null)=" + tried(() -> made().remove("x", null))
                + " remove(null, a)=" + tried(() -> made().remove(null, "a")) + " remove(k, b)=" + tried(() -> made().remove("k", "b")));
        IO.println("replace(k, null, b)=" + tried(() -> made().replace("k", null, "b")) + " replace(x, null, b)="
                + tried(() -> made().replace("x", null, "b")) + " replace(k, a, null)=" + tried(() -> made().replace("k", "a", null))
                + " replace(x, a, null)=" + tried(() -> made().replace("x", "a", null)) + " replace(k, z, null)="
                + tried(() -> made().replace("k", "z", null)) + " replace(null, a, b)=" + tried(() -> made().replace(null, "a", "b")));
        IO.println("replace(k, null)=" + tried(() -> made().replace("k", null)) + " replace(x, null)=" + tried(() -> made().replace("x", null))
                + " replace(null, b)=" + tried(() -> made().replace(null, "b")));
        IO.println("putIfAbsent(k, null)=" + tried(() -> made().putIfAbsent("k", null)) + " putIfAbsent(x, null)="
                + tried(() -> made().putIfAbsent("x", null)) + " putIfAbsent(null, b)=" + tried(() -> made().putIfAbsent(null, "b")));
        IO.println("getOrDefault(null, d)=" + tried(() -> made().getOrDefault(null, "d")) + " computeIfAbsent(null)="
                + tried(() -> made().computeIfAbsent(null, k -> "v")) + " compute(null)=" + tried(() -> made().compute(null, (k, v) -> "v"))
                + " merge(null, v)=" + tried(() -> made().merge(null, "v", (a, b) -> a)) + " computeIfPresent(null)="
                + tried(() -> made().computeIfPresent(null, (k, v) -> "v")));
        IO.println("merge(x, null, f)=" + tried(() -> made().merge("x", null, (a, b) -> a + b)) + " merge(k, null, f)="
                + tried(() -> made().merge("k", null, (a, b) -> a + b)) + " merge(k, null, none)="
                + tried(() -> made().merge("k", null, (a, b) -> null)) + " merge(x, v, null)=" + tried(() -> made().merge("x", "v", null))
                + " computeIfAbsent(k, null)=" + tried(() -> made().computeIfAbsent("k", null)) + " computeIfPresent(x, null)="
                + tried(() -> made().computeIfPresent("x", null)) + " compute(x, null)=" + tried(() -> made().compute("x", null))
                + " replaceAll(null)=" + tried(() -> {
                    new Hashtable<String, String>().replaceAll(null);
                    return "done";
                }) + " forEach(null)=" + tried(() -> {
                    new Hashtable<String, String>().forEach(null);
                    return "done";
                }) + " replaceAll(to null)=" + tried(() -> {
                    made().replaceAll((k, v) -> null);
                    return "done";
                }));
    }
}
