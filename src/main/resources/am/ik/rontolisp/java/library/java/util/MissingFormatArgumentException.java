// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.util;

// What the run time raises is made of its message (raised), which a getter reads.
public class MissingFormatArgumentException extends IllegalFormatException {

    public MissingFormatArgumentException(String s) {
        super("Format specifier '" + Objects.requireNonNull(s) + "'");
    }

    private MissingFormatArgumentException(String message, Void raised) {
        super(message);
    }

    public String getFormatSpecifier() {
        String message = getMessage();
        return message.substring(18, message.length() - 1);
    }

    /** The run time's, of its message: Format specifier 's'. */
    static MissingFormatArgumentException raised(String message) {
        return new MissingFormatArgumentException(message, null);
    }
}
