// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package javax.xml.transform;

public class TransformerConfigurationException extends TransformerException {

    public TransformerConfigurationException() {
        super("Configuration Error");
    }

    public TransformerConfigurationException(String msg) {
        super(msg);
    }

    public TransformerConfigurationException(Throwable e) {
        super(e);
    }

    public TransformerConfigurationException(String msg, Throwable e) {
        super(msg, e);
    }

}
