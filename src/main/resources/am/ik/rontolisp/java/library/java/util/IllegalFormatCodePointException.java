// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.util;

// What the run time raises is made of its message (raised), which a getter reads.
public class IllegalFormatCodePointException extends IllegalFormatException {

    public IllegalFormatCodePointException(int c) {
        super("Code point = 0x" + Integer.toHexString(c));
    }

    private IllegalFormatCodePointException(String message, Void raised) {
        super(message);
    }

    public int getCodePoint() {
        return Integer.parseUnsignedInt(getMessage().substring(15), 16);
    }

    /** The run time's, of its message: Code point = 0x and the code point's 32 bits. */
    static IllegalFormatCodePointException raised(String message) {
        return new IllegalFormatCodePointException(message, null);
    }
}
