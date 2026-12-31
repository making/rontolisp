// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package org.xml.sax;

// What a SAX parser or a handler throws: one made of another exception says what that one
// says where it has no message of its own, and toString shows the other one after it.
public class SAXException extends Exception {

    public SAXException() {
    }

    public SAXException(String message) {
        super(message);
    }

    public SAXException(Exception e) {
        super(e);
    }

    public SAXException(String message, Exception e) {
        super(message, e);
    }

    @Override
    public String getMessage() {
        String message = super.getMessage();
        Throwable cause = super.getCause();
        return message == null && cause != null ? cause.getMessage() : message;
    }

    public Exception getException() {
        return (Exception) super.getCause();
    }

    @Override
    public Throwable getCause() {
        return super.getCause();
    }

    @Override
    public String toString() {
        Throwable cause = super.getCause();
        return cause == null ? super.toString() : super.toString() + "\n" + cause;
    }

}
