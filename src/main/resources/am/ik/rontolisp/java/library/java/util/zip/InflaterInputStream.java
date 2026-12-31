// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour, RFC 1950-1952 and a JDK 25's answers to probes
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.util.zip;

import java.io.EOFException;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;

// The data of a compressed stream, a bufferful of it handed to an Inflater whenever that
// can make no more of what it has.
public class InflaterInputStream extends FilterInputStream {

    protected Inflater inf;

    protected byte[] buf;

    protected int len;

    // whether the Inflater is this stream's own, to be closed with it
    private final boolean own;

    private boolean usable = true;

    public InflaterInputStream(InputStream in) {
        this(in, new Inflater(), 512, true);
    }

    public InflaterInputStream(InputStream in, Inflater inf) {
        this(in, inf, 512, false);
    }

    public InflaterInputStream(InputStream in, Inflater inf, int size) {
        this(in, inf, size, false);
    }

    InflaterInputStream(InputStream in, Inflater inf, int size, boolean own) {
        super(Objects.requireNonNull(in));
        this.inf = Objects.requireNonNull(inf);
        if (size <= 0) {
            throw new IllegalArgumentException("buffer size <= 0");
        }
        this.buf = new byte[size];
        this.own = own;
    }

    private void refuseClosed() throws IOException {
        if (!usable) {
            throw new IOException("Stream closed");
        }
    }

    public int read() throws IOException {
        byte[] octet = new byte[1];
        return read(octet, 0, 1) < 0 ? -1 : octet[0] & 0xff;
    }

    public int read(byte[] b, int off, int len) throws IOException {
        refuseClosed();
        Objects.checkFromIndexSize(off, len, b.length);
        if (len == 0) {
            return 0;
        }
        int made = decode(b, off, len);
        while (made == 0) {
            made = more() ? decode(b, off, len) : -1;
        }
        return made;
    }

    // The octets the Inflater makes of the input it has.
    final int decode(byte[] b, int off, int len) throws IOException {
        try {
            return inf.inflate(b, off, len);
        }
        catch (DataFormatException e) {
            throw new ZipException(e.getMessage());
        }
    }

    // Whether the Inflater waits for no input: for a dictionary, or at the end.
    private boolean idle() {
        return inf.finished() || inf.needsDictionary();
    }

    // Input for the Inflater, or false where it has no use for any.
    boolean more() throws IOException {
        if (idle()) {
            return false;
        }
        fill();
        return true;
    }

    protected void fill() throws IOException {
        if (!fetch()) {
            throw new EOFException("Unexpected end of ZLIB input stream");
        }
    }

    // What fill does, answering false at the end of the stream beneath.
    final boolean fetch() throws IOException {
        len = in.read(buf, 0, buf.length);
        if (len < 0) {
            return false;
        }
        inf.setInput(buf, 0, len);
        return true;
    }

    public int available() throws IOException {
        refuseClosed();
        return idle() ? 0 : 1;
    }

    public long skip(long n) throws IOException {
        if (n < 0) {
            throw new IllegalArgumentException("negative skip length");
        }
        refuseClosed();
        int most = (int) Math.min(n, Integer.MAX_VALUE);
        byte[] dropped = new byte[Math.min(most, 1024)];
        int skipped = 0;
        while (skipped < most) {
            int count = read(dropped, 0, Math.min(most - skipped, dropped.length));
            if (count < 0) {
                break;
            }
            skipped += count;
        }
        return skipped;
    }

    public void close() throws IOException {
        if (usable) {
            usable = false;
            if (own) {
                inf.end();
            }
            in.close();
        }
    }

    public boolean markSupported() {
        return false;
    }

    public void mark(int readlimit) {
    }

    public void reset() throws IOException {
        throw new IOException("mark/reset not supported");
    }
}
