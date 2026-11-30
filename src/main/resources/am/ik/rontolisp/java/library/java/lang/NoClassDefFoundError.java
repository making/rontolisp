// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.lang;

public class NoClassDefFoundError extends LinkageError {

    public NoClassDefFoundError() {
    }

    public NoClassDefFoundError(String message) {
        super(message);
    }

    private NoClassDefFoundError(String message, Throwable cause) {
        super(message, cause);
    }

    /**
     * What a later use of a class whose static initialization threw throws, made of the
     * run time's text after the class (rontolisp::%java-unusable): the message, then --
     * where the class kept what it threw -- the line of its cause, an
     * ExceptionInInitializerError of that text.
     */
    private static Throwable raised(String text) {
        String caption = "\nCaused by: java.lang.ExceptionInInitializerError: ";
        int at = text.indexOf(caption);
        return at < 0 ? new NoClassDefFoundError(text)
                : new NoClassDefFoundError(text.substring(0, at),
                        new ExceptionInInitializerError(text.substring(at + caption.length())));
    }
}
