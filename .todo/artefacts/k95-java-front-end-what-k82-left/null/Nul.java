import java.util.*;
import java.util.function.*;

public class Nul {
    static void say(String name, Supplier<Object> of) {
        String text;
        try {
            Object value = of.get();
            text = "[" + value + "] " + value.toString().length();
        }
        catch (RuntimeException e) {
            text = e.getClass().getName();
        }
        System.out.println(name + " " + text);
    }

    public static void main(String[] args) {
        String none = args.length > 100 ? "x" : null;
        CharSequence nothing = none;
        char[] chars = args.length > 100 ? new char[1] : null;
        byte[] bytes = args.length > 100 ? new byte[1] : null;
        say("String(String)", () -> new String(none));
        say("StringBuilder(String)", () -> new StringBuilder(none));
        say("StringBuilder(CharSequence)", () -> new StringBuilder(nothing));
        say("StringBuffer(String)", () -> new StringBuffer(none));
        say("StringBuffer(CharSequence)", () -> new StringBuffer(nothing));
        say("String(char[])", () -> new String(chars));
        say("String(char[],int,int)", () -> new String(chars, 0, 0));
        say("String(byte[])", () -> new String(bytes));
        say("String(byte[],int,int)", () -> new String(bytes, 0, 0));
        say("valueOf(char[])", () -> String.valueOf(chars));
        say("valueOf(Object)", () -> String.valueOf((Object) none));
        say("append(String)", () -> new StringBuilder("a").append(none));
        say("append(char[])", () -> new StringBuilder("a").append(chars));
        say("append(CharSequence)", () -> new StringBuilder("a").append(nothing));
        say("insert(String)", () -> new StringBuilder("a").insert(0, none));
        say("replace", () -> new StringBuilder("a").replace(0, 1, none));
        say("concat", () -> "a".concat(none));
        say("contains", () -> "a".contains(none));
        say("startsWith", () -> "a".startsWith(none));
        say("compareTo", () -> "a".compareTo(none));
        say("indexOf", () -> "a".indexOf(none));
        say("equals", () -> "a".equals(none));
        say("equalsIgnoreCase", () -> "a".equalsIgnoreCase(none));
        say("contentEquals", () -> "a".contentEquals(nothing));
        say("join", () -> String.join(",", none, "b"));
        say("join null delimiter", () -> String.join(none, "a", "b"));
        say("replace null", () -> "a".replace("a", none));
        say("split", () -> "a".split(none).length);
        say("format", () -> String.format(none));
        say("indexOf(StringBuilder)", () -> new StringBuilder("a").indexOf(none));
        say("compareToIgnoreCase", () -> "a".compareToIgnoreCase(none));
        say("endsWith", () -> "a".endsWith(none));
        say("matches", () -> "a".matches(none));
        say("regionMatches", () -> "a".regionMatches(0, none, 0, 0));
        say("lastIndexOf", () -> "a".lastIndexOf(none));
        say("replaceAll", () -> "a".replaceAll("a", none));
        say("StringBuilder.compareTo", () -> new StringBuilder("a").compareTo(null));
        say("getBytes", () -> new StringBuilder().append(none).append((Object) null).append(chars == null ? "c" : "d"));
        say("copyValueOf", () -> String.copyValueOf(chars));
        say("Integer.parseInt", () -> Integer.parseInt(none));
        say("Integer.valueOf", () -> Integer.valueOf(none));
        say("Long.parseLong", () -> Long.parseLong(none));
        say("Double.parseDouble", () -> Double.parseDouble(none));
        say("Boolean.parseBoolean", () -> Boolean.parseBoolean(none));
        say("Integer.decode", () -> Integer.decode(none));
        say("StringJoiner", () -> new StringJoiner(none));
        say("StringJoiner.add", () -> new StringJoiner(",").add(none).add("b"));
    }
}
