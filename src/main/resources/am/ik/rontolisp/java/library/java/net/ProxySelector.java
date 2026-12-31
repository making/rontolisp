// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.net;

import java.io.IOException;
import java.util.List;

// What a client asks which proxy a request goes through. The one a program starts with
// answers none, as a JDK's does where no system property names a proxy: a connection is
// the host's to make.
public abstract class ProxySelector {

    private static ProxySelector selector = new Fixed(null, true);

    public ProxySelector() {
    }

    public static ProxySelector getDefault() {
        return selector;
    }

    public static void setDefault(ProxySelector ps) {
        selector = ps;
    }

    /** A selector answering one address for the requests of http and https, or none. */
    public static ProxySelector of(InetSocketAddress proxyAddress) {
        return new Fixed(proxyAddress == null ? null : new Proxy(Proxy.Type.HTTP, proxyAddress), false);
    }

    public abstract List<Proxy> select(URI uri);

    public abstract void connectFailed(URI uri, SocketAddress sa, IOException ioe);

    private static final class Fixed extends ProxySelector {

        private final Proxy proxy;

        // whether it is the one a program starts with, which asks for a host
        private final boolean first;

        Fixed(Proxy proxy, boolean first) {
            this.proxy = proxy;
            this.first = first;
        }

        @Override
        public List<Proxy> select(URI uri) {
            if (uri == null) {
                throw new IllegalArgumentException(this.first ? "URI can't be null." : "URI can't be null");
            }
            String scheme = uri.getScheme();
            if (this.first && (scheme == null || uri.getHost() == null)) {
                throw new IllegalArgumentException("protocol = " + scheme + " host = " + uri.getHost());
            }
            if (scheme == null) {
                throw new IllegalArgumentException("protocol can't be null");
            }
            boolean web = scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https");
            return List.of(web && this.proxy != null ? this.proxy : Proxy.NO_PROXY);
        }

        @Override
        public void connectFailed(URI uri, SocketAddress sa, IOException ioe) {
            if (uri == null || sa == null || ioe == null) {
                throw new IllegalArgumentException("Arguments can't be null.");
            }
        }

    }

}
