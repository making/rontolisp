// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.io;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import java.util.Objects;

// Bytes are read a buffer at a time and decoded whole; a character whose bytes the
// buffer ends inside waits for the next read. The standard input hands its characters
// over as they are. A reader given a decoder decodes through it, its actions deciding
// what malformed bytes are: reported, a read throws the exception its result names
// once the characters before them are read.
public class InputStreamReader extends Reader {

    private InputStream in;

    // the charset of what is still to read: past its start, UTF-16 is one of its orders
    private Charset charset;

    private final StandardInput standard;

    // what decodes through the decoder a reader was given, or null: a class only that
    // constructor makes, so a program giving none holds no decoding of it
    private final Decoding decoding;

    private final byte[] bytes = new byte[8192];

    // the bytes of a character not whole yet, at the start of bytes
    private int held;

    private char[] units = new char[0];

    private int next;

    private boolean ended;

    public InputStreamReader(InputStream in) {
        this(in, Charset.defaultCharset());
    }

    public InputStreamReader(InputStream in, String charsetName) throws UnsupportedEncodingException {
        this(in, rontolisp.internal.Support.charset(Objects.requireNonNull(charsetName, "charsetName")));
    }

    public InputStreamReader(InputStream in, Charset charset) {
        this.in = Objects.requireNonNull(in);
        this.charset = Objects.requireNonNull(charset, "charset");
        this.standard = in instanceof StandardInput input ? input : null;
        this.decoding = null;
    }

    public InputStreamReader(InputStream in, CharsetDecoder dec) {
        this.in = Objects.requireNonNull(in);
        this.charset = Objects.requireNonNull(dec, "charset decoder").charset();
        this.standard = null;
        this.decoding = new Decoder(dec);
    }

    public String getEncoding() {
        return in == null ? null : charset.historicalName();
    }

    private void open() throws IOException {
        if (in == null) {
            throw new IOException("Stream closed");
        }
    }

    // Decodes the next bytes; false at the end.
    private boolean fill() throws IOException {
        if (decoding != null) {
            return decoding.fill(this);
        }
        while (!ended) {
            int n = in.read(bytes, held, bytes.length - held);
            int total = held + (n < 0 ? 0 : n);
            int tail = n < 0 ? 0 : charset.unfinished(bytes, total);
            ended = n < 0;
            if (total - tail > 0) {
                units = charset.text(bytes, 0, total - tail).toCharArray();
                charset = charset.reading(bytes, total - tail);
                next = 0;
                System.arraycopy(bytes, total - tail, bytes, 0, tail);
                held = tail;
                if (units.length > 0) {
                    return true;
                }
            }
            else {
                held = total;
            }
        }
        return false;
    }

    boolean hasLines() {
        return in != null && standard != null && next >= units.length && standard.whole();
    }

    String line() {
        return standard.line();
    }

    public int read() throws IOException {
        open();
        if (standard != null && next >= units.length) {
            return standard.unit();
        }
        if (next >= units.length && !fill()) {
            return -1;
        }
        return units[next++];
    }

    public int read(char[] cbuf, int off, int len) throws IOException {
        open();
        Objects.checkFromIndexSize(off, len, cbuf.length);
        if (len == 0) {
            return 0;
        }
        if (standard != null && next >= units.length) {
            return standard.units(cbuf, off, len);
        }
        if (next >= units.length && !fill()) {
            return -1;
        }
        int n = units.length - next < len ? units.length - next : len;
        if (n > 1 && next + n < units.length && units[next + n - 1] >= 0xd800 && units[next + n - 1] <= 0xdbff) {
            // the two units of a character outside the BMP are read together
            n--;
        }
        System.arraycopy(units, next, cbuf, off, n);
        next += n;
        return n;
    }

    public boolean ready() throws IOException {
        open();
        return next < units.length || in.available() > 0;
    }

    public void close() throws IOException {
        InputStream under = in;
        if (under != null) {
            in = null;
            under.close();
        }
    }

    private abstract static class Decoding {

        abstract boolean fill(InputStreamReader reader) throws IOException;

    }

    // fill() through the decoder: the bytes it leaves wait for the next read. Bytes it
    // reports stay, so the next read reports them again; the characters decoded before
    // them in the same read are not handed over.
    private static final class Decoder extends Decoding {

        private final CharsetDecoder decoder;

        Decoder(CharsetDecoder decoder) {
            this.decoder = decoder;
        }

        boolean fill(InputStreamReader reader) throws IOException {
            byte[] bytes = reader.bytes;
            while (!reader.ended) {
                int n = reader.in.read(bytes, reader.held, bytes.length - reader.held);
                boolean end = n < 0;
                ByteBuffer source = ByteBuffer.wrap(bytes, 0, reader.held + (end ? 0 : n));
                CharBuffer target = CharBuffer
                    .allocate(source.remaining() * (int) Math.ceil(decoder.maxCharsPerByte()) + 2);
                CoderResult result = decoder.decode(source, target, end);
                reader.held = source.limit();
                if (result.isError()) {
                    result.throwException();
                }
                reader.ended = end;
                if (end) {
                    decoder.flush(target);
                }
                reader.held = source.remaining();
                System.arraycopy(bytes, source.position(), bytes, 0, reader.held);
                target.flip();
                reader.units = new char[target.remaining()];
                target.get(reader.units);
                reader.next = 0;
                if (reader.units.length > 0) {
                    return true;
                }
            }
            return false;
        }

    }
}
