// InvocationHandler.invokeDefault: what each argument is converted to, or refused with.
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

public class Converts {

    public interface P {
        default String i(int v) { return "int " + v; }
        default String z(boolean v) { return "boolean " + v; }
        default String c(char v) { return "char " + v; }
        default String j(long v) { return "long " + v; }
        default String d(double v) { return "double " + v; }
        default String f(float v) { return "float " + v; }
        default String b(byte v) { return "byte " + v; }
        default String bl(Long v) { return "Long " + v; }
        default String n(Number v) { return "Number " + v; }
        default String os(Object[] v) { return "Object[] " + v.length; }
    }

    static String tried(Object proxy, String name, Class<?> type, Object value) {
        try {
            Method m = P.class.getMethod(name, type);
            return String.valueOf(InvocationHandler.invokeDefault(proxy, m, value));
        }
        catch (Throwable ex) {
            String message = ex.getMessage();
            return ex.getClass().getSimpleName() + ": " + (message == null ? null : message.replaceAll(" \\(.*\\)$", " (..)"));
        }
    }

    public static void main(String[] args) {
        Object p = Proxy.newProxyInstance(Converts.class.getClassLoader(), new Class<?>[] { P.class }, (proxy, m, a) -> null);
        Object[][] cases = { { "i", int.class, true }, { "i", int.class, 'x' }, { "i", int.class, (byte) 1 }, { "i", int.class, 2.0f },
                { "z", boolean.class, 1 }, { "z", boolean.class, "true" }, { "z", boolean.class, Boolean.TRUE },
                { "c", char.class, 65 }, { "c", char.class, (byte) 65 }, { "c", char.class, 'q' },
                { "j", long.class, 'a' }, { "j", long.class, "x" }, { "j", long.class, 3 }, { "j", long.class, 3.0 },
                { "d", double.class, 1 }, { "d", double.class, 1L }, { "d", double.class, 1.5f }, { "d", double.class, 'a' },
                { "f", float.class, 2L }, { "f", float.class, 2.5 }, { "b", byte.class, 1 }, { "b", byte.class, (short) 1 },
                { "b", byte.class, (byte) 7 }, { "bl", Long.class, 1 }, { "bl", Long.class, null }, { "n", Number.class, 4 },
                { "n", Number.class, "s" }, { "os", Object[].class, new String[] { "a" } }, { "os", Object[].class, new int[1] } };
        for (Object[] each : cases) {
            System.out.println(each[0] + " " + (each[2] == null ? "null" : each[2].getClass().getSimpleName()) + " -> "
                    + tried(p, (String) each[0], (Class<?>) each[1], each[2]));
        }
    }
}
