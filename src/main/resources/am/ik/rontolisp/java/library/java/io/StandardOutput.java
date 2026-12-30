// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.io;

// System.out and System.err as objects: a PrintStream whose characters and whose bytes go
// to the host's stream as they are, in the order they are written.
final class StandardOutput extends PrintStream {

    private static StandardOutput out;

    private static StandardOutput err;

    private final boolean error;

    private StandardOutput(boolean error) {
        this.error = error;
    }

    static PrintStream out() {
        if (replaced()) {
            return Replaced.out;
        }
        synchronized (StandardOutput.class) {
            if (out == null) {
                out = new StandardOutput(false);
            }
            return out;
        }
    }

    static PrintStream err() {
        if (replaced()) {
            return Replaced.err;
        }
        synchronized (StandardOutput.class) {
            if (err == null) {
                err = new StandardOutput(true);
            }
            return err;
        }
    }

    // Whether the program replaces System.out or System.err: every print of it is then the
    // object's, IO's too.
    private static native boolean replaced();

    /** The streams of a program that replaces one: the host's until it does. */
    private static final class Replaced {

        static PrintStream out = new StandardOutput(false);

        static PrintStream err = new StandardOutput(true);
    }

    /** What System.setOut and setErr do; null is taken, as by a JDK. */
    static void replace(boolean error, PrintStream stream) {
        if (error) {
            Replaced.err = stream;
        }
        else {
            Replaced.out = stream;
        }
    }

    /** What IO.print and IO.println do: the member taking an object, a flush after a print. */
    static void say(Object text, boolean line) {
        PrintStream out = Replaced.out;
        if (line) {
            out.println(text);
        }
        else {
            out.print(text);
            out.flush();
        }
    }

    /** What IO.println() does. */
    static void say() {
        Replaced.out.println();
    }

    private static native void write0(boolean error, String text);

    private static native void put0(boolean error, int character);

    // the low eight bits of a value, and octets[start..end)
    private static native void octet0(boolean error, int octet);

    private static native void octets0(boolean error, byte[] octets, int start, int end);

    // whether a text of the program can hold half a surrogate pair alone, and what
    // writes such a text as the host's encoder does
    private static native boolean halves();

    private static native void text0(boolean error, String text, boolean line);

    private static native void flush0(boolean error);

    void text(String s) {
        write0(error, s);
    }

    void text(String s, boolean line) {
        if (halves()) {
            text0(error, s, line);
        }
        else {
            write0(error, s);
            if (line) {
                put0(error, '\n');
            }
        }
    }

    public void write(int b) {
        octet0(error, b);
    }

    public void write(byte[] buf, int off, int len) {
        java.util.Objects.checkFromIndexSize(off, len, buf.length);
        octets0(error, buf, off, off + len);
    }

    public void flush() {
        flush0(error);
    }

    public void close() {
        flush0(error);
    }

    public boolean checkError() {
        flush0(error);
        return false;
    }
}
