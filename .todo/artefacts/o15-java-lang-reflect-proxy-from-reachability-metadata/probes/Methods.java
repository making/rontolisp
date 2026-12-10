// Which Method a proxy hands its handler, and InvocationHandler.invokeDefault.
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;

public class Methods {

    interface A {
        String m();

        String only();

        default String fallback() {
            return "A's fallback";
        }
    }

    interface B {
        String m();

        default String fallback() {
            return "B's fallback";
        }
    }

    interface C extends A {
        String c();
    }

    interface D extends A {
        String m();
    }

    interface Texted {
        String toString();

        boolean equals(Object other);

        int hashCode();

        String name();
    }

    interface Box<T> {
        T get();

        void put(T value);
    }

    interface StringBox extends Box<String> {
        String get();

        void put(String value);
    }

    interface Wide {
        Object get();
    }

    interface Hidden {
        private String secret() {
            return "secret";
        }

        default String open() {
            return secret() + " opened";
        }

        static String fixed() {
            return "fixed";
        }
    }

    static List<Method> seen = new ArrayList<>();

    static InvocationHandler naming = (proxy, method, arguments) -> {
        seen.add(method);
        String text = method.getDeclaringClass().getSimpleName() + "." + method.getName()
                + Arrays.toString(method.getParameterTypes()) + ":" + method.getReturnType().getSimpleName();
        return switch (method.getName()) {
            case "hashCode" -> 1;
            case "equals" -> true;
            case "put" -> null;
            default -> text;
        };
    };

    static Object made(Class<?>... interfaces) {
        return Proxy.newProxyInstance(Methods.class.getClassLoader(), interfaces, naming);
    }

    @SuppressWarnings("unchecked")
    public static void main(String[] args) throws Throwable {
        // a method two interfaces declare is the first interface's that has it
        System.out.println(((A) made(A.class, B.class)).m() + " " + ((B) made(A.class, B.class)).m());
        System.out.println(((A) made(B.class, A.class)).m() + " " + ((B) made(B.class, A.class)).m());
        System.out.println(((A) made(A.class, B.class)).fallback() + " " + ((B) made(B.class, A.class)).fallback());
        // inherited through an interface above, redeclared below
        System.out.println(((C) made(C.class, B.class)).m() + " " + ((B) made(B.class, C.class)).m() + " "
                + ((C) made(C.class)).only() + " " + ((C) made(C.class)).c());
        System.out.println(((D) made(D.class)).m() + " " + ((A) made(D.class)).m() + " " + ((A) made(A.class, D.class)).m()
                + " " + ((D) made(A.class, D.class)).m() + " " + ((A) made(D.class, A.class)).m() + " "
                + ((D) made(D.class)).only());
        // Object's three, declared again by an interface, are Object's
        Texted texted = (Texted) made(Texted.class);
        System.out.println(texted.toString() + " " + texted.name());
        seen.clear();
        texted.hashCode();
        texted.equals(null);
        System.out.println(seen.get(0).getDeclaringClass().getName() + " " + seen.get(1).getDeclaringClass().getName());
        // a generic interface's methods, and a narrower one's
        Box<String> box = (Box<String>) made(Box.class);
        System.out.println(box.get());
        seen.clear();
        box.put("x");
        System.out.println(seen.get(0));
        StringBox strings = (StringBox) made(StringBox.class);
        Box<String> wide = strings;
        System.out.println(strings.get() + " " + wide.get());
        seen.clear();
        strings.put("x");
        wide.put("y");
        System.out.println(seen);
        Object both = made(StringBox.class, Wide.class);
        System.out.println(((StringBox) both).get() + " " + ((Wide) both).get() + " " + ((Box<?>) both).get());
        both = made(Wide.class, StringBox.class);
        System.out.println(((StringBox) both).get() + " " + ((Wide) both).get() + " " + ((Box<?>) both).get());
        // the same Method each time, and equal to the interface's own
        A a = (A) made(A.class);
        seen.clear();
        a.m();
        a.m();
        a.toString();
        System.out.println((seen.get(0) == seen.get(1)) + " " + seen.get(0).equals(seen.get(1)) + " "
                + seen.get(0).equals(A.class.getMethod("m")) + " " + seen.get(2).equals(Object.class.getMethod("toString"))
                + " " + seen.get(0) + " | " + seen.get(2));
        // a private and a static method are no proxy's; a default method calling the private one
        Hidden hidden = (Hidden) made(Hidden.class);
        System.out.println(hidden.open() + " " + Hidden.fixed());
        // a functional interface of the JDK, its default methods the handler's too
        Function<String, String> function = (Function<String, String>) made(Function.class);
        System.out.println(function.apply("x"));
        seen.clear();
        try {
            function.andThen(null);
        }
        catch (ClassCastException ex) {
            System.out.println(seen + " ClassCastException");
        }
        Runnable runnable = (Runnable) made(Runnable.class, Comparable.class);
        seen.clear();
        runnable.run();
        String compared;
        try {
            compared = "" + ((Comparable<String>) runnable).compareTo("x");
        }
        catch (ClassCastException ex) {
            compared = "ClassCastException";
        }
        System.out.println(seen + " " + compared);
    }
}
