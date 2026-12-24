import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.*;

// Members the library lacked: what a JDK answers and refuses
public class Mem2 {
    static void show(String label, Supplier<Object> run) {
        String value;
        try {
            Object answer = run.get();
            value = answer instanceof Object[] array ? Arrays.toString(array) : String.valueOf(answer);
        } catch (RuntimeException e) {
            String message = e.getMessage();
            value = e.getClass().getName() + (message == null || message.startsWith("Cannot ") ? "" : " " + message);
        }
        System.out.println(label + ": " + value);
    }

    @SuppressWarnings({"removal", "deprecation"})
    static void boxes() {
        show("Integer", () -> new Integer(5) + " " + new Integer("-7") + " " + new Integer(5).equals(5) + " " + new Integer(5).hashCode());
        show("Long", () -> new Long(5L) + " " + new Long("-9") + " " + new Long(5).equals(5L));
        show("Double", () -> new Double(1.5) + " " + new Double("2.5e3") + " " + new Double(1.5).equals(1.5));
        show("Float", () -> new Float(2.5f) + " " + new Float("1e2") + " " + new Float(2.5f).equals(2.5f));
        show("Short Byte", () -> new Short((short) 3) + " " + new Short("-4") + " " + new Byte((byte) 4) + " " + new Byte("-5"));
        show("Boolean", () -> new Boolean(true) + " " + new Boolean("TRUE") + " " + new Boolean("yes") + " " + new Boolean((String) null));
        show("Character", () -> new Character('c') + " " + new Character('c').equals('c'));
        show("Integer text", () -> new Integer("x1"));
        show("Integer null", () -> new Integer((String) null));
        show("Long text", () -> new Long(""));
        show("Double text", () -> new Double("x"));
        show("Double null", () -> new Double((String) null));
        show("Short text", () -> new Short("70000"));
        show("Byte text", () -> new Byte("200"));
        show("Float text", () -> new Float("f"));
    }

    public static void main(String[] args) {
        boxes();
        for (long[] each : new long[][] {{3, 5}, {5, 5}, {-1, 5}, {0, 0}, {1L << 40, 1L << 41}, {1L << 41, 1L << 40}, {0, -1}}) {
            show("checkIndex " + each[0] + " " + each[1], () -> Objects.checkIndex(each[0], each[1]));
        }
        for (long[] each : new long[][] {{1, 2, 5}, {2, 1, 5}, {-1, 2, 5}, {1, 6, 5}, {5, 5, 5}, {0, 0, -1}, {1L << 40, 1L << 41, 1L << 42}}) {
            show("checkFromToIndex " + Arrays.toString(each), () -> Objects.checkFromToIndex(each[0], each[1], each[2]));
            show("checkFromIndexSize " + Arrays.toString(each), () -> Objects.checkFromIndexSize(each[0], each[1], each[2]));
        }
        show("checkFromIndexSize overflow", () -> Objects.checkFromIndexSize(Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE));
        Map.Entry<String, Integer> made = Map.entry("k", 1), simple = new AbstractMap.SimpleEntry<>("a", 1), fixed = new AbstractMap.SimpleImmutableEntry<>("b", 2);
        show("copyOf", () -> Map.Entry.copyOf(simple) + " " + Map.Entry.copyOf(fixed) + " " + (Map.Entry.copyOf(made) == made) + " " + (Map.Entry.copyOf(fixed) == fixed) + " "
                + Map.Entry.copyOf(simple).equals(simple) + " " + (Map.Entry.copyOf(simple).hashCode() == simple.hashCode()) + " " + (Map.Entry.copyOf(Map.Entry.copyOf(simple)) == Map.Entry.copyOf(simple)));
        show("copyOf kept", () -> { Map.Entry<String, Integer> copy = Map.Entry.copyOf(simple); simple.setValue(9); return copy + " " + simple; });
        show("copyOf set", () -> Map.Entry.copyOf(simple).setValue(3));
        show("copyOf null", () -> Map.Entry.copyOf(null));
        show("copyOf null key", () -> Map.Entry.copyOf(new AbstractMap.SimpleEntry<>(null, 1)));
        show("copyOf null value", () -> Map.Entry.copyOf(new AbstractMap.SimpleEntry<>("a", null)));
        show("copyOf of a map's", () -> { Map<String, Integer> m = new HashMap<>(Map.of("a", 1)); Map.Entry<String, Integer> e = Map.Entry.copyOf(m.entrySet().iterator().next()); m.put("a", 2); return e; });
        Vector<Integer> v = new Vector<>(List.of(1, 2, 3));
        show("setSize grow", () -> { v.setSize(5); return v + " " + v.size(); });
        show("setSize shrink", () -> { v.setSize(2); return v + " " + v.size(); });
        show("setSize same", () -> { v.setSize(2); return v; });
        show("setSize negative", () -> { v.setSize(-1); return v; });
        show("setSize zero", () -> { Vector<Integer> w = new Vector<>(List.of(1)); w.setSize(0); return w + " " + w.isEmpty(); });
        show("copyInto", () -> { Object[] into = new Object[4]; into[3] = "kept"; v.copyInto(into); return into; });
        show("copyInto small", () -> { Object[] into = new Object[1]; v.copyInto(into); return into; });
        show("copyInto null", () -> { v.copyInto(null); return "done"; });
        show("copyInto typed", () -> { Integer[] into = new Integer[2]; v.copyInto(into); return into; });
        show("copyInto wrong", () -> { String[] into = new String[2]; v.copyInto(into); return into; });
        UUID one = UUID.fromString("c232ab00-9414-11ec-b3c8-9f6bdeced846"), four = UUID.fromString("123e4567-e89b-42d3-a456-556642440000"), nil = new UUID(0, 0);
        show("uuid 1", () -> one.version() + " " + one.variant() + " " + one.timestamp() + " " + one.clockSequence() + " " + one.node());
        show("uuid 4 timestamp", () -> four.timestamp());
        show("uuid 4 clockSequence", () -> four.clockSequence());
        show("uuid 4 node", () -> four.node());
        show("uuid 0 timestamp", () -> nil.timestamp());
        show("uuid 1 high", () -> { UUID u = new UUID(0xFFFFFFFFFFFF1FFFL, 0xBFFFFFFFFFFFFFFFL); return u.version() + " " + u.timestamp() + " " + u.clockSequence() + " " + u.node(); });
        for (ChronoUnit unit : ChronoUnit.values()) {
            show("of " + unit, () -> TimeUnit.of(unit));
        }
        show("of null", () -> TimeUnit.of(null));
        for (TimeUnit unit : TimeUnit.values()) {
            show("toChronoUnit " + unit, () -> unit.toChronoUnit() + " " + unit.convert(Duration.ofSeconds(90061, 123456789)) + " " + unit.convert(Duration.ofSeconds(-90061, 123456789)) + " "
                    + unit.convert(Duration.ofSeconds(Long.MAX_VALUE, 999999999)) + " " + unit.convert(Duration.ofSeconds(Long.MIN_VALUE)) + " " + unit.convert(Duration.ZERO) + " "
                    + unit.convert(Duration.ofNanos(-1)) + " " + unit.convert(Duration.ofSeconds(Long.MAX_VALUE / 1000 + 1)) + " " + unit.convert(Duration.ofSeconds(-9223372036L, 0)) + " " + unit.convert(Duration.ofSeconds(-9223372037L, 1)));
        }
        show("convert null", () -> TimeUnit.SECONDS.convert(null));
    }
}
