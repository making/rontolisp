// Written here: the messages getAllByName gives where getByName refuses a literal, a long
// literal of sixteen octets, and the literal readers' refusals not probed before.
import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.Arrays;
import java.util.concurrent.Callable;

public class Rest {

    static String attempt(Callable<Object> body) {
        try {
            Object v = body.call();
            return v instanceof Object[] a ? Arrays.toString(a) : String.valueOf(v);
        }
        catch (Throwable thrown) {
            return thrown.toString();
        }
    }

    public static void main(String[] args) {
        for (String text : new String[] { "[1.2.3.4]", "f:1", "0x7f.1", "fe80::1%nosuchif", "::ffff:1.2.3.4%1", "[fe80::1%nosuchif]",
                "[::ffff:1.2.3.4%1]", "::" + "0".repeat(60) + "1", "::1.2.3." + "0".repeat(60) + "4", "::1%" + "0".repeat(40) + "7" }) {
            System.out.println("[" + text + "] byName " + attempt(() -> InetAddress.getByName(text)) + " | all "
                    + attempt(() -> InetAddress.getAllByName(text)) + " | ofLiteral " + attempt(() -> InetAddress.ofLiteral(text))
                    + " | six " + attempt(() -> Inet6Address.ofLiteral(text)));
        }
        byte[] loop = new byte[16];
        loop[15] = 1;
        System.out.println("bracketed name: " + attempt(() -> InetAddress.getByAddress("[x]", loop)) + " "
                + attempt(() -> InetAddress.getByAddress("[x]", new byte[] { 1, 2, 3, 4 })));
        System.out.println("ofLiteral [::1: " + attempt(() -> InetAddress.ofLiteral("[::1")) + " " + attempt(() -> InetAddress.ofLiteral("1.2.3.4.5"))
                + " " + attempt(() -> InetAddress.ofLiteral("0x7f.1")) + " " + attempt(() -> InetAddress.ofLiteral(" 1.2.3.4")));
        System.out.println("six of null: " + attempt(() -> Inet6Address.ofLiteral(null)) + " " + attempt(() -> java.net.Inet4Address.ofLiteral(null)));
        System.out.println("four ofLiteral long: " + attempt(() -> java.net.Inet4Address.ofLiteral("1.2.3.00000000004")) + " "
                + attempt(() -> java.net.Inet4Address.ofLiteral("[1.2.3.4]")));
    }
}
