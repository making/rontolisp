import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

public class Chm {
    // the table's length: the smallest power of two S for which S put before 0 is walked first
    static String length(Supplier<ConcurrentHashMap<Integer, String>> made) {
        for (int s = 1; s <= (1 << 24); s <<= 1) {
            ConcurrentHashMap<Integer, String> map = made.get();
            map.put(s, "s");
            map.put(0, "z");
            if (map.keySet().iterator().next() == s) {
                return String.valueOf(s);
            }
        }
        return "more";
    }

    static void row(String what, Supplier<ConcurrentHashMap<Integer, String>> made) {
        try {
            System.out.println(what + " -> " + length(made));
        }
        catch (RuntimeException e) {
            System.out.println(what + " -> " + e);
        }
    }

    public static void main(String[] args) {
        int[] capacities = { 0, 1, 2, 3, 5, 8, 11, 12, 13, 16, 17, 24, 31, 100 };
        float[] factors = { 0.25f, 0.5f, 0.75f, 1f, 2f };
        int[] levels = { 1, 2, 16, 17, 64, 1000 };
        for (int c : capacities) {
            row("(" + c + ")", () -> new ConcurrentHashMap<>(c));
            for (float f : factors) {
                row("(" + c + ", " + f + ")", () -> new ConcurrentHashMap<>(c, f));
                for (int l : levels) {
                    row("(" + c + ", " + f + ", " + l + ")", () -> new ConcurrentHashMap<>(c, f, l));
                }
            }
        }
        row("(-1, 0.75, 1)", () -> new ConcurrentHashMap<>(-1, 0.75f, 1));
        row("(16, 0, 1)", () -> new ConcurrentHashMap<>(16, 0f, 1));
        row("(16, -1, 1)", () -> new ConcurrentHashMap<>(16, -1f, 1));
        row("(16, NaN, 1)", () -> new ConcurrentHashMap<>(16, Float.NaN, 1));
        row("(16, 0.75, 0)", () -> new ConcurrentHashMap<>(16, 0.75f, 0));
        row("(16, 0.75, -1)", () -> new ConcurrentHashMap<>(16, 0.75f, -1));
        row("(16, NaN)", () -> new ConcurrentHashMap<>(16, Float.NaN));
        row("(16, 0)", () -> new ConcurrentHashMap<>(16, 0f));
        row("(-1, 0.75)", () -> new ConcurrentHashMap<>(-1, 0.75f));
        row("(16, Inf, 1)", () -> new ConcurrentHashMap<>(16, Float.POSITIVE_INFINITY, 1));
        row("(1000000, 0.01, 1)", () -> new ConcurrentHashMap<>(1000000, 0.01f, 1));
        row("(MAX, 0.75, 1)", () -> new ConcurrentHashMap<>(Integer.MAX_VALUE, 0.75f, 1));
    }
}
