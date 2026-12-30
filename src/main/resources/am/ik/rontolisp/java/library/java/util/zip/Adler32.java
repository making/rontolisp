// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
//
// Adler-32 as RFC 1950 section 9 states it: two sums modulo 65521, the first starting
// at 1 and added to the second at each octet, the value (second << 16) | first.
package java.util.zip;

import java.nio.ByteBuffer;
import rontolisp.internal.Inflate;

public class Adler32 implements Checksum {

    private int first = 1;

    private int second = 0;

    public Adler32() {
    }

    public void update(int b) {
        first += b & 0xff;
        if (first >= 65521) {
            first -= 65521;
        }
        second += first;
        if (second >= 65521) {
            second -= 65521;
        }
    }

    public void update(byte[] b, int off, int len) {
        Inflate.range(b, off, len);
        int s1 = first;
        int s2 = second;
        for (int i = off; i < off + len; i++) {
            s1 += b[i] & 0xff;
            if (s1 >= 65521) {
                s1 -= 65521;
            }
            s2 += s1;
            if (s2 >= 65521) {
                s2 -= 65521;
            }
        }
        first = s1;
        second = s2;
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
        return ((long) second << 16) | (long) first;
    }

    public void reset() {
        first = 1;
        second = 0;
    }
}
