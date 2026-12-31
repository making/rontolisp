// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.util;

import java.io.BufferedWriter;
import java.io.Closeable;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.Flushable;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintStream;
import java.io.UnsupportedEncodingException;
import java.nio.charset.Charset;

// A format written to an Appendable: the run time's format of String.format, its pieces
// appended as it reaches them -- a run of the control's text as a range of it, a
// converted argument as one text with its padding -- so that what an append refuses
// with an IOException is kept for ioException() and the format goes on with the next
// piece. A %t is written in the words of the locale (the root's, English, British or
// Canadian); another locale is refused where the format would need its own data
// (rontolisp.internal.Locales.control). A Formattable is handed a Formatter of the
// locale the format was given.
public final class Formatter implements Closeable, Flushable {

    private final Appendable a;

    private final Locale l;

    /** The locale of the format being written, which a Formattable's Formatter has. */
    private Locale current;

    private IOException lastException;

    private boolean closed;

    public Formatter() {
        this(new StringBuilder(), rontolisp.internal.Locales.format());
    }

    public Formatter(Appendable a) {
        this(a, rontolisp.internal.Locales.format());
    }

    public Formatter(Locale l) {
        this(new StringBuilder(), l);
    }

    public Formatter(Appendable a, Locale l) {
        this.a = a == null ? new StringBuilder() : a;
        this.l = l;
        this.current = l;
    }

    public Formatter(PrintStream ps) {
        this((Appendable) Objects.requireNonNull(ps), rontolisp.internal.Locales.format());
    }

    public Formatter(OutputStream os) {
        this(new BufferedWriter(new OutputStreamWriter(os)), rontolisp.internal.Locales.format());
    }

    public Formatter(OutputStream os, String csn) throws UnsupportedEncodingException {
        this(os, csn, rontolisp.internal.Locales.format());
    }

    public Formatter(OutputStream os, String csn, Locale l) throws UnsupportedEncodingException {
        this(new BufferedWriter(new OutputStreamWriter(os, csn)), l);
    }

    public Formatter(OutputStream os, Charset charset, Locale l) {
        this(new BufferedWriter(new OutputStreamWriter(os, charset)), l);
    }

    // A file, made or emptied, written at flush() and close(); a charset's name is looked
    // up before the file is opened.
    public Formatter(String fileName) throws FileNotFoundException {
        this(new FileOutputStream(fileName));
    }

    public Formatter(String fileName, String csn) throws FileNotFoundException, UnsupportedEncodingException {
        this(fileName, csn, rontolisp.internal.Locales.format());
    }

    public Formatter(String fileName, String csn, Locale l) throws FileNotFoundException, UnsupportedEncodingException {
        this(rontolisp.internal.Support.charset(Objects.requireNonNull(csn, "charsetName")), l, new File(fileName));
    }

    public Formatter(String fileName, Charset charset, Locale l) throws IOException {
        this(Objects.requireNonNull(charset, "charset"), l, new File(fileName));
    }

    public Formatter(File file) throws FileNotFoundException {
        this(new FileOutputStream(file));
    }

    public Formatter(File file, String csn) throws FileNotFoundException, UnsupportedEncodingException {
        this(file, csn, rontolisp.internal.Locales.format());
    }

    public Formatter(File file, String csn, Locale l) throws FileNotFoundException, UnsupportedEncodingException {
        this(rontolisp.internal.Support.charset(Objects.requireNonNull(csn, "charsetName")), l, file);
    }

    public Formatter(File file, Charset charset, Locale l) throws IOException {
        this(Objects.requireNonNull(charset, "charset"), l, file);
    }

    private Formatter(Charset charset, Locale l, File file) throws FileNotFoundException {
        this(new FileOutputStream(file), charset, l);
    }

    private void ensureOpen() {
        if (closed) {
            throw new FormatterClosedException();
        }
    }

    public Locale locale() {
        ensureOpen();
        return l;
    }

    public Appendable out() {
        ensureOpen();
        return a;
    }

    public String toString() {
        ensureOpen();
        return a.toString();
    }

    public void flush() {
        ensureOpen();
        if (a instanceof Flushable flushable) {
            try {
                flushable.flush();
            }
            catch (IOException ex) {
                lastException = ex;
            }
        }
    }

    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        if (a instanceof Closeable closeable) {
            try {
                closeable.close();
            }
            catch (IOException ex) {
                lastException = ex;
            }
        }
    }

    public IOException ioException() {
        return lastException;
    }

    public Formatter format(String format, Object... args) {
        return format(l, format, args);
    }

    public Formatter format(Locale l, String format, Object... args) {
        ensureOpen();
        if (rontolisp.internal.Locales.foreign()) {
            rontolisp.internal.Locales.control(l, format);
        }
        current = l;
        try {
            format0(this, l, format, args);
        }
        finally {
            current = this.l;
        }
        return this;
    }

    /**
     * The run time's format of the control and the arguments, appended through put; the
     * locale is handed to the conversions that write in its words.
     */
    private static native void format0(Formatter formatter, Locale l, String format, Object[] args);

    /**
     * A piece of a format: the text from start to end, or all of it where end is
     * negative.
     */
    static void put(Formatter formatter, CharSequence s, int start, int end) {
        try {
            if (end < 0) {
                formatter.a.append(s);
            }
            else {
                formatter.a.append(s, start, end);
            }
        }
        catch (IOException ex) {
            formatter.lastException = ex;
        }
    }

    // What a call whose control is known where it is compiled calls in place of the walk
    // (JavaIntrinsics.streamed): opened, once the arguments have their values, then
    // piece for each text.
    static void opened(Formatter formatter) {
        formatter.ensureOpen();
    }

    static void piece(Formatter formatter, String text) {
        try {
            formatter.a.append(text);
        }
        catch (IOException ex) {
            formatter.lastException = ex;
        }
    }

    /** The Formatter a Formattable writes itself into, of the format being written. */
    Formatter written() {
        return new Formatter(a, current);
    }
}
