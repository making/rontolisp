// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.util;

// What the run time raises is made of its message (raised), which a getter reads.
public class IllegalFormatWidthException extends IllegalFormatException {

    public IllegalFormatWidthException(int w) {
        super(Integer.toString(w));
    }

    private IllegalFormatWidthException(String message, Void raised) {
        super(message);
    }

    public int getWidth() {
        return Integer.parseInt(getMessage());
    }

    /** The run time's, of its message: the width. */
    static IllegalFormatWidthException raised(String message) {
        return new IllegalFormatWidthException(message, null);
    }
}
