// What native-image answers for a proxy with and without an entry of reachability
// metadata: a list of interfaces written as constants where the proxy is made, and a list
// computed where the program runs.
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.Arrays;

public class Native {

    public interface Na {
        String a();
    }

    public interface Nb {
        String b();
    }

    public interface Nc {
        String c();
    }

    public interface Nd {
        String d();
    }

    public interface Ne {
        String e();
    }

    public interface Nf {
        String f();
    }

    static class Gate {
        static String open() {
            return "opened";
        }
    }

    static final InvocationHandler HANDLER = (proxy, method, arguments) -> switch (method.getName()) {
        case "hashCode" -> 1;
        case "equals" -> proxy == arguments[0];
        default -> method.getDeclaringClass().getSimpleName() + "." + method.getName();
    };

    static final Class<?>[] POOL = { Na.class, Nb.class, Nc.class, Nd.class, Ne.class, Nf.class, Runnable.class,
            Comparable.class };

    // a list no analysis of the program knows: picked by the digits of an argument
    static Class<?>[] picked(String digits) {
        Class<?>[] interfaces = new Class<?>[digits.length()];
        for (int i = 0; i < interfaces.length; i++) {
            interfaces[i] = POOL[digits.charAt(i) - '0'];
        }
        return interfaces;
    }

    static String described(Object proxy) {
        return proxy + " " + Proxy.isProxyClass(proxy.getClass()) + " " + Arrays.toString(proxy.getClass().getInterfaces())
                + " " + (Proxy.getInvocationHandler(proxy) == HANDLER) + " " + proxy.getClass().getSuperclass().getName()
                + " " + java.lang.reflect.Modifier.toString(proxy.getClass().getModifiers());
    }

    static void computed(String digits, ClassLoader loader) {
        try {
            System.out.println("computed " + digits + ": " + described(Proxy.newProxyInstance(loader, picked(digits), HANDLER)));
        }
        catch (Throwable ex) {
            System.out.println("computed " + digits + ": " + ex.getClass().getName() + ": " + ex.getMessage());
        }
    }

    public static void main(String[] args) {
        ClassLoader loader = Native.class.getClassLoader();
        // constants where the proxy is made
        try {
            Object one = Proxy.newProxyInstance(loader, new Class<?>[] { Nf.class }, HANDLER);
            System.out.println("constant: " + described(one) + " " + ((Nf) one).f());
        }
        catch (Throwable ex) {
            System.out.println("constant: " + ex.getClass().getName() + ": " + ex.getMessage());
        }
        try {
            Class<?>[] interfaces = { Nf.class, Na.class };
            Object two = Proxy.newProxyInstance(loader, interfaces, HANDLER);
            System.out.println("constant in a variable: " + described(two));
        }
        catch (Throwable ex) {
            System.out.println("constant in a variable: " + ex.getClass().getName() + ": " + ex.getMessage());
        }
        // computed lists: the argument's digits
        for (String digits : args[0].split(",")) {
            computed(digits, loader);
        }
        System.out.println(Gate.open());
        computed("3", loader);
        computed("6", null);
        computed("0", null);
    }
}
