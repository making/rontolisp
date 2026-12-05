// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.util;

// What the run time raises is made of its message (raised), which a getter reads.
public class UnknownFormatConversionException extends IllegalFormatException {

    public UnknownFormatConversionException(String s) {
        super("Conversion = '" + Objects.requireNonNull(s) + "'");
    }

    private UnknownFormatConversionException(String message, Void raised) {
        super(message);
    }

    public String getConversion() {
        String message = getMessage();
        return message.substring(14, message.length() - 1);
    }

    /** The run time's, of its message: Conversion = 's'. */
    static UnknownFormatConversionException raised(String message) {
        return new UnknownFormatConversionException(message, null);
    }
}
