// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
//
// A host and a port. A host written in numbers, or localhost, has its address; any
// other name has none here, where a JDK would look it up when the address is made: the
// host a socket connects or listens with looks it up then. A text a JDK refuses to look
// up (C's inet_aton forms, sixteen octets that are none) is unresolved, as an address
// made unresolved is. An address of sixteen octets prints in brackets, as a JDK 25
// printed it (.todo/artefacts/n79-*/README.md).
package java.net;

public class InetSocketAddress extends SocketAddress {

    private final String hostname;

    private final InetAddress address;

    private final int port;

    // Whether the name is the host's to look up where the address is used: made from a
    // name, not made unresolved.
    private final boolean lookup;

    private static int checked(int port) {
        if (port < 0 || port > 0xFFFF) {
            throw new IllegalArgumentException("port out of range:" + port);
        }
        return port;
    }

    public InetSocketAddress(int port) {
        this((InetAddress) null, port);
    }

    public InetSocketAddress(InetAddress addr, int port) {
        this.port = checked(port);
        this.address = addr == null ? new Inet4Address("0.0.0.0", new byte[4]) : addr;
        this.hostname = null;
        this.lookup = false;
    }

    public InetSocketAddress(String hostname, int port) {
        this.port = checked(port);
        if (hostname == null) {
            throw new IllegalArgumentException("hostname can't be null");
        }
        InetAddress found = null;
        boolean name = false;
        try {
            found = InetAddress.spelled(hostname);
            name = found == null && InetAddress.four(hostname, true) == null;
        }
        catch (UnknownHostException refused) {
            found = null;
        }
        this.address = found;
        this.hostname = found == null ? hostname : null;
        this.lookup = name;
    }

    private InetSocketAddress(int port, String hostname) {
        this.port = port;
        this.address = null;
        this.hostname = hostname;
        this.lookup = false;
    }

    // Whether a name without an address is the host's to look up where it is used.
    boolean looksUp() {
        return lookup;
    }

    // The same, for a class outside this package (HttpServing's ofName).
    static boolean ofName(InetSocketAddress address) {
        return address.lookup;
    }

    public static InetSocketAddress createUnresolved(String host, int port) {
        checked(port);
        if (host == null) {
            throw new IllegalArgumentException("hostname can't be null");
        }
        return new InetSocketAddress(port, host);
    }

    public final int getPort() {
        return port;
    }

    public final InetAddress getAddress() {
        return address;
    }

    public final String getHostName() {
        return address == null ? hostname : address.getHostName();
    }

    // The name, or the address in numbers: nothing is looked up.
    public final String getHostString() {
        return address == null ? hostname : address.name != null ? address.name : address.getHostAddress();
    }

    public final boolean isUnresolved() {
        return address == null;
    }

    public final boolean equals(Object o) {
        if (!(o instanceof InetSocketAddress)) {
            return false;
        }
        InetSocketAddress that = (InetSocketAddress) o;
        if (port != that.port) {
            return false;
        }
        if (address == null) {
            return that.address == null && hostname.equalsIgnoreCase(that.hostname);
        }
        return address.equals(that.address);
    }

    public final int hashCode() {
        return (address == null ? hostname.toLowerCase().hashCode() : address.hashCode()) + port;
    }

    public String toString() {
        if (address == null) {
            return hostname + "/<unresolved>:" + port;
        }
        String numbers = address.getHostAddress();
        return (address.name == null ? "" : address.name) + "/"
                + (address instanceof Inet6Address ? "[" + numbers + "]" : numbers) + ":" + port;
    }
}
