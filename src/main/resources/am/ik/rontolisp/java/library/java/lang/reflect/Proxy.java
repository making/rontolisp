// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.lang.reflect;

// What a proxy class is under. A proxy class is Java source the lowering writes where the
// program is compiled, one a list of interfaces it knows: a list a call writes as class
// literals, and the lists reachability metadata declares ({"type": {"proxy": [..]}}), as
// GraalVM's native image asks for them. Each of its methods hands the call to the handler
// with the Method its class found once; equals, hashCode and toString are this class's, one
// for every proxy class. A list the lowering knows no class of is refused by name where the
// program asks for it, after what a JDK refuses of it. An annotation is no proxy here. The
// words of the refusals a JDK has too are JDK 25's.
public class Proxy implements java.io.Serializable {

    protected InvocationHandler h;

    // whether the object's class is a proxy class: one the lowering wrote, and no class a
    // program put under this one
    private boolean written;

    protected Proxy(InvocationHandler h) {
        if (h == null) {
            throw new NullPointerException();
        }
        this.h = h;
    }

    // what a proxy class makes its instance with
    Proxy(InvocationHandler h, boolean written) {
        this.h = h;
        this.written = written;
    }

    // the loader is not asked: a class has one proxy class a list, whatever loader is given
    public static Object newProxyInstance(ClassLoader loader, Class<?>[] interfaces, InvocationHandler h) {
        if (h == null) {
            throw new NullPointerException();
        }
        int count = interfaces.length;
        Object made = proxy0(interfaces, h, count);
        if (made != null) {
            return made;
        }
        StringBuilder names = new StringBuilder();
        for (int index = 0; index < count; index++) {
            Class<?> type = interfaces[index];
            if (!type.isInterface()) {
                throw new IllegalArgumentException(type.getName() + " is not an interface");
            }
            if (sealed0(type)) {
                throw new IllegalArgumentException(type.getName() + " is a sealed interface");
            }
            for (int before = 0; before < index; before++) {
                if (interfaces[before] == type) {
                    throw new IllegalArgumentException("repeated interface: " + type.getName());
                }
            }
            names.append(index == 0 ? "\"" : ", \"").append(type.getName()).append('"');
        }
        throw new UnsupportedOperationException("newProxyInstance of the interfaces [" + names
                + "], which no reachability metadata declares ({\"type\": {\"proxy\": [" + names
                + "]}} in a reflection section), is not supported by the experimental Java subset");
    }

    // an instance of the proxy class of a list the lowering knows, of that many interfaces,
    // or what a JDK refuses the list with; null for any other list
    private static native Object proxy0(Class<?>[] interfaces, InvocationHandler h, int count);

    // whether a class is a sealed interface
    private static native boolean sealed0(Class<?> type);

    public static boolean isProxyClass(Class<?> type) {
        if (type == null) {
            throw new NullPointerException();
        }
        return proxied0(type);
    }

    // whether a class is one the lowering wrote for a list
    private static native boolean proxied0(Class<?> type);

    public static InvocationHandler getInvocationHandler(Object proxy) {
        if (proxy == null) {
            throw new NullPointerException();
        }
        InvocationHandler handler = handler0(proxy);
        if (handler == null) {
            throw new IllegalArgumentException("not a proxy instance");
        }
        return handler;
    }

    // handlerOf(proxy), or null in a program that has no proxy class: no object is a proxy
    // there, and the program holds neither the test nor the fields
    private static native InvocationHandler handler0(Object proxy);

    // The handler of an instance of a proxy class, null of any other object.
    static InvocationHandler handlerOf(Object proxy) {
        return proxy instanceof Proxy made && made.written ? made.h : null;
    }

    // An instance of a proxy class hands its handler equals, hashCode and toString too, with
    // Object's Method whatever interface declares them again (the specification's words). An
    // instance of a class a program put under this one keeps Object's.
    @Override
    public int hashCode() {
        return written ? (Integer) handed(this, OfObject.METHODS[0], null) : super.hashCode();
    }

    @Override
    public boolean equals(Object other) {
        return written ? (Boolean) handed(this, OfObject.METHODS[1], new Object[] { other }) : super.equals(other);
    }

    @Override
    public String toString() {
        return written ? (String) handed(this, OfObject.METHODS[2], null) : super.toString();
    }

    // Object's three methods, found once for every proxy class.
    private static final class OfObject {

        static final Method[] METHODS = found();

        private static Method[] found() {
            try {
                return new Method[] { Object.class.getDeclaredMethod("hashCode"),
                        Object.class.getDeclaredMethod("equals", Object.class),
                        Object.class.getDeclaredMethod("toString") };
            }
            catch (NoSuchMethodException missing) {
                throw new IllegalStateException(missing);
            }
        }
    }

    // What a method of a proxy class answers where no interface's method of its signature
    // declares a checked exception every other one lets through: the handler's answer; what
    // the handler throws as it is where unchecked, wrapped where not.
    static Object handed(Proxy proxy, Method method, Object[] args) {
        try {
            return proxy.h.invoke(proxy, method, args);
        }
        catch (RuntimeException | Error thrown) {
            throw thrown;
        }
        catch (Throwable thrown) {
            throw new UndeclaredThrowableException(thrown);
        }
    }

    // The handler's answer and what it throws as they are: a method of a proxy class that
    // lets checked exceptions through tells them from the others itself.
    static Object passed(Proxy proxy, Method method, Object[] args) throws Throwable {
        return proxy.h.invoke(proxy, method, args);
    }
}
