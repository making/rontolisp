// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour, RFC 1950-1952 and a JDK 25's answers to probes
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.util.zip;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import rontolisp.internal.Inflate;

// The data of the members of a gzip stream, one after another (RFC 1952, 2.2). The
// decoder reads the headers and trailers with the data, so all this class adds is what a
// stream that ends there means.
public class GZIPInputStream extends InflaterInputStream {

    public static final int GZIP_MAGIC = 0x8b1f;

    protected CRC32 crc;

    protected boolean eos;

    public GZIPInputStream(InputStream in) throws IOException {
        this(in, 512);
    }

    public GZIPInputStream(InputStream in, int size) throws IOException {
        super(in, new Inflater(Inflate.GZIP), size, true);
        crc = new MemberCheck(inf);
        do {
            frame();
            decode(buf, 0, 0);
        }
        while (inf.phase() == Inflate.HEADER);
    }

    // The CRC-32 the decoder keeps of the member it is in.
    private static final class MemberCheck extends CRC32 {

        private final Inflater inflater;

        MemberCheck(Inflater inflater) {
            this.inflater = inflater;
        }

        public long getValue() {
            return inflater.check();
        }
    }

    // Input inside a header or a trailer.
    private void frame() throws IOException {
        if (!fetch()) {
            throw new EOFException();
        }
    }

    boolean more() throws IOException {
        int phase = inf.phase();
        if (phase < Inflate.CHECK) {
            fill();
        }
        else if (phase == Inflate.CHECK) {
            frame();
        }
        else if (eos || phase == Inflate.END || !another()) {
            eos = true;
            return false;
        }
        return true;
    }

    // Behind a member, where only octets say whether another follows: one whose header
    // cannot be had is none.
    private boolean another() {
        try {
            return fetch();
        }
        catch (IOException e) {
            return false;
        }
    }
}
