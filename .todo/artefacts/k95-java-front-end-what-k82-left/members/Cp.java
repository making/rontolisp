import java.util.function.*;

// StringBuilder's code points
public class Cp {
    static void show(String label, Supplier<Object> run) {
        String value;
        try {
            value = String.valueOf(run.get());
        } catch (RuntimeException e) {
            value = e.toString();
        }
        System.out.println(label + ": " + value);
    }

    public static void main(String[] args) {
        StringBuilder sb = new StringBuilder("ab\u00e9\u65e5");
        show("at", () -> sb.codePointAt(0) + " " + sb.codePointAt(2) + " " + sb.codePointAt(3) + " " + new StringBuffer("xy").codePointAt(1));
        show("at length", () -> sb.codePointAt(4));
        show("at below", () -> sb.codePointAt(-1));
        show("at far", () -> sb.codePointAt(99));
        show("empty", () -> new StringBuilder().codePointAt(0));
        StringBuilder halves = new StringBuilder("a");
        halves.append((char) 0xD83D).append((char) 0xDE00).append('b').append((char) 0xD83D);
        show("halves", () -> halves.codePointAt(1) + " " + halves.codePointAt(2) + " " + halves.codePointAt(3) + " " + halves.codePointAt(4) + " " + halves.length());
        show("before", () -> sb.codePointBefore(1) + " " + sb.codePointBefore(4) + " " + halves.codePointBefore(3) + " " + halves.codePointBefore(2) + " " + halves.codePointBefore(5));
        show("before 0", () -> sb.codePointBefore(0));
        show("before far", () -> sb.codePointBefore(5));
        show("count", () -> sb.codePointCount(0, 4) + " " + sb.codePointCount(1, 1) + " " + halves.codePointCount(0, 5) + " " + halves.codePointCount(2, 5) + " " + halves.codePointCount(1, 2));
        show("count bad", () -> sb.codePointCount(2, 1));
        show("count far", () -> sb.codePointCount(0, 5));
        show("count below", () -> sb.codePointCount(-1, 2));
        show("offset", () -> sb.offsetByCodePoints(0, 2) + " " + sb.offsetByCodePoints(4, -4) + " " + halves.offsetByCodePoints(0, 2) + " " + halves.offsetByCodePoints(1, 1) + " " + halves.offsetByCodePoints(5, -3) + " " + halves.offsetByCodePoints(2, 1));
        show("offset far", () -> sb.offsetByCodePoints(0, 5));
        show("offset below", () -> sb.offsetByCodePoints(1, -2));
        show("offset index", () -> sb.offsetByCodePoints(5, 0));
    }
}
