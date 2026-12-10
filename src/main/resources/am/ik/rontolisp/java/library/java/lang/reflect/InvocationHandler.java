// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.lang.reflect;

// What a proxy hands its calls to (Proxy).
public interface InvocationHandler {

    Object invoke(Object proxy, Method method, Object[] args) throws Throwable;

    // the default method run on the proxy, as its class calling it through the interface
    // would; what it throws as it is (Proxy.invokedDefault)
    static Object invokeDefault(Object proxy, Method method, Object... args) throws Throwable {
        return Proxy.invokedDefault(proxy, method, args);
    }
}
