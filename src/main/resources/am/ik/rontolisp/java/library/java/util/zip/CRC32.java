// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
//
// CRC-32 as RFC 1952 section 8 states it: the polynomial x^32 + x^26 + x^23 + x^22 +
// x^16 + x^12 + x^11 + x^10 + x^8 + x^7 + x^5 + x^4 + x^2 + x + 1 reflected
// (#xEDB88320), starting at #xFFFFFFFF and finishing complemented.
package java.util.zip;

import java.nio.ByteBuffer;
import rontolisp.internal.Inflate;

public class CRC32 implements Checksum {

    private static final int[] TABLE = table();

    private static int[] table() {
        int[] t = new int[256];
        for (int n = 0; n < 256; n++) {
            int c = n;
            for (int k = 0; k < 8; k++) {
                c = (c & 1) != 0 ? 0xEDB88320 ^ (c >>> 1) : c >>> 1;
            }
            t[n] = c;
        }
        return t;
    }

    private int crc = 0xFFFFFFFF;

    public CRC32() {
    }

    public void update(int b) {
        crc = TABLE[(crc ^ b) & 0xff] ^ (crc >>> 8);
    }

    public void update(byte[] b, int off, int len) {
        Inflate.range(b, off, len);
        for (int i = off; i < off + len; i++) {
            crc = TABLE[(crc ^ b[i]) & 0xff] ^ (crc >>> 8);
        }
    }

    public void update(ByteBuffer buffer) {
        int n = buffer.remaining();
        if (n <= 0) {
            return;
        }
        if (buffer.hasArray()) {
            update(buffer.array(), buffer.arrayOffset() + buffer.position(), n);
            buffer.position(buffer.limit());
        }
        else {
            byte[] bytes = new byte[n];
            buffer.get(bytes, 0, n);
            update(bytes, 0, n);
        }
    }

    public long getValue() {
        return (crc ^ 0xFFFFFFFF) & 0xFFFFFFFFL;
    }

    public void reset() {
        crc = 0xFFFFFFFF;
    }
}
