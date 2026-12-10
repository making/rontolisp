// The class of a proxy, the two questions of Proxy, and what newProxyInstance refuses.
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.Arrays;

public class Classes {

    public interface Open {
        String open();
    }

    public interface Wide {
        String wide();
    }

    interface Closed {
        String closed();
    }

    public interface IntM {
        int m();
    }

    public interface StringM {
        String m();
    }

    public interface ObjectM {
        Object m();
    }

    public interface VoidM {
        void m();
    }

    public sealed interface Sealed permits Only {
    }

    public non-sealed interface Only extends Sealed {
    }

    static class ByHand extends Proxy {
        ByHand(InvocationHandler h) {
            super(h);
        }

        InvocationHandler held() {
            return this.h;
        }
    }

    static InvocationHandler handler = (proxy, method, arguments) -> switch (method.getName()) {
        case "hashCode" -> 1;
        case "equals" -> proxy == arguments[0];
        default -> method.getName();
    };

    static Object made(Class<?>... interfaces) {
        return Proxy.newProxyInstance(Classes.class.getClassLoader(), interfaces, handler);
    }

    static String refused(Runnable call) {
        try {
            call.run();
            return "accepted";
        }
        catch (RuntimeException ex) {
            return ex.toString();
        }
    }

    public static void main(String[] args) throws Exception {
        Object one = made(Open.class);
        Object again = made(Open.class);
        Object two = made(Open.class, Wide.class);
        Object swapped = made(Wide.class, Open.class);
        Object closed = made(Closed.class, Open.class);
        Object none = made();
        Class<?> type = one.getClass();
        System.out.println(Proxy.isProxyClass(type) + " " + Proxy.isProxyClass(Open.class) + " "
                + Proxy.isProxyClass(Proxy.class) + " " + Proxy.isProxyClass(ByHand.class) + " "
                + Proxy.isProxyClass(Object[].class) + " " + Proxy.isProxyClass(int.class));
        System.out.println((type == again.getClass()) + " " + (type == two.getClass()) + " "
                + (two.getClass() == swapped.getClass()) + " " + (one == again) + " " + one.equals(again));
        System.out.println(Arrays.toString(type.getInterfaces()) + " " + Arrays.toString(two.getClass().getInterfaces()) + " "
                + Arrays.toString(swapped.getClass().getInterfaces()) + " " + Arrays.toString(none.getClass().getInterfaces()));
        System.out.println(type.getSuperclass() + " " + Modifier.toString(type.getModifiers()) + " "
                + Modifier.toString(closed.getClass().getModifiers()) + " " + type.isInterface() + " " + type.isSynthetic()
                + " " + type.getSimpleName().startsWith("$Proxy") + " " + (type.getEnclosingClass() == null) + " "
                + type.isAnonymousClass() + " " + type.isLocalClass() + " " + type.isMemberClass() + " " + type.isHidden());
        System.out.println(type.getName().replaceAll("[0-9]+", "N") + " " + closed.getClass().getName().replaceAll("[0-9]+", "N")
                + " " + closed.getClass().getPackageName().isEmpty() + " " + type.getPackageName().replaceAll("[0-9]+", "N")
                + " " + none.getClass().getName().replaceAll("[0-9]+", "N") + " " + type.getTypeName().replaceAll("[0-9]+", "N")
                + " " + type.getCanonicalName().replaceAll("[0-9]+", "N") + " " + type.toString().replaceAll("[0-9]+", "N"));
        System.out.println((one instanceof Proxy) + " " + (Proxy.getInvocationHandler(one) == handler) + " "
                + (Proxy.getInvocationHandler(none) == handler) + " " + none + " " + none.hashCode() + " " + none.equals(none)
                + " " + Open.class.isInstance(one) + " " + Wide.class.isInstance(one) + " " + Open.class.isAssignableFrom(type)
                + " " + Proxy.class.isAssignableFrom(type) + " " + Open.class.cast(one).open());
        System.out.println(refused(() -> Proxy.getInvocationHandler("text")) + " | "
                + refused(() -> Proxy.getInvocationHandler(null)) + " | " + refused(() -> Proxy.isProxyClass(null)) + " | "
                + refused(() -> Proxy.getInvocationHandler(new ByHand(handler))) + " | "
                + (new ByHand(handler).held() == handler) + " | " + refused(() -> new ByHand(null)));
        // the constructor a proxy class has, and its members
        Object byConstructor = type.getConstructor(InvocationHandler.class).newInstance(handler);
        System.out.println(type.getConstructors().length + " " + type.getConstructor(InvocationHandler.class).toString().replaceAll("[0-9]+", "N")
                + " " + (byConstructor.getClass() == type) + " " + ((Open) byConstructor).open() + " "
                + type.getMethod("open").toString().replaceAll("[0-9]+", "N") + " " + type.getMethod("open").invoke(one) + " "
                + Open.class.getMethod("open").invoke(one) + " " + type.getDeclaredFields().length + " "
                + type.getDeclaredMethods().length + " " + type.getMethods().length);
        @SuppressWarnings("deprecation")
        Class<?> asked = Proxy.getProxyClass(Classes.class.getClassLoader(), Open.class);
        System.out.println(asked == type);
        // what newProxyInstance refuses
        ClassLoader loader = Classes.class.getClassLoader();
        System.out.println(refused(() -> Proxy.newProxyInstance(loader, new Class<?>[] { Open.class }, null)));
        System.out.println(refused(() -> Proxy.newProxyInstance(loader, null, handler)));
        System.out.println(refused(() -> Proxy.newProxyInstance(loader, new Class<?>[] { Open.class, null }, handler)));
        System.out.println(refused(() -> Proxy.newProxyInstance(loader, new Class<?>[] { null }, null)));
        System.out.println(refused(() -> Proxy.newProxyInstance(loader, null, null)));
        System.out.println(refused(() -> made(String.class)));
        System.out.println(refused(() -> made(Open.class, Classes.class)));
        System.out.println(refused(() -> made(int.class)));
        System.out.println(refused(() -> made(Open[].class)));
        System.out.println(refused(() -> made(Open.class, Open.class)));
        System.out.println(refused(() -> made(Open.class, Wide.class, Open.class)));
        System.out.println(refused(() -> made(IntM.class, StringM.class)));
        System.out.println(refused(() -> made(StringM.class, ObjectM.class)) + " | "
                + refused(() -> made(ObjectM.class, StringM.class)));
        System.out.println(refused(() -> made(VoidM.class, ObjectM.class)));
        System.out.println(refused(() -> made(Sealed.class)));
        System.out.println(refused(() -> made(Only.class)));
        System.out.println(refused(() -> made(Deprecated.class)) + " | " + refused(() -> made(Override.class)));
        System.out.println(refused(() -> Proxy.newProxyInstance(null, new Class<?>[] { Runnable.class }, handler)));
        System.out.println(refused(() -> Proxy.newProxyInstance(null, new Class<?>[] { Open.class }, handler)));
        System.out.println(refused(() -> Proxy.newProxyInstance(ClassLoader.getSystemClassLoader(),
                new Class<?>[] { Open.class }, handler)) + " | "
                + refused(() -> Proxy.newProxyInstance(ClassLoader.getPlatformClassLoader(), new Class<?>[] { Open.class },
                        handler)));
        Object ofJdk = Proxy.newProxyInstance(null, new Class<?>[] { Runnable.class, CharSequence.class }, handler);
        System.out.println(((CharSequence) ofJdk).toString() + " " + Arrays.toString(ofJdk.getClass().getInterfaces()) + " "
                + (ofJdk.getClass().getClassLoader() == null) + " " + (type.getClassLoader() == loader));
    }
}
