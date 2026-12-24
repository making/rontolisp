import java.util.function.*;

public class Order {
    static void say(String name, Supplier<Object> of) {
        String text;
        try {
            text = "" + of.get();
        }
        catch (RuntimeException e) {
            text = e.getClass().getName();
        }
        System.out.println(name + " " + text);
    }

    public static void main(String[] args) {
        String none = args.length > 100 ? "x" : null;
        for (String s : new String[] {"", "abc"}) {
            for (int at : new int[] {-1, 0, 1, 3, 4, 9}) {
                say("indexOf " + s + " " + at, () -> s.indexOf(none, at));
                say("lastIndexOf " + s + " " + at, () -> s.lastIndexOf(none, at));
                say("startsWith " + s + " " + at, () -> s.startsWith(none, at));
                say("sb.indexOf " + s + " " + at, () -> new StringBuilder(s).indexOf(none, at));
                say("sb.lastIndexOf " + s + " " + at, () -> new StringBuilder(s).lastIndexOf(none, at));
                say("sb.replace " + s + " " + at, () -> new StringBuilder(s).replace(at, 2, none));
                say("sb.replace to " + s + " " + at, () -> new StringBuilder(s).replace(1, at, none));
            }
            say("indexOf " + s, () -> s.indexOf(none));
            say("lastIndexOf " + s, () -> s.lastIndexOf(none));
            say("startsWith " + s, () -> s.startsWith(none));
            say("endsWith " + s, () -> s.endsWith(none));
            say("concat " + s, () -> s.concat(none));
            say("contains " + s, () -> s.contains(none));
            say("replace of " + s, () -> s.replace(none, "x"));
            say("replace by " + s, () -> s.replace("q", none));
            say("sb.indexOf " + s, () -> new StringBuilder(s).indexOf(none));
            say("sb.lastIndexOf " + s, () -> new StringBuilder(s).lastIndexOf(none));
        }
        say("join of none", () -> String.join(none));
        say("join of one", () -> String.join(none, "a"));
        say("join of elements", () -> String.join(none, java.util.List.of()));
        say("join elements null", () -> String.join(",", (Iterable<String>) null));
    }
}
