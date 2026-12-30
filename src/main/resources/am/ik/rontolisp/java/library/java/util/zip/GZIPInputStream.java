// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour, RFC 1952 and a JDK 25's answers to probes
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
//
// GZIP (RFC 1952) members: a header (magic, method, flags and their fields, an optional
// header CRC), raw DEFLATE, and a trailer of the member's CRC-32 and size; members may
// follow one another. After a member's trailer a next header is tried only when the
// stream under it has bytes available or the last inflater buffer held more than 26
// octets beyond the member (a JDK's rule, measured); a malformed or cut tail is the end.
package java.util.zip;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;

public class GZIPInputStream extends InflaterInputStream {

    public static final int GZIP_MAGIC = 0x8b1f;

    protected CRC32 crc;

    protected boolean eos;

    // octets of the last fill not consumed by the member that just ended
    private byte[] pending;

    private int pendingPos;

    private int pendingLen;

    public GZIPInputStream(InputStream in, int size) throws IOException {
        super(in, new Inflater(true), size);
        crc = new CRC32();
        if (!readHeader(true)) {
            throw new ZipException("Not in GZIP format");
        }
    }

    public GZIPInputStream(InputStream in) throws IOException {
        this(in, 512);
    }

    private int sourceRead() throws IOException {
        if (pending != null && pendingPos < pendingLen) {
            return pending[pendingPos++] & 0xff;
        }
        return in.read();
    }

    private int headerByte(CRC32 headerCrc) throws IOException {
        int b = sourceRead();
        if (b >= 0 && headerCrc != null) {
            headerCrc.update(b);
        }
        return b;
    }

    private boolean failHeader(boolean first, String message, boolean eof) throws IOException {
        if (!first) {
            return false;
        }
        if (eof) {
            throw new EOFException();
        }
        throw new ZipException(message);
    }

    private boolean readHeader(boolean first) throws IOException {
        CRC32 headerCrc = new CRC32();
        int b = headerByte(headerCrc);
        if (b != 0x1f) {
            return failHeader(first, "Not in GZIP format", b < 0);
        }
        b = headerByte(headerCrc);
        if (b != 0x8b) {
            return failHeader(first, "Not in GZIP format", b < 0);
        }
        b = headerByte(headerCrc);
        if (b != 8) {
            return failHeader(first, "Unsupported compression method", b < 0);
        }
        int flags = headerByte(headerCrc);
        if (flags < 0) {
            return failHeader(first, "Corrupt GZIP header", true);
        }
        for (int i = 0; i < 6; i++) {
            if (headerByte(headerCrc) < 0) {
                return failHeader(first, "Corrupt GZIP header", true);
            }
        }
        if ((flags & 4) != 0) {
            int lo = headerByte(headerCrc);
            int hi = headerByte(headerCrc);
            if (lo < 0 || hi < 0) {
                return failHeader(first, "Corrupt GZIP header", true);
            }
            int extra = lo | (hi << 8);
            for (int i = 0; i < extra; i++) {
                if (headerByte(headerCrc) < 0) {
                    return failHeader(first, "Corrupt GZIP header", true);
                }
            }
        }
        if ((flags & 8) != 0) {
            while (true) {
                int c = headerByte(headerCrc);
                if (c < 0) {
                    return failHeader(first, "Corrupt GZIP header", true);
                }
                if (c == 0) {
                    break;
                }
            }
        }
        if ((flags & 16) != 0) {
            while (true) {
                int c = headerByte(headerCrc);
                if (c < 0) {
                    return failHeader(first, "Corrupt GZIP header", true);
                }
                if (c == 0) {
                    break;
                }
            }
        }
        if ((flags & 2) != 0) {
            int lo = headerByte(null);
            int hi = headerByte(null);
            if (lo < 0 || hi < 0) {
                return failHeader(first, "Corrupt GZIP header", true);
            }
            int want = (int) (headerCrc.getValue() & 0xffff);
            if ((lo | (hi << 8)) != want) {
                return failHeader(first, "Corrupt GZIP header", false);
            }
        }
        return true;
    }

    private int trailerByte() throws IOException {
        int b = sourceRead();
        if (b < 0) {
            throw new EOFException();
        }
        return b;
    }

    private long trailerWord() throws IOException {
        long v = 0;
        for (int i = 0; i < 4; i++) {
            v |= ((long) trailerByte()) << (8 * i);
        }
        return v;
    }

    private void memberEnded() throws IOException {
        int held = inf.getRemaining();
        if (held > 0 && len >= held) {
            if (pending == null || pending.length < held) {
                pending = new byte[held];
            }
            System.arraycopy(buf, len - held, pending, 0, held);
            pendingPos = 0;
            pendingLen = held;
        }
        else {
            pending = null;
            pendingPos = 0;
            pendingLen = 0;
        }
        long expectedCrc = trailerWord();
        long expectedSize = trailerWord();
        if (expectedCrc != crc.getValue() || expectedSize != (inf.getBytesWritten() & 0xFFFFFFFFL)) {
            throw new ZipException("Corrupt GZIP trailer");
        }
        if (in.available() > 0 || held > 26) {
            if (readHeader(false)) {
                inf.reset();
                crc.reset();
                return;
            }
        }
        eos = true;
    }

    private void feedPending() {
        int n = pendingLen - pendingPos;
        System.arraycopy(pending, pendingPos, buf, 0, n);
        len = n;
        pending = null;
        pendingPos = 0;
        pendingLen = 0;
        inf.setInput(buf, 0, n);
    }

    public int read(byte[] b, int off, int len) throws IOException {
        Objects.checkFromIndexSize(off, len, b.length);
        if (inf == null) {
            throw new IOException("Stream closed");
        }
        if (len == 0) {
            return 0;
        }
        if (eos) {
            return -1;
        }
        while (true) {
            if (inf.needsInput() && !inf.finished() && !inf.needsDictionary()) {
                if (pending != null && pendingPos < pendingLen) {
                    feedPending();
                }
                else {
                    fill();
                }
            }
            int n;
            try {
                n = inf.inflate(b, off, len);
            }
            catch (DataFormatException e) {
                throw new ZipException(e.getMessage());
            }
            if (n > 0) {
                crc.update(b, off, n);
                return n;
            }
            if (inf.finished()) {
                memberEnded();
                if (eos) {
                    return -1;
                }
            }
            else if (inf.needsDictionary()) {
                return -1;
            }
        }
    }

    public void close() throws IOException {
        if (inf != null) {
            super.close();
            eos = true;
        }
    }
}
