public class Asks {

    static String named(String name) {
        return new StringBuilder(name).toString();
    }

    static String tried(Class<?> type, String name, Class<?>... parameters) {
        try {
            return type.getMethod(named(name), parameters).toString();
        }
        catch (NoSuchMethodException e) {
            return "NoSuchMethodException: " + e.getMessage();
        }
    }

    public static void main(String[] args) throws Exception {
        System.out.println(tried(Class.class, "isRecord") + " | " + tried(Class.class, "noSuchMethod") + " | "
                + tried(java.lang.reflect.Method.class, "getParameterCount") + " | "
                + tried(Class.class, "forName", String.class) + " | " + tried(Class.class, "getTypeParameters")
                + " | " + tried(java.lang.reflect.Method.class, "getAnnotations") + " | "
                + tried(java.lang.reflect.Method.class, "nothing"));
    }
}
