// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package javax.net.ssl;

// The cipher suites and the protocols a TLS connection would be limited to, the arrays
// copied both ways.
public class SSLParameters {

    private String[] cipherSuites;

    private String[] protocols;

    public SSLParameters() {
    }

    public SSLParameters(String[] cipherSuites) {
        setCipherSuites(cipherSuites);
    }

    public SSLParameters(String[] cipherSuites, String[] protocols) {
        setCipherSuites(cipherSuites);
        setProtocols(protocols);
    }

    private static String[] copy(String[] names) {
        return names == null ? null : names.clone();
    }

    public String[] getCipherSuites() {
        return copy(cipherSuites);
    }

    public void setCipherSuites(String[] cipherSuites) {
        this.cipherSuites = copy(cipherSuites);
    }

    public String[] getProtocols() {
        return copy(protocols);
    }

    public void setProtocols(String[] protocols) {
        this.protocols = copy(protocols);
    }

}
