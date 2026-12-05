// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.util;

// What a format refuses of an index of 0 or past an int: a class no program can name,
// as a JDK's (its message is a JDK's answer).
final class IllegalFormatArgumentIndexException extends IllegalFormatException {

    IllegalFormatArgumentIndexException(String message) {
        super(message);
    }
}
