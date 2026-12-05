// Written here: how many digits a part of an address of four octets written in numbers
// may have before a JDK stops reading the text as one, for each count of parts.
import java.net.InetAddress;

public class Digits {

    static String answer(String text) {
        try {
            return InetAddress.getByName(text).toString();
        }
        catch (Exception e) {
            String m = e.getMessage();
            return m.equals(text) ? "refused" : m.endsWith("invalid IPv6 address literal") ? "invalid6" : "resolver";
        }
    }

    public static void main(String[] args) {
        String[] prefixes = { "", "1.", "1.2.", "1.2.3." };
        for (String prefix : prefixes) {
            StringBuilder line = new StringBuilder("[" + prefix + "0*N1]");
            for (int n = 1; n <= 14; n++) {
                String text = prefix + "0".repeat(n - 1) + "1";
                line.append(' ').append(n).append('=').append(answer(text));
            }
            System.out.println(line);
            line = new StringBuilder("[" + prefix + "9*N]");
            for (int n = 1; n <= 11; n++) {
                String text = prefix + "9".repeat(n);
                line.append(' ').append(n).append('=').append(answer(text));
            }
            System.out.println(line);
        }
        for (String text : new String[] { "::00001", "::000001", "::1:00000", "::0:0:0:0:0:0:00001", "1:2:3:4:5:6:7:00008",
                "::0001.2.3.4", "::1.2.3.0004", "::1.2.3.00004" }) {
            System.out.println("[" + text + "] " + answer(text));
        }
    }
}
