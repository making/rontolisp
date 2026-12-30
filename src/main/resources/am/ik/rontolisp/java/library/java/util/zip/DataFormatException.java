// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.util.zip;

// Signals that a compressed data stream is malformed.
public class DataFormatException extends Exception {

    public DataFormatException() {
        super();
    }

    public DataFormatException(String s) {
        super(s);
    }
}
