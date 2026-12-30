// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package javax.xml.transform;

// What went wrong transforming: one made of another exception with no message of its own
// says that one, and one made with neither says nothing.
public class TransformerException extends Exception {

    public TransformerException(String message) {
        this(message, null);
    }

    public TransformerException(Throwable e) {
        super(e);
    }

    public TransformerException(String message, Throwable e) {
        super(message != null && !message.isEmpty() ? message : e == null ? "" : e.toString(), e);
    }

    public Throwable getException() {
        return getCause();
    }

}
