// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package javax.net.ssl;

import java.security.NoSuchAlgorithmException;
import java.util.Objects;

// The TLS of a connection is the host's, so there is no context of any protocol: a library
// that would hand one to its HTTP client where it is configured with keys of its own is
// told so where it asks for it.
public class SSLContext {

    private SSLContext() {
    }

    public static SSLContext getInstance(String protocol) throws NoSuchAlgorithmException {
        Objects.requireNonNull(protocol, "null protocol name");
        throw none();
    }

    public static SSLContext getDefault() throws NoSuchAlgorithmException {
        throw none();
    }

    private static NoSuchAlgorithmException none() {
        return new NoSuchAlgorithmException("an SSLContext is not supported by the experimental Java subset yet:"
                + " the TLS of a connection is the host's");
    }

}
