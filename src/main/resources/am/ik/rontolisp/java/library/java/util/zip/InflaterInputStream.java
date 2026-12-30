// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.util.zip;

import java.io.EOFException;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;

// A stream of octets decompressed by an Inflater; buf holds the compressed chunk last
// read from the stream under it.
public class InflaterInputStream extends FilterInputStream {

    protected Inflater inf;

    protected byte[] buf;

    protected int len;

    public InflaterInputStream(InputStream in) {
        this(in, new Inflater());
    }

    public InflaterInputStream(InputStream in, Inflater inf) {
        this(in, inf, 512);
    }

    public InflaterInputStream(InputStream in, Inflater inf, int size) {
        super(in);
        Objects.requireNonNull(in);
        Objects.requireNonNull(inf);
        if (size <= 0) {
            throw new IllegalArgumentException("buffer size <= 0");
        }
        this.inf = inf;
        this.buf = new byte[size];
    }

    private void ensureOpen() throws IOException {
        if (inf == null) {
            throw new IOException("Stream closed");
        }
    }

    protected void fill() throws IOException {
        ensureOpen();
        if (inf.finished() || inf.needsDictionary()) {
            len = 0;
            return;
        }
        if (inf.needsInput()) {
            len = in.read(buf, 0, buf.length);
            if (len == -1) {
                throw new EOFException("Unexpected end of ZLIB input stream");
            }
            if (len > 0) {
                inf.setInput(buf, 0, len);
            }
        }
    }

    public int read() throws IOException {
        byte[] one = new byte[1];
        int n = read(one, 0, 1);
        return n <= 0 ? -1 : one[0] & 0xff;
    }

    public int read(byte[] b, int off, int len) throws IOException {
        Objects.checkFromIndexSize(off, len, b.length);
        ensureOpen();
        if (len == 0) {
            return 0;
        }
        while (true) {
            if (inf.needsInput() && !inf.finished() && !inf.needsDictionary()) {
                fill();
            }
            if (inf.needsDictionary()) {
                return -1;
            }
            int n;
            try {
                n = inf.inflate(b, off, len);
            }
            catch (DataFormatException e) {
                throw new ZipException(e.getMessage());
            }
            if (n > 0) {
                return n;
            }
            if (inf.finished()) {
                return -1;
            }
        }
    }

    public long skip(long n) throws IOException {
        if (n < 0) {
            throw new IllegalArgumentException("negative skip length");
        }
        ensureOpen();
        long left = n;
        int size = buf.length > 0 ? buf.length : 512;
        byte[] scratch = new byte[size];
        while (left > 0) {
            int want = left > size ? size : (int) left;
            int got = read(scratch, 0, want);
            if (got < 0) {
                break;
            }
            left -= got;
        }
        return n - left;
    }

    public int available() throws IOException {
        ensureOpen();
        return inf.finished() ? 0 : 1;
    }

    public void close() throws IOException {
        if (inf != null) {
            in.close();
            inf = null;
        }
    }

    public void mark(int readlimit) {
    }

    public void reset() throws IOException {
        ensureOpen();
        throw new IOException("mark/reset not supported");
    }

    public boolean markSupported() {
        return false;
    }
}
