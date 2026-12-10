// InvocationHandler.invokeDefault: the order of its refusals and the conversions of its
// arguments.
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

public class Defaults {

    public interface A {
        default String a(int n, String s) {
            return "A.a " + n + " " + s;
        }

        default void v() {
            throw new IllegalStateException("from v");
        }

        default int[] arr(int... xs) {
            return xs;
        }

        static String st() {
            return "st";
        }

        private String pr() {
            return "pr";
        }

        String abs();
    }

    public interface B extends A {
    }

    public interface C {
        default String c() {
            return "C.c";
        }
    }

    interface Call {
        Object call() throws Throwable;
    }

    static String tried(Call call) {
        try {
            Object answer = call.call();
            return answer instanceof int[] ints ? java.util.Arrays.toString(ints) : String.valueOf(answer);
        }
        catch (Throwable ex) {
            return ex.getClass().getName() + ": " + ex.getMessage();
        }
    }

    public static void main(String[] args) throws Throwable {
        ClassLoader loader = Defaults.class.getClassLoader();
        InvocationHandler handler = (proxy, method, arguments) -> "handled " + method.getName();
        Object a = Proxy.newProxyInstance(loader, new Class<?>[] { A.class }, handler);
        Object b = Proxy.newProxyInstance(loader, new Class<?>[] { B.class }, handler);
        Object c = Proxy.newProxyInstance(loader, new Class<?>[] { C.class, B.class }, handler);
        Method aa = A.class.getMethod("a", int.class, String.class);
        Method v = A.class.getMethod("v");
        Method arr = A.class.getMethod("arr", int[].class);
        Method st = A.class.getMethod("st");
        Method pr = A.class.getDeclaredMethod("pr");
        Method cc = C.class.getMethod("c");
        Method object = Object.class.getMethod("toString");
        System.out.println(tried(() -> InvocationHandler.invokeDefault(a, aa, 1, "x")) + " | "
                + tried(() -> InvocationHandler.invokeDefault(b, aa, 1, "x")) + " | "
                + tried(() -> InvocationHandler.invokeDefault(c, aa, 1, "x")) + " | "
                + tried(() -> InvocationHandler.invokeDefault(c, cc)) + " | "
                + tried(() -> InvocationHandler.invokeDefault(c, cc, (Object[]) null)) + " | "
                + tried(() -> InvocationHandler.invokeDefault(a, cc)) + " | "
                + tried(() -> InvocationHandler.invokeDefault(a, v)) + " | "
                + tried(() -> InvocationHandler.invokeDefault(a, arr, new int[] { 1, 2 })) + " | "
                + tried(() -> InvocationHandler.invokeDefault(a, arr, (Object) null)) + " | "
                + tried(() -> InvocationHandler.invokeDefault(a, st)) + " | "
                + tried(() -> InvocationHandler.invokeDefault(a, pr)) + " | "
                + tried(() -> InvocationHandler.invokeDefault(a, object)));
        System.out.println(tried(() -> InvocationHandler.invokeDefault(a, aa, 1L, "x")) + " | "
                + tried(() -> InvocationHandler.invokeDefault(a, aa, 'c', "x")) + " | "
                + tried(() -> InvocationHandler.invokeDefault(a, aa, (short) 3, "x")) + " | "
                + tried(() -> InvocationHandler.invokeDefault(a, aa, "1", "x")) + " | "
                + tried(() -> InvocationHandler.invokeDefault(a, aa, 1, 2)) + " | "
                + tried(() -> InvocationHandler.invokeDefault(a, aa, 1)) + " | "
                + tried(() -> InvocationHandler.invokeDefault("x", cc, 1)) + " | "
                + tried(() -> InvocationHandler.invokeDefault("x", null, 1)) + " | "
                + tried(() -> InvocationHandler.invokeDefault(null, null)) + " | "
                + tried(() -> InvocationHandler.invokeDefault(a, cc, 1)) + " | "
                + tried(() -> InvocationHandler.invokeDefault(a, A.class.getMethod("abs"), 1)) + " | "
                + tried(() -> InvocationHandler.invokeDefault(a, aa, 1.5, "x")));
    }
}
