// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.util;

// What the run time raises is made of its message (raised), which a getter reads.
public class DuplicateFormatFlagsException extends IllegalFormatException {

    public DuplicateFormatFlagsException(String f) {
        super("Flags = '" + Objects.requireNonNull(f) + "'");
    }

    private DuplicateFormatFlagsException(String message, Void raised) {
        super(message);
    }

    public String getFlags() {
        String message = getMessage();
        return message.substring(9, message.length() - 1);
    }

    /** The run time's, of its message: Flags = 'f'. */
    static DuplicateFormatFlagsException raised(String message) {
        return new DuplicateFormatFlagsException(message, null);
    }
}
