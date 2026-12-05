// Written here: what a JDK answers for texts of addresses of sixteen octets at the edges
// of the written forms, for the predicates of both families at their boundaries, and
// for the members that read a literal and make an address of sixteen octets.
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.Arrays;
import java.util.concurrent.Callable;

public class Literals {

    static String attempt(Callable<Object> body) {
        try {
            Object value = body.call();
            return value instanceof byte[] b ? Arrays.toString(b) : String.valueOf(value);
        }
        catch (Throwable thrown) {
            return thrown.toString();
        }
    }

    static String kind(InetAddress a) {
        return a.getClass().getSimpleName() + " " + a + (a instanceof Inet6Address six ? " scope " + six.getScopeId()
                + " compatible " + six.isIPv4CompatibleAddress() : "");
    }

    static String predicates(InetAddress a) {
        return (a.isLoopbackAddress() ? "L" : "-") + (a.isAnyLocalAddress() ? "A" : "-") + (a.isLinkLocalAddress() ? "K" : "-")
                + (a.isSiteLocalAddress() ? "S" : "-") + (a.isMulticastAddress() ? "M" : "-") + (a.isMCGlobal() ? "g" : "-")
                + (a.isMCNodeLocal() ? "n" : "-") + (a.isMCLinkLocal() ? "l" : "-") + (a.isMCSiteLocal() ? "s" : "-")
                + (a.isMCOrgLocal() ? "o" : "-");
    }

    public static void main(String[] args) throws Exception {
        String[] texts = { "a:b", "1.2.3.4:80", "::1%", "::1%0", "fe80::1%01", "fe80::1%4294967295", "fe80::1%2147483647",
                "fe80::1%2147483648", "fe80::1%-1", "fe80::1%+1", "fe80::1% 1", "1::2::3", "1:2:3:4:5:6:1.2.3.4", "1:2:3:4:5:6:7:1.2.3.4",
                "::1.2.3", "::1.2.3.4.5", "::01.2.3.4", "::001.2.3.4", "::256.1.1.1", "0000:0000::1", "00000::1", "::FFFF:1.2.3.4",
                "::ffff:0:1.2.3.4", "[fe80::1%1]", "[::ffff:1.2.3.4]", "1:2:3:4:5:6:7::", "::2:3:4:5:6:7:8", "1:2:3:4:5:6:7::8",
                "1::2:3:4:5:6:7", "::", ":", ":::", "1:", ":1", "1::2:", "::1:", "1.2.3.4::", "::1.2.3.4:5", "1:2:3:4:5::1.2.3.4",
                "::ffff:1.2.3.4%1", "fe80::1%1%2", "[::1]%1", "[]", "[", "]", "[a]", "::0x1", "::1 ", " ::1", "::١",
                "ffff::ffff:ffff:ffff:ffff:ffff:ffff:ffff", "::ffff:ffff", "::ffff:255.255.255.255", "::0.0.0.0", "::0.0.0.1",
                "::0.0.1.0", "::1.0.0.0", "::ffff:0.0.0.0", "1.2.3.4.5", "256.1.1.1", "1.2.3.4.", ".1.2.3", "0x7f.1", "017.0.0.1",
                "4294967295", "4294967296", "1.16777215", "1.16777216", "1.2.65535", "1.2.65536" };
        for (String text : texts) {
            System.out.println("[" + text + "] -> " + attempt(() -> kind(InetAddress.getByName(text))));
        }
        String[] boundaries = { "0.0.0.0", "0.0.0.1", "127.0.0.0", "127.255.255.255", "126.255.255.255", "128.0.0.0", "10.0.0.0",
                "10.255.255.255", "11.0.0.0", "9.255.255.255", "172.15.255.255", "172.16.0.0", "172.31.255.255", "172.32.0.0",
                "192.167.255.255", "192.168.0.0", "192.168.255.255", "192.169.0.0", "169.253.255.255", "169.254.0.0",
                "169.254.255.255", "169.255.0.0", "223.255.255.255", "224.0.0.0", "224.0.0.255", "224.0.1.0", "224.0.1.255",
                "238.255.255.255", "239.0.0.0", "239.192.0.0", "239.195.255.255", "239.196.0.0", "239.255.0.0",
                "239.255.255.255", "240.0.0.0", "255.255.255.255", "::", "::1", "::2", "fe7f::", "fe80::", "febf:ffff::",
                "fec0::", "feff::", "ff00::", "ff01::1", "ff02::1", "ff05::1", "ff08::1", "ff0e::1", "ff0f::1", "ff11::1",
                "ff12::1", "ff15::1", "ff18::1", "ff1e::1", "ff03::1", "ff04::1", "fe00::", "fc00::", "::127.0.0.1",
                "::ffff:127.0.0.1", "::ffff:10.0.0.1", "::0.0.0.1" };
        for (String text : boundaries) {
            System.out.println("{" + text + "} " + attempt(() -> {
                InetAddress a = InetAddress.getByName(text);
                return a.getClass().getSimpleName() + " " + predicates(a);
            }));
        }
        byte[] loop = new byte[16];
        loop[15] = 1;
        byte[] link = new byte[16];
        link[0] = (byte) 0xfe;
        link[1] = (byte) 0x80;
        link[15] = 1;
        System.out.println("scoped by number: " + attempt(() -> kind(Inet6Address.getByAddress("n", link, 5))) + " | "
                + attempt(() -> kind(Inet6Address.getByAddress(null, link, 0))) + " | "
                + attempt(() -> kind(Inet6Address.getByAddress(null, link, -1))) + " | "
                + attempt(() -> kind(Inet6Address.getByAddress(null, new byte[4], 1))) + " | "
                + attempt(() -> kind(Inet6Address.getByAddress(null, null, 1))));
        byte[] mapped = InetAddress.getByName("::1").getAddress();
        mapped[10] = (byte) 0xff;
        mapped[11] = (byte) 0xff;
        System.out.println("mapped with a scope: " + attempt(() -> kind(Inet6Address.getByAddress(null, mapped, 3))));
        System.out.println("getByAddress of null: " + attempt(() -> InetAddress.getByAddress((byte[]) null)) + " | "
                + attempt(() -> InetAddress.getByAddress("h", null)) + " | " + attempt(() -> InetAddress.getByAddress(new byte[0])));
        System.out.println("getByAddress of an empty name: " + attempt(() -> InetAddress.getByAddress("", loop)) + " | "
                + attempt(() -> InetAddress.getByAddress("", new byte[] { 1, 2, 3, 4 })) + " | "
                + attempt(() -> InetAddress.getByAddress("", loop).getHostName()));
        System.out.println("equal across families: " + InetAddress.getByName("::1.2.3.4").equals(InetAddress.getByName("1.2.3.4"))
                + " " + InetAddress.getByName("1.2.3.4").equals(InetAddress.getByName("::1.2.3.4")));
        System.out.println("a scope by number equal: " + InetAddress.getByName("fe80::1%1").equals(InetAddress.getByName("fe80::1%2")));
        System.out.println("hash of four: " + InetAddress.getByName("255.255.255.255").hashCode() + " "
                + InetAddress.getByName("128.0.0.1").hashCode());
        System.out.println("addresses: " + attempt(() -> InetAddress.getByName("::ffff:1.2.3.4").getAddress()) + " "
                + attempt(() -> InetAddress.getByName("fe80::1%7").getAddress()) + " "
                + attempt(() -> InetAddress.getByName("::1.2.3.4").getAddress()));
        System.out.println("ofLiteral: " + attempt(() -> kind(InetAddress.ofLiteral("::1"))) + " | "
                + attempt(() -> kind(InetAddress.ofLiteral("1.2.3"))) + " | " + attempt(() -> kind(InetAddress.ofLiteral("1.2.3.4")))
                + " | " + attempt(() -> kind(InetAddress.ofLiteral("::ffff:1.2.3.4"))) + " | "
                + attempt(() -> kind(InetAddress.ofLiteral("[::1]"))) + " | " + attempt(() -> kind(InetAddress.ofLiteral("localhost")))
                + " | " + attempt(() -> kind(InetAddress.ofLiteral(""))) + " | " + attempt(() -> kind(InetAddress.ofLiteral(null)))
                + " | " + attempt(() -> kind(InetAddress.ofLiteral("fe80::1%1"))) + " | "
                + attempt(() -> kind(InetAddress.ofLiteral("fe80::1%lo"))) + " | " + attempt(() -> kind(InetAddress.ofLiteral("01.2.3.4"))));
        System.out.println("Inet4 ofLiteral: " + attempt(() -> kind(Inet4Address.ofLiteral("1.2.3.4"))) + " | "
                + attempt(() -> kind(Inet4Address.ofLiteral("1.2.3"))) + " | " + attempt(() -> kind(Inet4Address.ofLiteral("::1")))
                + " | " + attempt(() -> kind(Inet4Address.ofLiteral("01.2.3.4"))) + " | "
                + attempt(() -> kind(Inet4Address.ofLiteral("1.2.3.256"))) + " | " + attempt(() -> kind(Inet4Address.ofLiteral("4294967295"))));
        System.out.println("Inet4 ofPosixLiteral: " + attempt(() -> kind(Inet4Address.ofPosixLiteral("0x7f.1"))) + " | "
                + attempt(() -> kind(Inet4Address.ofPosixLiteral("017.0.0.1"))) + " | "
                + attempt(() -> kind(Inet4Address.ofPosixLiteral("1.2.3"))) + " | "
                + attempt(() -> kind(Inet4Address.ofPosixLiteral("08.1.1.1"))) + " | "
                + attempt(() -> kind(Inet4Address.ofPosixLiteral("0xffffffff"))));
        System.out.println("Inet6 ofLiteral: " + attempt(() -> kind(Inet6Address.ofLiteral("::1"))) + " | "
                + attempt(() -> kind(Inet6Address.ofLiteral("::ffff:1.2.3.4"))) + " | "
                + attempt(() -> kind(Inet6Address.ofLiteral("1.2.3.4"))) + " | " + attempt(() -> kind(Inet6Address.ofLiteral("[::1]")))
                + " | " + attempt(() -> kind(Inet6Address.ofLiteral("fe80::1%1"))));
        System.out.println("Inet6 hash: " + Inet6Address.getByName("fe80::1%3").hashCode() + " to string "
                + Inet6Address.getByAddress("x", link, 3));
    }
}
