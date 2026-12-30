// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.io;

// System.in: the host's standard input, a stream of characters, read as the bytes of
// their UTF-8. A read of several bytes or characters waits for the first and goes on
// while the host has the next at hand; where the host cannot say (wasm), to the end of
// the line -- so that a program reading lines does not wait for more than one. Once
// closed it is at its end (a Scanner closed over it closes it), where a JDK's refuses a
// read: no exception class in a program that reads bytes and throws none.
final class StandardInput extends InputStream {

    private static StandardInput in;

    private boolean closed;

    // the bytes of the character read last that no read has taken yet
    private final byte[] left = new byte[4];

    private int leftAt;

    private int leftEnd;

    // the low surrogate of a character outside the BMP whose high one was read, or -1
    private int low = -1;

    private StandardInput() {
    }

    static InputStream in() {
        if (replaced()) {
            return Replaced.in;
        }
        synchronized (StandardInput.class) {
            if (in == null) {
                in = new StandardInput();
            }
            return in;
        }
    }

    // Whether the program replaces System.in.
    private static native boolean replaced();

    /** The stream of a program that replaces it: the host's until it does. */
    private static final class Replaced {

        static InputStream in = new StandardInput();

        // what IO.readln() reads: made over the stream of its first call and kept
        static BufferedReader lines;
    }

    /** What System.setIn does; null is taken, as by a JDK. */
    static void replace(InputStream stream) {
        Replaced.in = stream;
    }

    /** What IO.readln() does. */
    static String readln() {
        try {
            synchronized (StandardInput.class) {
                if (Replaced.lines == null) {
                    Replaced.lines = new BufferedReader(new InputStreamReader(Replaced.in));
                }
            }
            return Replaced.lines.readLine();
        }
        catch (IOException e) {
            throw new IOError(e);
        }
    }

    // The next character of the standard input, -1 at its end.
    private static native int read0();

    // The next octet of the standard input, -1 at its end.
    private static native int rawRead0();

    private static native boolean ready0();

    // Whether a read of several goes on after the byte or character read last.
    private static native boolean more0(int last);

    public void close() {
        closed = true;
    }

    public int read() {
        if (closed) {
            return -1;
        }
        if (leftAt < leftEnd) {
            return left[leftAt++] & 0xff;
        }
        if (low < 0) {
            return rawRead0();
        }
        int c = low;
        low = -1;
        leftAt = 0;
        leftEnd = 0;
        if (c < 0x800) {
            left[leftEnd++] = (byte) (0x80 | (c & 0x3f));
            return 0xc0 | (c >> 6);
        }
        if (c < 0x10000) {
            left[leftEnd++] = (byte) (0x80 | ((c >> 6) & 0x3f));
            left[leftEnd++] = (byte) (0x80 | (c & 0x3f));
            return 0xe0 | (c >> 12);
        }
        left[leftEnd++] = (byte) (0x80 | ((c >> 12) & 0x3f));
        left[leftEnd++] = (byte) (0x80 | ((c >> 6) & 0x3f));
        left[leftEnd++] = (byte) (0x80 | (c & 0x3f));
        return 0xf0 | (c >> 18);
    }

    public int read(byte[] b, int off, int len) {
        java.util.Objects.checkFromIndexSize(off, len, b.length);
        if (len == 0) {
            return 0;
        }
        int count = 0;
        while (count < len) {
            int next = read();
            if (next < 0) {
                return count == 0 ? -1 : count;
            }
            b[off + count++] = (byte) next;
            if (leftAt >= leftEnd && !more0(next)) {
                break;
            }
        }
        return count;
    }

    public int available() {
        if (closed) {
            return 0;
        }
        return leftEnd - leftAt > 0 ? leftEnd - leftAt : ready0() ? 1 : 0;
    }

    // Whether no part of a character waits to be read.
    boolean whole() {
        return low < 0 && leftAt >= leftEnd;
    }

    // The next line without the \n that ends it, null at the end.
    String line() {
        return closed ? null : line0();
    }

    private static native String line0();

    // The next UTF-16 unit, for a reader of characters: -1 at the end.
    int unit() {
        if (closed) {
            return -1;
        }
        if (low >= 0) {
            int unit = low;
            low = -1;
            return unit;
        }
        if (leftAt < leftEnd) {
            // bytes of a character a read of bytes left: its characters are lost
            leftAt = leftEnd;
            return 0xfffd;
        }
        int c = read0();
        if (c < 0x10000) {
            return c;
        }
        low = 0xdc00 | ((c - 0x10000) & 0x3ff);
        return 0xd800 | ((c - 0x10000) >> 10);
    }

    int units(char[] cbuf, int off, int len) {
        int count = 0;
        while (count < len) {
            int next = unit();
            if (next < 0) {
                return count == 0 ? -1 : count;
            }
            cbuf[off + count++] = (char) next;
            if (low < 0 && !more0(next)) {
                break;
            }
        }
        return count;
    }
}
