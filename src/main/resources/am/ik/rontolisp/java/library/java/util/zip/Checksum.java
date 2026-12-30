// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.util.zip;

import java.nio.ByteBuffer;

public interface Checksum {

    void update(int b);

    void update(byte[] b, int off, int len);

    default void update(byte[] b) {
        update(b, 0, b.length);
    }

    // A buffer's own array goes whole, the octets of one without in pieces of 4,096, as
    // the documentation states for who implements the interface.
    default void update(ByteBuffer buffer) {
        if (buffer.hasArray()) {
            int count = buffer.remaining();
            update(buffer.array(), buffer.arrayOffset() + buffer.position(), count);
            buffer.position(buffer.limit());
            return;
        }
        byte[] piece = new byte[Math.min(buffer.remaining(), 4096)];
        while (buffer.hasRemaining()) {
            int count = Math.min(piece.length, buffer.remaining());
            buffer.get(piece, 0, count);
            update(piece, 0, count);
        }
    }

    long getValue();

    void reset();
}
