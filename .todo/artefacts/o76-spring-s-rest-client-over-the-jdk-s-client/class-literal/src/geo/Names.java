package geo;

public final class Names {

    public static boolean present(String name) {
        try {
            named(name, Names.class.getClassLoader());
            return true;
        }
        catch (ClassNotFoundException | LinkageError ex) {
            return false;
        }
    }

    public static Class<?> named(String name, ClassLoader loader) throws ClassNotFoundException {
        return Class.forName(name, false, loader);
    }

    public static String initialized(String name) {
        try {
            return Class.forName(name).getName();
        }
        catch (Throwable ex) {
            return ex.getClass().getName();
        }
    }
}
