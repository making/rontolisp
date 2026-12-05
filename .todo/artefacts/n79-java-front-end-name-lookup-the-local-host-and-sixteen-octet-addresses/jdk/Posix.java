// Written here: what a JDK's Inet4Address.ofPosixLiteral reads, and whether getByName
// refuses the same text before asking the resolver.
import java.net.Inet4Address;
import java.net.InetAddress;

public class Posix {

    static String posix(String text) {
        try {
            return Inet4Address.ofPosixLiteral(text).getHostAddress();
        }
        catch (Exception e) {
            return e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ":" + e.getMessage());
        }
    }

    static String byName(String text) {
        try {
            return InetAddress.getByName(text).getHostAddress();
        }
        catch (Exception e) {
            String m = e.getMessage();
            return m.equals(text) ? "refused" : m.endsWith("invalid IPv6 address literal") ? "invalid6" : "resolver";
        }
    }

    public static void main(String[] args) {
        String[] texts = { "0x", "0X", "0x0", "0x1g", "0xg", "0x7f.1", "0x7F.0X1", "08", "07", "0", "00", "000", "0x00000000007f.1",
                "0177.1", "01777777777777.1", "0xffffffff", "0x100000000", "037777777777", "040000000000", "4294967295", "4294967296",
                "1.0xffffff", "1.0x1000000", "1.2.0xffff", "1.2.0x10000", "1.2.3.0xff", "1.2.3.0x100", "1.2.3.4.5", "1..2", ".1",
                "1.", "", " 1", "1 ", "+1", "-1", "1.2.3.4", "1.2.3", "1.2", "1", "0x7f.0.0.1", "0x7f.0.0.01", "0x7f.0.0.08",
                "1.2.3.00000000004", "09.1.1.1", "1.2.3.09", "0xAbCd", "1.0x2.3", "00000000000000000000001", "0x00000000000000000001" };
        for (String text : texts) {
            System.out.println("[" + text + "] posix " + posix(text) + " byName " + byName(text));
        }
        System.out.println("null: " + posix(null));
    }
}
