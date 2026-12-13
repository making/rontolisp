// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.io;

import java.nio.charset.Charset;
import java.util.Locale;

// No target has a console: System.console() answers null, as a JDK does where its input
// is no terminal, and nothing makes an instance. The members are here for a program that
// asks for the console first to name; none of them runs.
public class Console implements Flushable {

    private Console() {
    }

    private static IllegalStateException none() {
        return new IllegalStateException("no console");
    }

    public PrintWriter writer() {
        throw none();
    }

    public Reader reader() {
        throw none();
    }

    public Console format(String format, Object... args) {
        throw none();
    }

    public Console format(Locale locale, String format, Object... args) {
        throw none();
    }

    public Console printf(String format, Object... args) {
        throw none();
    }

    public Console printf(Locale locale, String format, Object... args) {
        throw none();
    }

    public String readLine(String format, Object... args) {
        throw none();
    }

    public String readLine(Locale locale, String format, Object... args) {
        throw none();
    }

    public String readLine() {
        throw none();
    }

    public char[] readPassword(String format, Object... args) {
        throw none();
    }

    public char[] readPassword(Locale locale, String format, Object... args) {
        throw none();
    }

    public char[] readPassword() {
        throw none();
    }

    public void flush() {
        throw none();
    }

    public Charset charset() {
        throw none();
    }

    public boolean isTerminal() {
        throw none();
    }
}
