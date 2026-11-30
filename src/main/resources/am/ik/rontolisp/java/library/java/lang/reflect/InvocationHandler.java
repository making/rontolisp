// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.lang.reflect;

// What a proxy hands its calls to. The subset makes no proxy (Proxy is not here): a
// class of a library implementing it compiles, and nothing calls it but its own code.
public interface InvocationHandler {

    Object invoke(Object proxy, Method method, Object[] args) throws Throwable;
}
