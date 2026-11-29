import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

// Reflection asked in part: methods found by a name alone, a constructor by its types, a
// field by its name, a type variable's bounds -- each answers its generic types as a JDK
// does where the program asks nothing else of them.
public class Asked {

    public static class Box<T extends Number> {

        public List<? extends T> items;

        public Box(List<T> items) {
        }

        public T first() {
            return null;
        }

        public <U extends Comparable<U>> Optional<U> best() throws IllegalStateException {
            return Optional.empty();
        }

        public void put(List<T> more) {
        }
    }

    public static void main(String[] args) throws Exception {
        String[] names = args.length > 0 ? args : new String[] { "first", "best", "put" };
        for (String name : names) {
            try {
                Method method = Box.class.getMethod(name);
                System.out.println(method.toGenericString());
                Type returned = method.getGenericReturnType();
                if (returned instanceof TypeVariable<?> variable) {
                    System.out.println(variable.getName() + " " + Arrays.toString(variable.getBounds()) + " of "
                            + variable.getGenericDeclaration());
                }
            }
            catch (NoSuchMethodException ex) {
                System.out.println("no " + ex.getMessage());
            }
        }
        System.out.println(Optional.class.getMethod(names.length > 1 ? "stream" : "get").toGenericString());
        Constructor<?> made = Box.class.getConstructor(List.class);
        System.out.println(made.toGenericString());
        System.out.println(Arrays.toString(made.getGenericParameterTypes()));
        System.out.println(StringBuilder.class.getConstructor(CharSequence.class).toGenericString());
        System.out.println(Box.class.getField("items").getGenericType());
    }
}
