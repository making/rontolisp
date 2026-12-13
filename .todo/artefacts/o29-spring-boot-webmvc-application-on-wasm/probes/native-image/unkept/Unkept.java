import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Supplier;

// What a class answers of itself where no reachability metadata names it: its generic
// signatures, annotations, member classes and record components.
public class Unkept {

    @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
    @interface Marked {
    }

    @Marked
    static class Box<T> extends ArrayList<T> implements Supplier<T> {

        class Inner {
        }

        public T get() {
            return isEmpty() ? null : get(0);
        }
    }

    record Point(int x, List<String> names) {
    }

    static String tried(java.util.concurrent.Callable<Object> asked) {
        try {
            Object answer = asked.call();
            return answer instanceof Object[] array ? Arrays.toString(array) : String.valueOf(answer);
        }
        catch (Throwable e) {
            return e.getClass().getSimpleName();
        }
    }

    // a name without what only one JDK's own classes are called
    static String plain(String text) {
        return text.replaceAll("java\\.util\\.[A-Za-z]+\\$[A-Za-z$]+", "java.util.<nested>");
    }

    static void tell(String label, Class<?> type) {
        System.out.println(label + ": genericSuperclass=" + plain(tried(type::getGenericSuperclass)) + " superclass="
                + plain(tried(type::getSuperclass)) + " genericInterfaces=" + plain(tried(type::getGenericInterfaces))
                + " interfaces=" + plain(tried(type::getInterfaces)) + " typeParameters="
                + tried(type::getTypeParameters));
        System.out.println(label + ": annotations=" + tried(() -> type.getAnnotations().length) + " declaredAnnotations="
                + tried(() -> type.getDeclaredAnnotations().length) + " marked="
                + tried(() -> type.isAnnotationPresent(Marked.class)) + " declaredClasses="
                + tried(() -> type.getDeclaredClasses().length) + " classes=" + tried(() -> type.getClasses().length)
                + " record=" + type.isRecord() + " components="
                + tried(() -> type.getRecordComponents() == null ? "null" : type.getRecordComponents().length)
                + " enclosed=" + tried(() -> type.getEnclosingClass() != null) + " declared="
                + tried(() -> type.getDeclaringClass() != null));
    }

    // the type argument a collection's class gives its interface, as a framework walks to it
    static String element(Class<?> type, Class<?> wanted) {
        try {
            for (Class<?> searched = type; searched != null; searched = searched.getSuperclass()) {
                for (Type implemented : searched.getGenericInterfaces()) {
                    if (implemented instanceof java.lang.reflect.ParameterizedType parameterized
                            && parameterized.getRawType() == wanted) {
                        return plain(parameterized.getActualTypeArguments()[0].getTypeName());
                    }
                }
            }
            return "raw";
        }
        catch (Throwable e) {
            return e.getClass().getSimpleName();
        }
    }

    public static void main(String[] args) {
        Map<String, Integer> ordered = new LinkedHashMap<>();
        ordered.put("a", 1);
        tell("values", ordered.values().getClass());
        tell("keys", new TreeMap<>(ordered).keySet().getClass());
        tell("of", List.of(1, 2).getClass());
        tell("unmodifiable", Collections.unmodifiableList(new ArrayList<>(List.of(1))).getClass());
        tell("ArrayList", ArrayList.class);
        tell("Box", new Box<String>().getClass());
        tell("Point", new Point(1, List.of()).getClass());
        tell("Supplier", Supplier.class);
        System.out.println("element: " + element(ordered.values().getClass(), java.util.Collection.class) + " "
                + element(ArrayList.class, List.class) + " " + element(Box.class, Supplier.class) + " "
                + element(List.of(1, 2).getClass(), List.class));
    }
}
