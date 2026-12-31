// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour and RFC 1950; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.util.zip;

import java.nio.ByteBuffer;
import rontolisp.internal.Inflate;

// The Adler-32 of RFC 1950, 8.2: the sum of the octets and one, and the sum of those
// sums, both modulo 65521.
public class Adler32 implements Checksum {

    private int sum = 1;

    private int sums;

    public Adler32() {
    }

    public void update(int b) {
        sum = (sum + (b & 0xff)) % 65521;
        sums = (sums + sum) % 65521;
    }

    public void update(byte[] b, int off, int len) {
        Inflate.range(b, off, len);
        for (int at = off; at < off + len; at++) {
            update(b[at]);
        }
    }

    public void update(ByteBuffer buffer) {
        byte[] octets = new byte[buffer.remaining()];
        buffer.get(octets);
        update(octets, 0, octets.length);
    }

    public long getValue() {
        return sums * 65536L + sum;
    }

    public void reset() {
        sum = 1;
        sums = 0;
    }
}
