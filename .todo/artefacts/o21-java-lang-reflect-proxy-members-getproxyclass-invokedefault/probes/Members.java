// A proxy class's members by reflection where an entry declaring its list declares them.
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.Arrays;

public class Members {

    public interface Open {
        String open();
    }

    public interface Closed {
        String closed();
    }

    static Class<?>[] listed(Class<?>... types) {
        return Arrays.copyOf(types, types.length);
    }

    public static void main(String[] args) throws Exception {
        InvocationHandler handler = (proxy, method, arguments) -> method.getName() + "!";
        Object open = Proxy.newProxyInstance(Members.class.getClassLoader(), listed(Open.class), handler);
        Class<?> type = open.getClass();
        Object made = type.getConstructor(InvocationHandler.class).newInstance(handler);
        System.out.println(type.getMethod("open").invoke(open) + " " + ((Open) made).open() + " "
                + type.getMethod("open").toString().replaceAll("[0-9]+", "N") + " " + type.getConstructors().length);
        Object closed = Proxy.newProxyInstance(Members.class.getClassLoader(), listed(Closed.class), handler);
        try {
            System.out.println(closed.getClass().getMethod("closed"));
        }
        catch (Exception ex) {
            System.out.println(ex.getClass().getName());
        }
    }
}
