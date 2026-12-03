// Written here (.kb/java-frontend-provenance.md): the hash code a JDK answers for an
// address of sixteen octets, one octet set at a time and a few set together, and for a
// scope.
import java.net.InetAddress;

public class Hashes {

    public static void main(String[] args) throws Exception {
        StringBuilder ones = new StringBuilder("one octet 1 at each place:");
        StringBuilder high = new StringBuilder("one octet 0x80 at each place:");
        for (int i = 0; i < 16; i++) {
            byte[] octets = new byte[16];
            octets[i] = 1;
            ones.append(' ').append(Integer.toHexString(InetAddress.getByAddress(octets).hashCode()));
            octets[i] = (byte) 0x80;
            high.append(' ').append(Integer.toHexString(InetAddress.getByAddress(octets).hashCode()));
        }
        System.out.println(ones);
        System.out.println(high);
        byte[] carried = new byte[16];
        carried[3] = (byte) 0xff;
        carried[7] = (byte) 0x01;
        System.out.println("0xff and 0x01 at the lowest octet of two groups of four: "
                + Integer.toHexString(InetAddress.getByAddress(carried).hashCode()));
        carried[7] = (byte) 0xff;
        carried[11] = (byte) 0xff;
        carried[15] = (byte) 0xff;
        System.out.println("0xff at the lowest octet of each group of four: "
                + Integer.toHexString(InetAddress.getByAddress(carried).hashCode()));
        byte[] all = new byte[16];
        java.util.Arrays.fill(all, (byte) 0xff);
        all[0] = (byte) 0xfe;
        System.out.println("fe then ff fifteen times: " + Integer.toHexString(InetAddress.getByAddress(all).hashCode()));
        System.out.println("2001:db8::8:800:200c:417a: "
                + Integer.toHexString(InetAddress.getByName("2001:db8::8:800:200c:417a").hashCode()));
        System.out.println("a scope: " + InetAddress.getByName("fe80::1%1").hashCode() + " against "
                + InetAddress.getByName("fe80::1").hashCode() + " and " + InetAddress.getByName("fe80::1%2").hashCode());
    }
}
