// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
//
// An address of sixteen octets and its scope by number. Its text is the eight groups of
// RFC 4291 section 2.2 in hexadecimal, lower case, none left out, then % and the scope
// where one was given; the predicates are RFC 4291's prefixes and the scope of a
// multicast address the low four bits of its second octet. The text, the ranges, which
// scope shows and the hash code -- each octet read as a byte, shifted left by 24, 16, 8
// or 0 bits by its place in its group of four, the sixteen summed, the scope not
// counted -- are a JDK 25's answers to probes (.todo/artefacts/n79-*/README.md). An
// interface is never looked up: the subset has none by name.
package java.net;

public final class Inet6Address extends InetAddress {

    // The scope by number, or -1 for none given.
    private final int scope;

    Inet6Address(String name, byte[] octets, int scope) {
        super(name, octets);
        this.scope = scope;
    }

    public static Inet6Address getByAddress(String host, byte[] addr, int scope_id) throws UnknownHostException {
        if (addr == null || addr.length != 16) {
            throw new UnknownHostException("addr is of illegal length");
        }
        if (host != null && host.length() > 1 && host.charAt(0) == '[' && host.charAt(host.length() - 1) == ']') {
            host = host.substring(1, host.length() - 1);
        }
        return new Inet6Address(host, addr.clone(), scope_id < 0 ? -1 : scope_id);
    }

    public static InetAddress ofLiteral(String ipv6AddressLiteral) {
        InetAddress found = parsed(ipv6AddressLiteral, false, true);
        if (found == null) {
            throw refused(ipv6AddressLiteral);
        }
        return found;
    }

    public int getScopeId() {
        return scope < 0 ? 0 : scope;
    }

    public boolean isIPv4CompatibleAddress() {
        for (int i = 0; i < 12; i++) {
            if (octets[i] != 0) {
                return false;
            }
        }
        return true;
    }

    public String getHostAddress() {
        String text = "";
        for (int g = 0; g < 8; g++) {
            int group = ((octets[2 * g] & 0xff) << 8) | (octets[2 * g + 1] & 0xff);
            String digits = "";
            do {
                digits = "0123456789abcdef".charAt(group & 15) + digits;
                group >>= 4;
            } while (group != 0);
            text = g == 0 ? digits : text + ":" + digits;
        }
        return scope < 0 ? text : text + "%" + scope;
    }

    private boolean zeroesThen(int last) {
        for (int i = 0; i < 15; i++) {
            if (octets[i] != 0) {
                return false;
            }
        }
        return octets[15] == last;
    }

    public boolean isLoopbackAddress() {
        return zeroesThen(1);
    }

    public boolean isAnyLocalAddress() {
        return zeroesThen(0);
    }

    public boolean isLinkLocalAddress() {
        return (octets[0] & 0xff) == 0xfe && (octets[1] & 0xc0) == 0x80;
    }

    public boolean isSiteLocalAddress() {
        return (octets[0] & 0xff) == 0xfe && (octets[1] & 0xc0) == 0xc0;
    }

    public boolean isMulticastAddress() {
        return (octets[0] & 0xff) == 0xff;
    }

    // The scope of a multicast address, or -1 for another address.
    private int multicastScope() {
        return isMulticastAddress() ? octets[1] & 0x0f : -1;
    }

    public boolean isMCGlobal() {
        return multicastScope() == 0xe;
    }

    public boolean isMCNodeLocal() {
        return multicastScope() == 0x1;
    }

    public boolean isMCLinkLocal() {
        return multicastScope() == 0x2;
    }

    public boolean isMCSiteLocal() {
        return multicastScope() == 0x5;
    }

    public boolean isMCOrgLocal() {
        return multicastScope() == 0x8;
    }

    public int hashCode() {
        int hash = 0;
        for (int i = 0; i < 16; i++) {
            hash += octets[i] << (8 * (3 - (i & 3)));
        }
        return hash;
    }
}
