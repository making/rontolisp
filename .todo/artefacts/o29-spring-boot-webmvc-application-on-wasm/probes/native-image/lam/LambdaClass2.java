package lam;

import java.io.Serializable;
import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.Supplier;

public class LambdaClass2 {

    interface Marker {
    }

    interface Task {

        void run();
    }

    static String cut(String name) {
        return name.replaceAll("\\$\\$Lambda.*", "\\$\\$Lambda..");
    }

    static Supplier<String> supplier(String captured) {
        return () -> captured;
    }

    static void tell(String label, Object value) {
        Class<?> type = value.getClass();
        System.out.println(label + ": name=" + cut(type.getName()) + " simple=" + cut(type.getSimpleName())
                + " canonical=" + type.getCanonicalName() + " typeName=" + cut(type.getTypeName()) + " text="
                + cut(type.toString()) + " package=" + type.getPackageName() + " modifiers=" + type.getModifiers()
                + " synthetic=" + type.isSynthetic() + " slash=" + (type.getName().indexOf('/') >= 0));
        System.out.println(label + ": interfaces=" + Arrays.toString(type.getInterfaces()) + " generic="
                + Arrays.toString(type.getGenericInterfaces()) + " declaredClasses="
                + type.getDeclaredClasses().length + " component=" + type.getComponentType() + " annotation="
                + type.isAnnotation() + " constants=" + Arrays.toString(type.getEnumConstants()) + " proxy="
                + Proxy.isProxyClass(type) + " equal=" + type.equals(value.getClass()) + " same="
                + (type == value.getClass()) + " hash=" + (type.hashCode() == value.getClass().hashCode()));
        StringBuilder annotations = new StringBuilder();
        for (Annotation annotation : type.getAnnotations()) {
            annotations.append(annotation.annotationType().getName()).append(' ');
        }
        System.out.println(label + ": annotations=[" + annotations + "] declared="
                + type.getDeclaredAnnotations().length);
        try {
            TreeSet<String> names = new TreeSet<>();
            for (Method method : type.getMethods()) {
                names.add(method.getDeclaringClass().getSimpleName().replaceAll("\\$\\$Lambda.*", "L") + "."
                        + method.getName());
            }
            System.out.println(label + ": methods=" + names);
        }
        catch (Throwable e) {
            System.out.println(label + ": methods " + e.getClass().getName());
        }
        try {
            System.out.println(label + ": declared=" + type.getDeclaredMethods().length + " "
                    + type.getDeclaredFields().length + " " + type.getDeclaredConstructors().length);
        }
        catch (Throwable e) {
            System.out.println(label + ": declared " + e.getClass().getName());
        }
        String text = value.toString();
        int at = text.indexOf('@');
        System.out.println(label + ": toString=" + cut(at < 0 ? text : text.substring(0, at)) + " at=" + (at >= 0)
                + " hashText=" + (at >= 0 && text.substring(at + 1).equals(Integer.toHexString(value.hashCode())))
                + " identity=" + (value.hashCode() == System.identityHashCode(value)) + " equals="
                + value.equals(value));
    }

    public static void main(String[] args) {
        Task task = () -> { };
        Function<String, Integer> length = String::length;
        Task marked = (Task & Marker) () -> { };
        Task serializable = (Task & Serializable) () -> { };
        Supplier<String> one = supplier("a");
        Supplier<String> two = supplier("b");
        tell("task", task);
        tell("reference", length);
        tell("marked", marked);
        tell("serializable", serializable);
        tell("capturing", one);
        System.out.println("classes: " + (one.getClass() == two.getClass()) + " " + (one == two) + " "
                + (task.getClass() == marked.getClass()) + " " + Task.class.isAssignableFrom(task.getClass()) + " "
                + Marker.class.isAssignableFrom(marked.getClass()) + " " + Marker.class.isAssignableFrom(task.getClass())
                + " " + task.getClass().isInstance(task) + " " + task.getClass().isInstance(marked) + " "
                + Object.class.isAssignableFrom(task.getClass()) + " " + task.getClass().isAssignableFrom(Task.class));
        try {
            Class.forName(task.getClass().getName());
            System.out.println("found by its name");
        }
        catch (ClassNotFoundException e) {
            System.out.println("not found by its name");
        }
    }
}
