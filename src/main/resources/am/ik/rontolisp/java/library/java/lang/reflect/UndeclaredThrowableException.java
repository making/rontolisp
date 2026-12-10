// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.lang.reflect;

// What a call of a proxy's method throws where the handler throws a checked exception
// none of the method's declarations lets through: that exception is its cause, and it has
// no message of its own unless given one.
public class UndeclaredThrowableException extends RuntimeException {

    public UndeclaredThrowableException(Throwable undeclaredThrowable) {
        super((String) null, undeclaredThrowable);
    }

    public UndeclaredThrowableException(Throwable undeclaredThrowable, String s) {
        super(s, undeclaredThrowable);
    }

    public Throwable getUndeclaredThrowable() {
        return getCause();
    }
}
