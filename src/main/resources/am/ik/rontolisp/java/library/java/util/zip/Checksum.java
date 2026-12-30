// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.util.zip;

import java.nio.ByteBuffer;

// A checksum of a stream of octets.
public interface Checksum {

    void update(int b);

    void update(byte[] b, int off, int len);

    default void update(byte[] b) {
        update(b, 0, b.length);
    }

    default void update(ByteBuffer buffer) {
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

    long getValue();

    void reset();
}
