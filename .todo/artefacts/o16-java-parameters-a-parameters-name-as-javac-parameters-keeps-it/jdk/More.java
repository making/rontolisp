import java.lang.reflect.*;
import java.util.*;

public class More {
    static class Base { Base(final String label, int... rest) { } Base() { } }
    class Inner { class Deeper { Deeper(long size) { } } }
    class InnerDefault { }
    static class StaticDefault { }
    enum Op { PLUS { int apply(int a) { return a; } }, MINUS(2) { int apply(int a) { return -a; } };
        Op() { } Op(final int weight) { } abstract int apply(int a); }
    record Boxed<T>(T value, List<T> rest) { Boxed { Objects.requireNonNull(value); } }
    record Tagged(String tag) { public Tagged(final String tag) { this.tag = tag; } public boolean equals(Object other) { return false; } }
    interface Visitor { void visit(String node); }
    static synchronized void sync(final Object lock, String text) { }
    String captured = "c";

    static void show(String label, Executable executable) {
        StringBuilder written = new StringBuilder(label);
        for (Parameter parameter : executable.getParameters()) {
            written.append(" [").append(parameter).append(' ').append(parameter.isNamePresent())
                .append(' ').append(parameter.getModifiers()).append(']');
        }
        System.out.println(written);
    }

    void instance() throws Exception {
        String local = "l";
        class LocalInInstance { LocalInInstance(int n) { } }
        class LocalCapturing { LocalCapturing(int n) { System.out.print(local); } }
        Object anon = new Base("x") { };
        Object anonFinal = new Base() { public String toString() { return local + captured; } };
        Object anonInner = new Inner() { };
        Object visitor = new Visitor() { public void visit(String node) { } };
        for (Constructor<?> c : LocalInInstance.class.getDeclaredConstructors()) show("LocalInInstance", c);
        for (Constructor<?> c : LocalCapturing.class.getDeclaredConstructors()) show("LocalCapturing", c);
        for (Constructor<?> c : anon.getClass().getDeclaredConstructors()) show("anon", c);
        for (Constructor<?> c : anonFinal.getClass().getDeclaredConstructors()) show("anonFinal", c);
        for (Constructor<?> c : anonInner.getClass().getDeclaredConstructors()) show("anonInner", c);
        for (Constructor<?> c : visitor.getClass().getDeclaredConstructors()) show("visitor", c);
        show("visitor.visit", visitor.getClass().getDeclaredMethod("visit", String.class));
    }

    public static void main(String[] args) throws Exception {
        new More().instance();
        for (Constructor<?> c : Base.class.getDeclaredConstructors()) show("Base" + c.getParameterCount(), c);
        for (Constructor<?> c : Inner.Deeper.class.getDeclaredConstructors()) show("Deeper", c);
        for (Constructor<?> c : InnerDefault.class.getDeclaredConstructors()) show("InnerDefault", c);
        for (Constructor<?> c : StaticDefault.class.getDeclaredConstructors()) show("StaticDefault", c);
        for (Constructor<?> c : More.class.getDeclaredConstructors()) show("More", c);
        for (Constructor<?> c : Op.class.getDeclaredConstructors()) show("Op" + c.getParameterCount(), c);
        for (Constructor<?> c : Op.PLUS.getClass().getDeclaredConstructors()) show("Op.PLUS", c);
        for (Constructor<?> c : Op.MINUS.getClass().getDeclaredConstructors()) show("Op.MINUS", c);
        show("Op.PLUS.apply", Op.PLUS.getClass().getDeclaredMethod("apply", int.class));
        for (Constructor<?> c : Boxed.class.getDeclaredConstructors()) show("Boxed", c);
        show("Boxed.equals", Boxed.class.getDeclaredMethod("equals", Object.class));
        for (Constructor<?> c : Tagged.class.getDeclaredConstructors()) show("Tagged", c);
        show("Tagged.equals", Tagged.class.getDeclaredMethod("equals", Object.class));
        show("sync", More.class.getDeclaredMethod("sync", Object.class, String.class));
        show("Op.valueOf", Op.class.getMethod("valueOf", String.class));
        show("Visitor.visit", Visitor.class.getMethod("visit", String.class));
        System.out.println(More.class.getDeclaredMethod("sync", Object.class, String.class).getParameters()[0].getName().length());
    }
}
