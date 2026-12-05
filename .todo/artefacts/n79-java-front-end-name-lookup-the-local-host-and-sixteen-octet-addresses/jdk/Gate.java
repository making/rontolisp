// Written here: which texts a JDK reads as an address literal, which it asks the
// resolver for, and which it refuses before asking.
import java.net.InetAddress;

public class Gate {

    public static void main(String[] args) {
        String[] texts = { "g:1", "G::1", "z::1", "-::1", "x:1", "f:1", "F::1", "0x7f.1", "0X7F.1", "0x7f000001", "0x7F000001", "1.0x2.3",
                "0x1g", "0x", "0xffffffff", "0x100000000", "08.1.1.1", "1.2.3.08", "010.1.1.1", "0.0.0.010", "1.2.3.4x",
                "1.2.3.-4", "+1.2.3.4", "1..2", "1.2.3.4 ", "1 .2.3.4", "00", "0", "1.2.3.00000000004", "0xa.0xb.0xc.0xd",
                "0x7f.0.0.1", "01234567", "037777777777", "040000000000", "999", "1.2", "1.65536", "1.16777215.1" };
        for (String text : texts) {
            String answer;
            try {
                InetAddress a = InetAddress.getByName(text);
                answer = a.getClass().getSimpleName() + " " + a;
            }
            catch (Exception e) {
                answer = e.toString();
            }
            System.out.println("[" + text + "] -> " + answer);
        }
    }
}
