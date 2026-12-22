package app;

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
        System.out.println("a " + tried(() -> c.getGenericSuperclass()) + " " + tried(() -> c.getTypeParameters().length) + " "
                + tried(() -> Arrays.toString(c.getGenericInterfaces())) + " " + tried(() -> c.getDeclaredAnnotations().length)
                + " " + tried(() -> c.isAnnotationPresent(Deprecated.class)) + " " + tried(() -> c.getAnnotation(Deprecated.class))
                + " " + tried(() -> c.getPackageName()) + " " + tried(() -> c.isRecord()) + " " + tried(() -> c.isEnum()) + " "
                + tried(() -> c.getEnumConstants()) + " " + tried(() -> c.getComponentType()) + " "
                + tried(() -> c.getDeclaringClass()) + " " + tried(() -> c.isArray()));
    }
}
