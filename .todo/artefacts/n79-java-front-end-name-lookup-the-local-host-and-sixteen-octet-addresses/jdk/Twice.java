// Written here: what a JDK answers for a name with no address asked twice in a row,
// and for getAllByName after getByName.
import java.net.InetAddress;

public class Twice {
    public static void main(String[] args) {
        for (int i = 0; i < 2; i++) {
            try {
                InetAddress.getByName("no-such-host.invalid");
            }
            catch (Exception e) {
                System.out.println("getByName " + i + ": " + e);
            }
        }
        try {
            InetAddress.getAllByName("no-such-host.invalid");
        }
        catch (Exception e) {
            System.out.println("getAllByName after: " + e);
        }
    }
}
