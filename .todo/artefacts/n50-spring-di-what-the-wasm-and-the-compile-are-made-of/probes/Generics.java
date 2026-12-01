import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class Generics {

    static String kind(Type type) {
        if (type == null) {
            return "none";
        }
        if (type instanceof Class<?> plain) {
            return "C:" + plain.getName();
        }
        if (type instanceof ParameterizedType parameterized) {
            return "P:" + kind(parameterized.getRawType()) + "/" + kind(parameterized.getOwnerType()) + "<"
                    + kinds(parameterized.getActualTypeArguments()) + ">";
        }
        if (type instanceof TypeVariable<?> variable) {
            Object declaration = variable.getGenericDeclaration();
            String declared = declaration instanceof Class<?> c ? c.getName()
                    : declaration instanceof Method m ? m.getName() : declaration instanceof Constructor<?> k ? "new" : "?";
            return "V:" + variable.getName() + "@" + declared;
        }
        if (type instanceof WildcardType wildcard) {
            return "W:" + kinds(wildcard.getUpperBounds()) + "/" + kinds(wildcard.getLowerBounds());
        }
        if (type instanceof GenericArrayType array) {
            return "A:" + kind(array.getGenericComponentType());
        }
        return "?";
    }

    static String kinds(Type[] types) {
        List<String> each = new ArrayList<>();
        for (Type type : types) {
            each.add(kind(type));
        }
        return String.join(",", each);
    }

    static String variables(TypeVariable<?>[] variables) {
        List<String> each = new ArrayList<>();
        for (TypeVariable<?> variable : variables) {
            each.add(variable.getName() + ":" + kinds(variable.getBounds()) + "=" + variable.hashCode() % 1);
        }
        return String.join(";", each);
    }

    public static void main(String[] args) throws Exception {
        List<Class<?>> classes = List.of(java.util.Map.class, java.util.HashMap.class, java.util.Optional.class,
                java.util.stream.Stream.class, java.util.concurrent.CompletableFuture.class,
                java.util.stream.Collectors.class, java.util.EnumSet.class, java.util.TreeMap.class,
                java.util.Map.Entry.class, java.util.Collections.class, java.util.List.class, Enum.class,
                Comparable.class, java.util.Comparator.class, Integer.class, String.class, Class.class,
                java.util.ArrayList.class, java.util.concurrent.ConcurrentHashMap.class,
                java.util.function.Function.class, java.util.Iterator.class, java.util.EnumMap.class,
                java.util.AbstractMap.SimpleEntry.class, ThreadLocal.class, java.util.concurrent.atomic.AtomicReference.class,
                java.util.ServiceLoader.class, java.util.Properties.class, java.util.LinkedHashMap.class);
        for (Class<?> type : classes) {
            System.out.println("== " + type.toGenericString() + " | " + kind(type.getGenericSuperclass()) + " | "
                    + kinds(type.getGenericInterfaces()) + " | " + variables(type.getTypeParameters()));
            Method[] methods = type.getDeclaredMethods();
            List<String> lines = new ArrayList<>();
            for (Method method : methods) {
                if (!Modifier.isPublic(method.getModifiers())) {
                    continue;
                }
                lines.add(method.toGenericString() + " | " + kind(method.getGenericReturnType()) + " | "
                        + kinds(method.getGenericParameterTypes()) + " | " + kinds(method.getGenericExceptionTypes())
                        + " | " + variables(method.getTypeParameters()));
            }
            for (Constructor<?> constructor : type.getDeclaredConstructors()) {
                if (!Modifier.isPublic(constructor.getModifiers())) {
                    continue;
                }
                lines.add(constructor.toGenericString() + " | " + kinds(constructor.getGenericParameterTypes()) + " | "
                        + kinds(constructor.getGenericExceptionTypes()) + " | " + variables(constructor.getTypeParameters()));
            }
            for (Field field : type.getDeclaredFields()) {
                if (!Modifier.isPublic(field.getModifiers())) {
                    continue;
                }
                lines.add(field.toGenericString() + " | " + kind(field.getGenericType()));
            }
            lines.sort(null);
            for (String line : lines) {
                System.out.println(line);
            }
        }
    }
}
