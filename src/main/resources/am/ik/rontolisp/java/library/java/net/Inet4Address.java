// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
//
// An address of four octets: InetAddress holds what it answers. The literals it reads
// -- decimal numbers, or C's inet_aton forms for ofPosixLiteral -- are a JDK 25's
// answers to probes (.todo/artefacts/n79-*/README.md).
package java.net;

public final class Inet4Address extends InetAddress {

    Inet4Address(String name, byte[] octets) {
        super(name, octets);
    }

    public static Inet4Address ofLiteral(String ipv4AddressLiteral) {
        InetAddress found = parsed(ipv4AddressLiteral, true, false);
        if (found == null) {
            throw refused(ipv4AddressLiteral);
        }
        return (Inet4Address) found;
    }

    public static Inet4Address ofPosixLiteral(String posixIPAddressLiteral) {
        if (posixIPAddressLiteral == null) {
            throw new NullPointerException();
        }
        byte[] four = four(posixIPAddressLiteral, true);
        if (four == null) {
            throw refused(posixIPAddressLiteral);
        }
        return new Inet4Address(null, four);
    }
}
