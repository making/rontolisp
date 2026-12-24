public class Mem4 {
    interface Act {
        Object run() throws Exception;
    }

    static void show(String label, Act run) {
        String value;
        try {
            value = String.valueOf(run.run());
        } catch (Exception e) {
            value = e.getClass().getName() + " " + e.getMessage();
        }
        System.out.println(label + ": " + value);
    }

    public static void main(String[] args) {
        show("empty 16", () -> Integer.parseInt("", 0, 0, 16));
        show("empty long 2", () -> Long.parseLong("ab", 1, 1, 2));
        show("letter 16", () -> Integer.parseInt("zz", 0, 2, 16));
        show("sign 16", () -> Long.parseLong("-", 0, 1, 16));
        show("plus", () -> Integer.parseInt("+", 0, 1, 10));
        show("two signs", () -> Integer.parseInt("--1", 0, 3, 10));
        show("sign later", () -> Integer.parseInt("1-1", 0, 3, 10));
        show("min", () -> Integer.parseInt("-2147483649", 0, 11, 10));
        show("max", () -> Integer.parseInt("2147483648", 0, 10, 10));
        show("max ok", () -> Integer.parseInt("2147483647", 0, 10, 10) + " " + Integer.parseInt("-80000000", 0, 9, 16) + " " + Integer.parseInt("7fffffff", 0, 8, 16) + " " + Integer.parseInt("zz", 0, 2, 36));
        show("hex over", () -> Integer.parseInt("80000000", 0, 8, 16));
        show("long min", () -> Long.parseLong("-9223372036854775809", 0, 20, 10));
        show("long max", () -> Long.parseLong("9223372036854775808", 0, 19, 10));
        show("long ok", () -> Long.parseLong("9223372036854775807", 0, 19, 10) + " " + Long.parseLong("-8000000000000000", 0, 17, 16) + " " + Long.parseLong("x1y", 1, 2, 2));
        show("wide digits", () -> Integer.parseInt("\uff11\u0663", 0, 2, 10) + " " + Long.parseLong("\uff21", 0, 1, 16));
        show("space", () -> Integer.parseInt(" 1", 0, 2, 10));
        show("builder", () -> Integer.parseInt(new StringBuilder("a12b"), 1, 3, 10) + " " + Long.parseLong(java.nio.CharBuffer.wrap("a12b"), 1, 3, 10));
        show("long radix", () -> Long.parseLong("1", 0, 1, 37));
        show("long null", () -> Long.parseLong(null, 0, 1, 10));
        show("zero length whole", () -> Integer.parseInt("", 0, 0, 10));
    }
}
