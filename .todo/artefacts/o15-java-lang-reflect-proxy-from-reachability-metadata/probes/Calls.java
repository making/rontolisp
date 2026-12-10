// What a proxy hands its handler for each call, and what the handler's answer becomes.
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Arrays;

public class Calls {

    interface Greeter {
        String greet(String name);

        int count();

        void reset();

        default String twice(String s) {
            return greet(s) + greet(s);
        }

        static String fixed() {
            return "fixed";
        }
    }

    interface Taking {
        void take(int i, long l, char c, boolean b, double d, String s, int[] a, Object o, byte y, short h, float f);

        String join(String... parts);

        Object none();
    }

    interface Numbers {
        int i();

        long l();

        double d();

        boolean z();

        char c();

        byte b();

        short s();

        float f();

        String text();

        Object any();

        CharSequence chars();

        void nothing();

        int[] ints();

        Integer boxed();
    }

    static String shown(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof int[] ints) {
            return "int[]" + Arrays.toString(ints);
        }
        if (value instanceof Object[] array) {
            StringBuilder text = new StringBuilder(array.getClass().getSimpleName() + "[");
            for (int i = 0; i < array.length; i++) {
                text.append(i == 0 ? "" : ", ").append(shown(array[i]));
            }
            return text.append("]").toString();
        }
        return value.getClass().getSimpleName() + ":" + value;
    }

    static Object answer;

    static Object last;

    public static void main(String[] args) throws Exception {
        Object[] self = new Object[1];
        InvocationHandler printing = (proxy, method, arguments) -> {
            System.out.println("  " + (proxy == self[0]) + " " + method.getDeclaringClass().getName() + "."
                    + method.getName() + " " + (arguments == null ? "null" : shown(arguments)));
            last = arguments;
            return switch (method.getName()) {
                case "greet" -> "hello " + arguments[0];
                case "count" -> 42;
                case "equals" -> arguments[0] == proxy;
                case "hashCode" -> 7;
                case "toString" -> "a proxy";
                case "join" -> String.join("+", (String[]) arguments[0]);
                default -> null;
            };
        };
        Greeter greeter = (Greeter) Proxy.newProxyInstance(Calls.class.getClassLoader(), new Class<?>[] { Greeter.class },
                printing);
        self[0] = greeter;
        System.out.println(greeter.greet("you"));
        System.out.println(greeter.count());
        greeter.reset();
        System.out.println(greeter.twice("a"));
        System.out.println(Greeter.fixed());
        System.out.println(greeter.equals(greeter) + " " + greeter.equals("x") + " " + greeter.equals(null));
        System.out.println(greeter.hashCode());
        System.out.println(greeter.toString());
        System.out.println("" + greeter);
        System.out.println(java.util.Objects.hashCode(greeter) + " " + java.util.List.of(greeter).contains(greeter));
        Object held = greeter;
        System.out.println((held instanceof Greeter) + " " + (held instanceof Taking) + " " + (held instanceof Proxy) + " "
                + (held instanceof Runnable));

        Taking taking = (Taking) Proxy.newProxyInstance(Calls.class.getClassLoader(),
                new Class<?>[] { Greeter.class, Taking.class }, printing);
        self[0] = taking;
        int[] ints = { 1, 2 };
        taking.take(1, 2L, 'c', true, 1.5, "s", ints, null, (byte) 3, (short) 4, 2.5f);
        System.out.println(((Object[]) last)[6] == ints);
        System.out.println(taking.join("a", "b"));
        System.out.println(taking.join());
        System.out.println(taking.none());
        System.out.println(((Greeter) taking).greet("both") + " " + (taking instanceof Greeter));

        // what the handler's answer becomes
        Numbers numbers = (Numbers) Proxy.newProxyInstance(Calls.class.getClassLoader(),
                new Class<?>[] { Numbers.class }, (proxy, method, arguments) -> answer);
        Object[] answers = { null, 1, 2L, 1.5, true, 'x', (byte) 1, (short) 2, 2.5f, "text", new StringBuilder("sb"),
                new int[] { 1 }, new Object() {
                    public String toString() {
                        return "an object";
                    }
                } };
        for (Object each : answers) {
            answer = each;
            StringBuilder line = new StringBuilder(shown(each) + " ->");
            for (String name : new String[] { "i", "l", "d", "z", "c", "b", "s", "f", "text", "any", "chars", "nothing",
                    "ints", "boxed" }) {
                String got;
                try {
                    switch (name) {
                        case "i" -> got = "" + numbers.i();
                        case "l" -> got = "" + numbers.l();
                        case "d" -> got = "" + numbers.d();
                        case "z" -> got = "" + numbers.z();
                        case "c" -> got = "" + numbers.c();
                        case "b" -> got = "" + numbers.b();
                        case "s" -> got = "" + numbers.s();
                        case "f" -> got = "" + numbers.f();
                        case "text" -> got = "" + numbers.text();
                        case "any" -> got = shown(numbers.any());
                        case "chars" -> got = "" + numbers.chars();
                        case "nothing" -> {
                            numbers.nothing();
                            got = "ok";
                        }
                        case "ints" -> got = shown(numbers.ints());
                        default -> got = "" + numbers.boxed();
                    }
                }
                catch (RuntimeException ex) {
                    got = ex.getClass().getSimpleName();
                }
                line.append(' ').append(name).append('=').append(got);
            }
            System.out.println(line);
        }
        // the words of the two refusals of an answer
        for (Object each : new Object[] { null, "text" }) {
            answer = each;
            try {
                numbers.i();
            }
            catch (RuntimeException ex) {
                System.out.println(ex);
            }
        }
        answer = 5;
        try {
            numbers.text();
        }
        catch (RuntimeException ex) {
            System.out.println(ex);
        }
    }
}
