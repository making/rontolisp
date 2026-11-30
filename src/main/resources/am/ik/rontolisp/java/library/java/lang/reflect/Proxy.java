// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.lang.reflect;

// The questions a library asks of what might be a proxy. The subset makes no proxy class
// (newProxyInstance is not here), and an annotation is no proxy here: no class is one.
// The words of the refusals are JDK 25's.
public class Proxy implements java.io.Serializable {

    private Proxy() {
    }

    public static boolean isProxyClass(Class<?> type) {
        if (type == null) {
            throw new NullPointerException();
        }
        return false;
    }

    public static InvocationHandler getInvocationHandler(Object proxy) {
        if (isProxyClass(proxy.getClass())) {
            return null;
        }
        throw new IllegalArgumentException("not a proxy instance");
    }
}
