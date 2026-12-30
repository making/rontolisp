// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour and RFC 1952; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.util.zip;

import java.nio.ByteBuffer;
import rontolisp.internal.Inflate;

// The CRC-32 of RFC 1952, 8: a register of ones, shifted by an octet at a time under the
// polynomial #xEDB88320 and complemented at the end.
public class CRC32 implements Checksum {

    // the register's complement, which is the value
    private int value;

    // What eight shifts make of each octet; made when the first octet comes.
    private static final class Shifts {

        static final int[] OF = of();

        private static int[] of() {
            int[] shifts = new int[256];
            for (int octet = 0; octet < 256; octet++) {
                int register = octet;
                for (int bit = 0; bit < 8; bit++) {
                    register = (register >>> 1) ^ ((register & 1) == 0 ? 0 : 0xedb88320);
                }
                shifts[octet] = register;
            }
            return shifts;
        }
    }

    public CRC32() {
    }

    public void update(int b) {
        int register = ~value;
        value = ~((register >>> 8) ^ Shifts.OF[(register ^ b) & 0xff]);
    }

    public void update(byte[] b, int off, int len) {
        Inflate.range(b, off, len);
        int[] shifts = Shifts.OF;
        int register = ~value;
        for (int at = off; at < off + len; at++) {
            register = (register >>> 8) ^ shifts[(register ^ b[at]) & 0xff];
        }
        value = ~register;
    }

    public void update(ByteBuffer buffer) {
        byte[] octets = new byte[buffer.remaining()];
        buffer.get(octets);
        update(octets, 0, octets.length);
    }

    public long getValue() {
        return value & 0xffffffffL;
    }

    public void reset() {
        value = 0;
    }
}
