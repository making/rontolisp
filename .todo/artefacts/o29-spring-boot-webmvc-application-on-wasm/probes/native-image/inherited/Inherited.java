import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.TreeSet;

import held.Alone;
import held.Kept;
import held.Under;

// What the public members of a class no reachability metadata names answer, where a class
// or an interface above it is named: the lists, and a lookup by a name computed where the
// program runs. The classes are a library's (held/), the metadata the program's.
public class Inherited {

    static String names(Method[] methods) {
        TreeSet<String> names = new TreeSet<>();
        for (Method method : methods) {
            names.add(method.getDeclaringClass().getSimpleName() + "." + method.getName() + "/" + method.getParameterCount());
        }
        return names.toString();
    }

    static String fields(Field[] fields) {
        TreeSet<String> names = new TreeSet<>();
        for (Field field : fields) {
            names.add(field.getDeclaringClass().getSimpleName() + "." + field.getName());
        }
        return names.toString();
    }

    static String found(java.util.concurrent.Callable<Object> asked) {
        try {
            Object answer = asked.call();
            return answer instanceof Method method ? method.getDeclaringClass().getSimpleName()
                    : answer instanceof Field field ? field.getDeclaringClass().getSimpleName() : String.valueOf(answer);
        }
        catch (Throwable e) {
            return e.getClass().getSimpleName();
        }
    }

    public static void main(String[] args) throws Exception {
        // names and classes no compiler folds
        String suffix = args.length == 0 ? "" : args[0];
        Object[] values = { new Under(), new Alone(), new Kept() };
        for (Object value : values) {
            Class<?> type = value.getClass();
            System.out.println(type.getSimpleName() + ": declared=" + names(type.getDeclaredMethods()) + " methods="
                    + names(type.getMethods()) + " declaredFields=" + fields(type.getDeclaredFields()) + " fields="
                    + fields(type.getFields()));
            StringBuilder line = new StringBuilder(type.getSimpleName() + ":");
            for (String name : new String[] { "kept", "plain", "own", "face", "toString", "hashCode", "equals", "getClass", "nothing" }) {
                String asked = name + suffix;
                Class<?>[] types = name.equals("kept") ? new Class<?>[] { String.class }
                        : name.equals("equals") ? new Class<?>[] { Object.class } : new Class<?>[0];
                line.append(' ').append(name).append('=').append(found(() -> type.getMethod(asked, types))).append('/')
                    .append(found(() -> type.getDeclaredMethod(asked, types)));
            }
            for (String name : new String[] { "count", "own", "nothing" }) {
                String asked = name + suffix;
                line.append(' ').append(name).append('=').append(found(() -> type.getField(asked))).append('/')
                    .append(found(() -> type.getDeclaredField(asked)));
            }
            System.out.println(line);
        }
    }
}
