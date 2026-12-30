// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.net;

import java.util.Objects;

// Where a connection goes through: straight to its address, or a proxy of a kind at an
// address of its own.
public class Proxy {

    public enum Type {
        DIRECT, HTTP, SOCKS
    }

    public static final Proxy NO_PROXY = new Proxy();

    private final Type type;

    private final SocketAddress address;

    private Proxy() {
        this.type = Type.DIRECT;
        this.address = null;
    }

    public Proxy(Type type, SocketAddress sa) {
        if (type == Type.DIRECT || !(sa instanceof InetSocketAddress)) {
            throw new IllegalArgumentException("type " + type + " is not compatible with address " + sa);
        }
        this.type = type;
        this.address = sa;
    }

    public Type type() {
        return this.type;
    }

    public SocketAddress address() {
        return this.address;
    }

    @Override
    public String toString() {
        return this.type == Type.DIRECT ? "DIRECT" : this.type + " @ " + this.address;
    }

    @Override
    public final boolean equals(Object obj) {
        return obj instanceof Proxy other && this.type == other.type && Objects.equals(this.address, other.address);
    }

    @Override
    public final int hashCode() {
        return this.address == null ? this.type.hashCode() : this.type.hashCode() + this.address.hashCode();
    }

}
