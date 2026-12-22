package app;

import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.concurrent.Callable;

public class Main {

    static String tried(Callable<Object> asked) {
        try {
            return String.valueOf(asked.call());
        }
        catch (Throwable ex) {
            return ex.getClass().getName();
        }
    }

    public static void main(String[] args) throws Exception {
        Class<?> c = geo.Adapter.class;
        System.out.println("1 " + c.getName() + " " + c.getSimpleName() + " " + Modifier.toString(c.getModifiers()) + " "
                + c.getPackageName());
        System.out.println("2 " + c.isAssignableFrom(String.class) + " " + c.isAssignableFrom(c) + " " + c.isInstance("x")
                + " " + c.getSuperclass().getName() + " " + Arrays.toString(c.getInterfaces()) + " " + c.isInterface());
        System.out.println("3 " + geo.Guard.class.isAssignableFrom(geo.Watch.class) + " "
                + geo.Watch.class.getSuperclass().getName() + " " + Arrays.toString(geo.Watch.class.getInterfaces()) + " "
                + Comparable.class.isAssignableFrom(geo.Watch.class) + " " + Object.class.isAssignableFrom(geo.Watch.class)
                + " " + (geo.Watch.class.getSuperclass() == geo.Guard.class));
        System.out.println("4 " + (geo.Names.named("geo.Adapter", Main.class.getClassLoader()) == c) + " "
                + geo.Names.present("geo.Adapter") + " " + geo.Names.present("geo.Watch") + " " + geo.Names.present("geo.Under")
                + " " + geo.Names.present("org.marks.Gone"));
        System.out.println("5 " + geo.Names.initialized("geo.Adapter") + " " + geo.Names.initialized("geo.Watch") + " "
                + geo.Names.initialized("geo.Under"));
        System.out.println("6 " + tried(() -> c.getDeclaredMethods().length) + " "
                + tried(() -> c.getDeclaredFields().length) + " " + tried(() -> c.getDeclaredConstructors().length) + " "
                + tried(() -> c.getAnnotations().length) + " " + tried(() -> c.getMethod("name").getName()) + " "
                + tried(() -> geo.Guard.class.getDeclaredMethods().length) + " "
                + tried(() -> geo.Guard.class.getMethod("name").invoke(null)));
        System.out.println("7 " + tried(() -> geo.Adapter.name()) + " " + tried(() -> geo.Adapter.KEPT) + " "
                + tried(() -> geo.Watch.watch()) + " " + tried(() -> new geo.Watch()));
        System.out.println("8 " + geo.Adapter.class.getName() + " " + (geo.Adapter.class == c) + " "
                + tried(() -> c.getDeclaredConstructor().newInstance()) + " " + tried(() -> geo.Under.class.getName()) + " "
                + tried(() -> c.getTypeName()) + " " + tried(() -> c.toString()) + " " + tried(() -> c.hashCode() == c.hashCode()));
        Object held = "x";
        System.out.println("9 " + (held instanceof geo.Adapter) + " " + tried(() -> (geo.Adapter) null) + " "
                + tried(() -> (geo.Adapter) held) + " " + tried(() -> c.cast(null)) + " " + tried(() -> c.cast(held)) + " "
                + tried(() -> c.arrayType().getName()) + " " + tried(() -> new geo.Adapter[1].length) + " "
                + tried(() -> c.getEnclosingClass()) + " " + tried(() -> c.getDeclaredClasses().length) + " "
                + tried(() -> c.getClassLoader() == Main.class.getClassLoader()));
    }
}
