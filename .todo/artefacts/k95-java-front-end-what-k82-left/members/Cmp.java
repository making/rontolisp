import java.util.*;
import java.util.function.*;

// CharSequence.compare: its numbers, what it asks a sequence of the program's own, a null
public class Cmp {
    static StringBuilder log = new StringBuilder();

    static final class Own implements CharSequence, Comparable<Own> {
        final String text;

        Own(String text) {
            this.text = text;
        }

        public int length() {
            log.append("length ");
            return text.length();
        }

        public char charAt(int index) {
            log.append("charAt").append(index).append(' ');
            return text.charAt(index);
        }

        public CharSequence subSequence(int start, int end) {
            log.append("subSequence ");
            return text.subSequence(start, end);
        }

        public int compareTo(Own other) {
            log.append("compareTo ");
            return 42;
        }

        public String toString() {
            log.append("toString ");
            return text;
        }
    }

    static void show(String label, Supplier<Object> run) {
        String value;
        try {
            value = String.valueOf(run.get());
        } catch (RuntimeException e) {
            String message = e.getMessage();
            value = e.getClass().getSimpleName() + (message == null || message.startsWith("Cannot ") ? "" : " " + message);
        }
        System.out.println(label + ": " + log + "= " + value);
        log.setLength(0);
    }

    public static void main(String[] args) {
        String[] texts = {"", "a", "b", "ab", "abc", "abd", "B", "\u00e9", "\ud83d\ude00", "\uffff", "z"};
        StringBuilder grid = new StringBuilder();
        for (String a : texts) {
            for (String b : texts) {
                grid.append(CharSequence.compare(a, b)).append(' ');
                if (CharSequence.compare(a, new StringBuilder(b)) != CharSequence.compare(a, b) || CharSequence.compare(new StringBuilder(a), new StringBuffer(b)) != CharSequence.compare(a, b)) {
                    grid.append("! ");
                }
            }
        }
        System.out.println(grid);
        Own abc = new Own("abc"), abd = new Own("abd"), ab = new Own("ab");
        show("own own", () -> CharSequence.compare(abc, abd));
        show("own same", () -> CharSequence.compare(abc, abc));
        show("own shorter", () -> CharSequence.compare(abc, ab));
        show("own string", () -> CharSequence.compare(abc, "abd"));
        show("string own", () -> CharSequence.compare("abc", abd));
        show("string string", () -> CharSequence.compare("abc", "abd"));
        show("builder builder", () -> CharSequence.compare(new StringBuilder("b"), new StringBuilder("a")));
        show("null first", () -> CharSequence.compare(null, "a"));
        show("null second", () -> CharSequence.compare("a", null));
        show("null both", () -> CharSequence.compare(null, null));
        show("null own", () -> CharSequence.compare(abc, null));
    }
}
