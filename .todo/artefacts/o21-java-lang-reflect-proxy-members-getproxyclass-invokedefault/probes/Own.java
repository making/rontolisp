// A proxy class's own members by reflection, Proxy.getProxyClass and
// InvocationHandler.invokeDefault.
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;

public class Own {

    public interface Open {
        String open();

        default String twice(String text) {
            return open() + text + text;
        }
    }

    public interface Below extends Open {
        default String deep() throws java.io.IOException {
            throw new java.io.IOException("deep");
        }

        default int sum(int a, long b) {
            return a + (int) b;
        }
    }

    public interface Over extends Open {
        @Override
        default String twice(String text) {
            return "over " + text;
        }
    }

    static String refused(Object... ignored) {
        return "";
    }

    interface Call {
        Object call() throws Throwable;
    }

    static String tried(Call call) {
        try {
            return String.valueOf(call.call());
        }
        catch (Throwable ex) {
            return ex.getClass().getName() + ": " + ex.getMessage();
        }
    }

    static final InvocationHandler HANDLER = (proxy, method, args) -> {
        if (method.isDefault()) {
            return InvocationHandler.invokeDefault(proxy, method, args);
        }
        return switch (method.getName()) {
            case "hashCode" -> 1;
            case "equals" -> proxy == args[0];
            case "toString" -> "proxy";
            default -> method.getName() + "!";
        };
    };

    static String members(Class<?> type) {
        TreeSet<String> methods = new TreeSet<>();
        for (Method each : type.getMethods()) {
            methods.add(each.toString().replaceAll("[0-9]+", "N"));
        }
        TreeSet<String> declared = new TreeSet<>();
        for (Method each : type.getDeclaredMethods()) {
            if (Modifier.isPublic(each.getModifiers())) {
                declared.add(each.toString().replaceAll("[0-9]+", "N"));
            }
        }
        List<String> constructors = new ArrayList<>();
        for (Constructor<?> each : type.getConstructors()) {
            constructors.add(each.toString().replaceAll("[0-9]+", "N"));
        }
        List<String> all = new ArrayList<>();
        for (Constructor<?> each : type.getDeclaredConstructors()) {
            all.add(each.toString().replaceAll("[0-9]+", "N"));
        }
        int publicFields = 0;
        for (java.lang.reflect.Field each : type.getDeclaredFields()) {
            if (Modifier.isPublic(each.getModifiers())) {
                publicFields++;
            }
        }
        return methods.size() + " " + methods + "\n  declared public " + declared + "\n  constructors " + constructors
                + " declared " + all + " fields public " + publicFields + " " + type.getFields().length;
    }

    static void section(Call call) {
        try {
            System.out.println(call.call());
        }
        catch (Throwable ex) {
            System.out.println(ex.getClass().getName() + ": " + ex.getMessage());
        }
    }

    public static void main(String[] args) throws Throwable {
        ClassLoader loader = Own.class.getClassLoader();
        Object open = Proxy.newProxyInstance(loader, new Class<?>[] { Open.class }, HANDLER);
        Object below = Proxy.newProxyInstance(loader, new Class<?>[] { Below.class }, HANDLER);
        Object over = Proxy.newProxyInstance(loader, new Class<?>[] { Over.class }, HANDLER);
        Object both = Proxy.newProxyInstance(loader, new Class<?>[] { Open.class, Over.class }, HANDLER);
        Class<?> type = open.getClass();
        section(() -> members(type));
        section(() -> members(below.getClass()));
        // by name
        section(() -> type.getMethod("open").toString().replaceAll("[0-9]+", "N") + " | "
                + type.getMethod("twice", String.class).toString().replaceAll("[0-9]+", "N") + " | "
                + type.getMethod("hashCode").toString().replaceAll("[0-9]+", "N") + " | "
                + type.getMethod("getClass").toString().replaceAll("[0-9]+", "N") + " | "
                + type.getMethod("open").getDeclaringClass().getName().replaceAll("[0-9]+", "N") + " | "
                + type.getDeclaredMethod("open").toString().replaceAll("[0-9]+", "N") + " | "
                + tried(() -> type.getMethod("nothing")) + " | " + tried(() -> type.getDeclaredMethod("getClass")));
        // calls by reflection
        section(() -> type.getMethod("open").invoke(open) + " " + type.getMethod("twice", String.class).invoke(open, "x")
                + " " + Open.class.getMethod("open").invoke(open) + " " + type.getMethod("hashCode").invoke(open) + " "
                + type.getMethod("toString").invoke(open) + " " + type.getMethod("equals", Object.class).invoke(open, open));
        // the constructor
        Constructor<?> constructor = type.getConstructors()[0];
        Object made = constructor.newInstance(HANDLER);
        section(() -> constructor.toString().replaceAll("[0-9]+", "N") + " " + Modifier.toString(constructor.getModifiers())
                + " " + Arrays.toString(constructor.getParameterTypes()) + " " + (made.getClass() == type) + " "
                + ((Open) made).open() + " " + (Proxy.getInvocationHandler(made) == HANDLER) + " "
                + (type.getDeclaredConstructor(InvocationHandler.class).equals(constructor)) + " "
                + tried(() -> constructor.newInstance((Object) null)) + " "
                + tried(() -> type.getConstructor()) + " " + tried(() -> type.getDeclaredConstructor()));
        // getProxyClass
        @SuppressWarnings("deprecation")
        Class<?> asked = Proxy.getProxyClass(loader, Open.class);
        @SuppressWarnings("deprecation")
        Class<?> twice = Proxy.getProxyClass(loader, Open.class, Over.class);
        section(() -> (asked == type) + " " + (twice == both.getClass()) + " " + Proxy.isProxyClass(asked) + " "
                + ((Open) asked.getConstructor(InvocationHandler.class).newInstance(HANDLER)).twice("y") + " "
                + tried(() -> Proxy.getProxyClass(loader, String.class)) + " | "
                + tried(() -> Proxy.getProxyClass(loader, Open.class, Open.class)) + " | "
                + tried(() -> Proxy.getProxyClass(loader, (Class<?>[]) null)) + " | "
                + tried(() -> Proxy.getProxyClass(loader)));
        // invokeDefault
        section(() -> ((Open) open).twice("a") + " " + ((Below) below).twice("b") + " " + ((Below) below).sum(2, 3L) + " "
                + tried(() -> ((Below) below).deep()) + " " + ((Over) over).twice("c") + " " + ((Open) both).twice("d"));
        Method twiceOfOpen = Open.class.getMethod("twice", String.class);
        Method open0 = Open.class.getMethod("open");
        Method sum = Below.class.getMethod("sum", int.class, long.class);
        section(() -> tried(() -> InvocationHandler.invokeDefault(over, twiceOfOpen, new Object[] { "e" })) + " | "
                + tried(() -> InvocationHandler.invokeDefault(open, open0, null)) + " | "
                + tried(() -> InvocationHandler.invokeDefault("text", twiceOfOpen, new Object[] { "e" })) + " | "
                + tried(() -> InvocationHandler.invokeDefault(null, twiceOfOpen, new Object[] { "e" })) + " | "
                + tried(() -> InvocationHandler.invokeDefault(open, null, new Object[] { "e" })) + " | "
                + tried(() -> InvocationHandler.invokeDefault(open, twiceOfOpen)) + " | "
                + tried(() -> InvocationHandler.invokeDefault(open, twiceOfOpen, (Object[]) null)) + " | "
                + tried(() -> InvocationHandler.invokeDefault(open, twiceOfOpen, "e", "f")) + " | "
                + tried(() -> InvocationHandler.invokeDefault(open, twiceOfOpen, 5)) + " | "
                + tried(() -> InvocationHandler.invokeDefault(open, twiceOfOpen, (Object) null)) + " | "
                + tried(() -> InvocationHandler.invokeDefault(below, sum, 1, 2L)) + " | "
                + tried(() -> InvocationHandler.invokeDefault(below, sum, 1, 2)) + " | "
                + tried(() -> InvocationHandler.invokeDefault(below, sum, 1, null)) + " | "
                + tried(() -> InvocationHandler.invokeDefault(open, sum, 1, 2L)) + " | "
                + tried(() -> InvocationHandler.invokeDefault(both, Over.class.getMethod("twice", String.class), "g")) + " | "
                + tried(() -> InvocationHandler.invokeDefault(both, twiceOfOpen, "h")));
        // a JDK interface's default method
        @SuppressWarnings("unchecked")
        java.util.function.Function<String, String> function = (java.util.function.Function<String, String>) Proxy
            .newProxyInstance(loader, new Class<?>[] { java.util.function.Function.class }, (proxy, method, arguments) -> method
                .isDefault() ? InvocationHandler.invokeDefault(proxy, method, arguments) : "f(" + arguments[0] + ")");
        section(() -> function.andThen(s -> s + "!").apply("z") + " " + function.compose((String s) -> s + "?").apply("w"));
        // a local interface
        interface Local {
            String local();
        }
        Object local = Proxy.newProxyInstance(loader, new Class<?>[] { Local.class }, HANDLER);
        section(() -> ((Local) local).local() + " " + local.getClass().getName().replaceAll("[0-9]+", "N") + " "
                + Modifier.toString(local.getClass().getModifiers()));
    }
}
