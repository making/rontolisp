// The package and the modifiers of a proxy class of interfaces that are not public, and
// what a list of two such interfaces of two packages is refused with.
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;

public class Packages {

    public interface Mine {
        String mine();
    }

    static String masked(String name) {
        return name.replaceAll("[0-9]+", "N");
    }

    static void made(Class<?>... interfaces) {
        InvocationHandler handler = (proxy, method, arguments) -> method.getName();
        try {
            Object proxy = Proxy.newProxyInstance(Packages.class.getClassLoader(), interfaces, handler);
            Class<?> type = proxy.getClass();
            System.out.println(masked(type.getName()) + " " + Modifier.toString(type.getModifiers()) + " "
                    + masked(type.getPackageName()) + " " + proxy);
        }
        catch (RuntimeException ex) {
            System.out.println(ex);
        }
    }

    public static void main(String[] args) {
        made(Mine.class);
        made(p.Shown.hidden());
        made(Mine.class, p.Shown.hidden());
        made(p.Shown.nested());
        made(q.Other.hidden(), Mine.class);
        made(p.Shown.hidden(), q.Other.hidden());
        made(p.Shown.nested(), q.Other.hidden());
    }
}
