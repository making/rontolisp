import java.util.function.Supplier;

public class LamMembers {
    interface Named {
        String name();
    }

    static String tried(Supplier<Object> asked) {
        try {
            return String.valueOf(asked.get());
        }
        catch (RuntimeException e) {
            return e.getClass().getSimpleName();
        }
    }

    public static void main(String[] args) {
        Named named = () -> "ann";
        Object read = named;
        Class<?> type = named.getClass();
        // a lambda's text and the names of its class, read under its interface and as an Object
        System.out.println((read instanceof Named) + " " + read.toString().startsWith(type.getName() + "@") + " "
                + type.getName().equals(read.getClass().getName()) + " "
                + type.getSimpleName().equals(read.getClass().getSimpleName()));
        // what its class declares, its package, loader and array type
        System.out.println(tried(() -> type.getDeclaredMethods().length) + " " + tried(() -> type.getMethods().length)
                + " " + tried(() -> type.getDeclaredFields().length) + " " + tried(() -> type.getFields().length) + " "
                + tried(() -> type.getDeclaredConstructors().length) + " " + tried(() -> type.getConstructors().length)
                + " " + tried(() -> type.getPackageName()) + " "
                + tried(() -> type.getClassLoader() == LamMembers.class.getClassLoader())
                + " " + tried(() -> type.isSynthetic()) + " " + tried(() -> type.getRecordComponents()) + " "
                + tried(() -> type.arrayType().getName().startsWith("[L")) + " "
                + tried(() -> type.arrayType().getName().equals("[L" + type.getName() + ";")) + " "
                + tried(() -> java.lang.reflect.Array.newInstance(type, 2).getClass() == type.arrayType()) + " "
                + tried(() -> java.lang.reflect.Array.newInstance(type, 2) instanceof Named[]) + " "
                + tried(() -> java.lang.reflect.Array.newInstance(type, 2) instanceof Runnable[]) + " "
                + tried(() -> type.arrayType().getComponentType() == type) + " "
                + tried(() -> type.arrayType().getSimpleName().equals(type.getSimpleName() + "[]")));
    }
}
