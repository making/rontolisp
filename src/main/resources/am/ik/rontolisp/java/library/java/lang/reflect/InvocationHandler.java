// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.lang.reflect;

// What a proxy hands its calls to (Proxy). invokeDefault is not here.
public interface InvocationHandler {

    Object invoke(Object proxy, Method method, Object[] args) throws Throwable;
}
