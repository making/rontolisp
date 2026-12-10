// A proxy of an annotation interface read as a framework reads one, and a proxy of a
// generic type's interface whose handler calls the type's own methods by reflection.
import java.io.Serializable;
import java.lang.annotation.Annotation;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Proxy;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class Annotated {

    @Retention(RetentionPolicy.RUNTIME)
    @interface Mapping {
        String value() default "";

        String[] paths() default {};

        int order() default 0;

        Class<?> type() default Object.class;
    }

    @Mapping(value = "written", paths = { "a", "b" })
    static class Carrier {
    }

    interface Provided {
        Object provider();
    }

    static class Holder<T extends Comparable<T>> {
        Map<String, List<Integer>> map;

        List<? extends Number>[] lists;

        T held;

        Map.Entry<String, T> entry;
    }

    // an annotation of a type made of a map of its elements, as a framework synthesizes one
    static <A extends Annotation> A synthesized(Class<A> type, Map<String, Object> values) {
        InvocationHandler handler = (proxy, method, arguments) -> {
            switch (method.getName()) {
                case "annotationType":
                    return type;
                case "toString":
                    return "@" + type.getSimpleName() + values;
                case "hashCode":
                    return values.keySet().hashCode();
                case "equals":
                    if (!type.isInstance(arguments[0])) {
                        return false;
                    }
                    for (Method element : type.getDeclaredMethods()) {
                        Object mine = values.get(element.getName());
                        Object theirs = element.invoke(arguments[0]);
                        if (!(mine instanceof Object[] array ? Arrays.equals(array, (Object[]) theirs)
                                : mine.equals(theirs))) {
                            return false;
                        }
                    }
                    return true;
                default:
                    System.out.println("  asked " + method.getDeclaringClass().getSimpleName() + "." + method.getName()
                            + " " + method.getReturnType().getSimpleName() + " " + (arguments == null));
                    return values.get(method.getName());
            }
        };
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, handler));
    }

    // a type standing for another, each call handed on by reflection
    static Type wrapped(Type type, Class<?> kind, List<String> log) {
        InvocationHandler handler = (proxy, method, arguments) -> {
            log.add(method.getDeclaringClass().getSimpleName() + "." + method.getName());
            if (method.getName().equals("provider")) {
                return type;
            }
            return method.invoke(type, arguments);
        };
        return (Type) Proxy.newProxyInstance(Annotated.class.getClassLoader(),
                new Class<?>[] { kind, Provided.class, Serializable.class }, handler);
    }

    public static void main(String[] args) throws Exception {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("value", "written");
        values.put("paths", new String[] { "a", "b" });
        values.put("order", 0);
        values.put("type", Object.class);
        Mapping made = synthesized(Mapping.class, values);
        Mapping carried = Carrier.class.getAnnotation(Mapping.class);
        System.out.println(made.annotationType() + " " + made.value() + " " + Arrays.toString(made.paths()) + " "
                + made.order() + " " + made.type());
        Object held = made;
        System.out.println((held instanceof Annotation) + " " + (held instanceof Mapping) + " " + made + " "
                + made.equals(carried) + " " + carried.equals(made) + " " + made.equals("text") + " "
                + Proxy.isProxyClass(made.getClass()) + " " + Proxy.isProxyClass(carried.getClass()));
        // the elements a framework asks by reflection, of the proxy and of the annotation written
        for (String name : new String[] { "value", "paths", "order", "type" }) {
            Method element = Mapping.class.getDeclaredMethod(name);
            Object ofProxy = element.invoke(made);
            Object ofWritten = element.invoke(carried);
            System.out.println(name + " " + (ofProxy instanceof Object[] array ? Arrays.toString(array) : ofProxy) + " "
                    + (ofWritten instanceof Object[] array ? Arrays.toString(array) : ofWritten) + " "
                    + element.getReturnType().isInstance(ofProxy));
        }
        System.out.println(Annotation.class.getMethod("annotationType").invoke(made));

        // the four kinds of generic type behind a proxy
        List<String> log = new ArrayList<>();
        Type map = Holder.class.getDeclaredField("map").getGenericType();
        ParameterizedType parameterized = (ParameterizedType) wrapped(map, ParameterizedType.class, log);
        System.out.println(parameterized.getRawType() + " " + Arrays.toString(parameterized.getActualTypeArguments()) + " "
                + parameterized.getOwnerType() + " " + parameterized.getTypeName() + " " + parameterized + " "
                + parameterized.equals(map) + " " + map.equals(parameterized) + " " + (parameterized.hashCode() == map.hashCode())
                + " " + (((Provided) parameterized).provider() == map) + " " + (parameterized instanceof Serializable) + " "
                + (map instanceof Serializable));
        System.out.println(log);
        log.clear();
        Type entry = Holder.class.getDeclaredField("entry").getGenericType();
        ParameterizedType owned = (ParameterizedType) wrapped(entry, ParameterizedType.class, log);
        System.out.println(owned.getOwnerType() + " " + owned.getRawType() + " " + owned.getTypeName());
        Type lists = Holder.class.getDeclaredField("lists").getGenericType();
        GenericArrayType array = (GenericArrayType) wrapped(lists, GenericArrayType.class, log);
        System.out.println(array.getGenericComponentType() + " " + array.getTypeName() + " " + array);
        Type wild = ((ParameterizedType) array.getGenericComponentType()).getActualTypeArguments()[0];
        WildcardType wildcard = (WildcardType) wrapped(wild, WildcardType.class, log);
        System.out.println(Arrays.toString(wildcard.getUpperBounds()) + " " + Arrays.toString(wildcard.getLowerBounds()) + " "
                + wildcard.getTypeName());
        Type t = Holder.class.getDeclaredField("held").getGenericType();
        TypeVariable<?> variable = (TypeVariable<?>) wrapped(t, TypeVariable.class, log);
        System.out.println(variable.getName() + " " + Arrays.toString(variable.getBounds()) + " "
                + variable.getGenericDeclaration() + " " + variable.getTypeName() + " "
                + Arrays.toString(variable.getAnnotations()) + " " + variable.getAnnotation(Deprecated.class) + " "
                + variable.isAnnotationPresent(Deprecated.class) + " " + Arrays.toString(variable.getAnnotatedBounds()).length());
        System.out.println(log);
    }
}
