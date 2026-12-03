// Written here (.kb/java-frontend-provenance.md): what a JDK answers for an address of
// sixteen octets -- written in a text, made of octets, in a socket address -- and for the
// local host, whose name and address are this machine's and left out of the output.
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.concurrent.Callable;

public class Sixteen {

    static String attempt(Callable<Object> body) {
        try {
            return String.valueOf(body.call());
        }
        catch (Throwable thrown) {
            return thrown.toString();
        }
    }

    static String told(String text) {
        return attempt(() -> {
            InetAddress address = InetAddress.getByName(text);
            return address.getClass().getSimpleName() + " " + address + " host address " + address.getHostAddress() + " octets "
                    + address.getAddress().length + " loopback " + address.isLoopbackAddress() + " any " + address.isAnyLocalAddress()
                    + " link " + address.isLinkLocalAddress() + " site " + address.isSiteLocalAddress() + " multicast "
                    + address.isMulticastAddress() + " hash " + address.hashCode();
        });
    }

    public static void main(String[] args) throws Exception {
        for (String text : new String[] { "::1", "[::1]", "::", "0:0:0:0:0:0:0:1", "2001:db8::8:800:200c:417a", "2001:DB8:0:0:8:800:200C:417A",
                "fe80::1", "fe80::1%1", "fe80::1%lo", "fe80::1%nosuchif", "fec0::1", "ff02::1", "::ffff:1.2.3.4", "::1.2.3.4",
                "::ffff:102:304", "1::", "1:2:3:4:5:6:7:8", "1:2:3:4:5:6:7", "1:2:3:4:5:6:7:8:9", ":::1", "12345::1", "::g", "[::1",
                "::1]", "1.2.3.4", "[1.2.3.4]" }) {
            System.out.println(text + " -> " + told(text));
        }
        byte[] loop = new byte[16];
        loop[15] = 1;
        byte[] mapped = new byte[16];
        mapped[10] = (byte) 0xff;
        mapped[11] = (byte) 0xff;
        mapped[12] = 1;
        mapped[13] = 2;
        mapped[14] = 3;
        mapped[15] = 4;
        System.out.println("sixteen octets: " + attempt(() -> InetAddress.getByAddress(loop)) + "; with a name: "
                + attempt(() -> InetAddress.getByAddress("named", loop)) + "; mapped: "
                + attempt(() -> InetAddress.getByAddress(mapped).getClass().getSimpleName() + " " + InetAddress.getByAddress(mapped)));
        System.out.println("five octets: " + attempt(() -> InetAddress.getByAddress(new byte[5])));
        System.out.println("equal: " + InetAddress.getByName("::1").equals(InetAddress.getByAddress(loop)) + " "
                + InetAddress.getByName("::ffff:1.2.3.4").equals(InetAddress.getByName("1.2.3.4")) + " "
                + InetAddress.getByName("fe80::1%1").equals(InetAddress.getByName("fe80::1")));
        System.out.println("socket address: " + new InetSocketAddress("::1", 80) + " " + new InetSocketAddress("::1", 80).getHostString() + " "
                + InetSocketAddress.createUnresolved("::1", 80) + " " + new InetSocketAddress(InetAddress.getByAddress(loop), 80));
        InetAddress local = attemptLocal();
        System.out.println("local host: " + (local == null ? "unknown" : "a " + local.getClass().getSimpleName() + ", its name "
                + (local.getHostName().equals(local.getHostAddress()) ? "its address" : "a name") + ", loopback "
                + local.isLoopbackAddress()));
        System.out.println("a name of no address: " + attempt(() -> InetAddress.getByName("no-such-host.invalid")));
        System.out.println("all of localhost: " + attempt(() -> java.util.Arrays.toString(InetAddress.getAllByName("localhost"))));
    }

    static InetAddress attemptLocal() {
        try {
            return InetAddress.getLocalHost();
        }
        catch (Exception unknown) {
            return null;
        }
    }
}
