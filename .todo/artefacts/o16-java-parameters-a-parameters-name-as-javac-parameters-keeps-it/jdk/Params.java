import java.lang.reflect.*;
import java.util.*;
import java.util.function.*;

public class Params {
    interface Shape { int area(int width, final int height); default String named(String label) { return label; } static int twice(int value) { return value * 2; } }
    abstract static class Base<T> { abstract T make(T seed); }
    static class Impl extends Base<String> { String make(String seed) { return seed; } }
    class Inner { Inner(String label, final int count) { } void run(int times) { } }
    static class Nested { Nested(String label) { } Nested(int... values) { } }
    record Point(int x, int y) { }
    record Range(int low, int high) { Range { } }
    record Pair(String left, String right) { Pair(String left, String right) { this.left = left; this.right = right; } Pair(String both) { this(both, both); } }
    enum Size { SMALL("s", 1), LARGE("l", 2); Size(String code, int rank) { } }
    enum Plain { A, B }
    static <T extends Comparable<T>> T max(List<? extends T> items, final T fallback) { return fallback; }

    static void show(String label, Executable executable) {
        StringBuilder written = new StringBuilder(label);
        for (Parameter parameter : executable.getParameters()) {
            written.append(" [").append(parameter).append(' ').append(parameter.getName()).append(' ').append(parameter.isNamePresent())
                .append(' ').append(parameter.getModifiers()).append(' ').append(parameter.isImplicit()).append(' ').append(parameter.isSynthetic()).append(']');
        }
        System.out.println(written);
    }

    public static void main(String[] args) throws Exception {
        String captured = args.length > 0 ? args[0] : "c";
        class Local { Local(int n) { System.out.print(""); } String get() { return captured; } }
        Object anonymous = new Nested("x") { public String toString() { return captured; } };
        show("main", Params.class.getMethod("main", String[].class));
        show("area", Shape.class.getMethod("area", int.class, int.class));
        show("named", Shape.class.getMethod("named", String.class));
        show("twice", Shape.class.getMethod("twice", int.class));
        show("max", Params.class.getDeclaredMethod("max", List.class, Comparable.class));
        show("apply", Function.class.getMethod("apply", Object.class));
        for (Method method : Impl.class.getDeclaredMethods()) show("Impl." + method.getName() + Arrays.toString(method.getParameterTypes()) + " bridge=" + method.isBridge(), method);
        show("Base.make", Base.class.getDeclaredMethod("make", Object.class));
        for (Constructor<?> c : Inner.class.getDeclaredConstructors()) show("Inner", c);
        show("Inner.run", Inner.class.getDeclaredMethod("run", int.class));
        for (Constructor<?> c : Nested.class.getDeclaredConstructors()) show("Nested" + c.getParameterCount(), c);
        for (Constructor<?> c : Point.class.getDeclaredConstructors()) show("Point", c);
        show("Point.equals", Point.class.getDeclaredMethod("equals", Object.class));
        for (Constructor<?> c : Range.class.getDeclaredConstructors()) show("Range", c);
        for (Constructor<?> c : Pair.class.getDeclaredConstructors()) show("Pair" + c.getParameterCount(), c);
        for (Constructor<?> c : Size.class.getDeclaredConstructors()) show("Size", c);
        for (Constructor<?> c : Plain.class.getDeclaredConstructors()) show("Plain", c);
        show("Size.valueOf", Size.class.getMethod("valueOf", String.class));
        for (Constructor<?> c : Local.class.getDeclaredConstructors()) show("Local", c);
        for (Constructor<?> c : anonymous.getClass().getDeclaredConstructors()) show("Anonymous", c);
        Runnable lambda = () -> System.out.print("");
        BiFunction<Integer, Integer, Integer> add = (left, right) -> left + right;
        for (Method method : Params.class.getDeclaredMethods()) if (method.isSynthetic()) show("synthetic " + method.getName(), method);
        show("String.indexOf", String.class.getMethod("indexOf", String.class));
        for (Constructor<?> c : Params.class.getDeclaredConstructors()) show("Params", c);
    }
}
