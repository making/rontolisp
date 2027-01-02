// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.lang;

import java.io.Serializable;
import rontolisp.internal.Cold;

// The cause is unset until a constructor or initCause sets it, and then fixed; a trace
// is the exception with its causes (what getCause answers, which a subclass may
// override) and the exceptions it suppressed, with no frame: what printStackTrace
// prints, and what is reported of an exception nothing caught.
public class Throwable implements Serializable {

    private String message;

    private Throwable cause;

    private boolean causeSet;

    private Throwable[] suppressed;

    private int suppressedCount;

    private static int traces;

    private int traced;

    public Throwable() {
    }

    public Throwable(String message) {
        this.message = message;
    }

    public Throwable(String message, Throwable cause) {
        this.message = message;
        this.cause = cause;
        this.causeSet = true;
    }

    public Throwable(Throwable cause) {
        this.message = cause == null ? null : cause.toString();
        this.cause = cause;
        this.causeSet = true;
    }

    public String getMessage() {
        return message;
    }

    public String getLocalizedMessage() {
        return getMessage();
    }

    public Throwable getCause() {
        return cause;
    }

    public Throwable initCause(Throwable cause) {
        if (causeSet) {
            throw new IllegalStateException("Can't overwrite cause with " + (cause == null ? "a null" : cause.toString()), this);
        }
        if (cause == this) {
            throw new IllegalArgumentException("Self-causation not permitted", this);
        }
        this.cause = cause;
        this.causeSet = true;
        return this;
    }

    @Cold
    public final void addSuppressed(Throwable exception) {
        if (exception == this) {
            throw new IllegalArgumentException("Self-suppression not permitted", exception);
        }
        if (exception == null) {
            throw new NullPointerException("Cannot suppress a null exception.");
        }
        if (suppressed == null) {
            suppressed = new Throwable[2];
        }
        else if (suppressedCount == suppressed.length) {
            Throwable[] grown = new Throwable[suppressedCount * 2];
            System.arraycopy(suppressed, 0, grown, 0, suppressedCount);
            suppressed = grown;
        }
        suppressed[suppressedCount++] = exception;
    }

    public final Throwable[] getSuppressed() {
        Throwable[] copy = new Throwable[suppressedCount];
        if (suppressedCount > 0) {
            System.arraycopy(suppressed, 0, copy, 0, suppressedCount);
        }
        return copy;
    }

    // No frame is kept, and none a program sets: a slot for them would be in every
    // program that throws (.kb/java-frontend.md, "Exceptions"). In a run of tests the
    // one frame known is the run's own file's where the throwable was made, its mark
    // (rontolisp.internal.Where); outside a run there is none.
    public StackTraceElement[] getStackTrace() {
        StackTraceElement[] frames = frames0(this);
        return frames == null ? new StackTraceElement[0] : frames;
    }

    // The frames a run of tests knows of a throwable; null outside a run.
    private static native StackTraceElement[] frames0(Throwable thrown);

    public void setStackTrace(StackTraceElement[] stackTrace) {
        for (int i = 0; i < stackTrace.length; i++) {
            if (stackTrace[i] == null) {
                throw new NullPointerException("stackTrace[" + i + "]");
            }
        }
    }

    public Throwable fillInStackTrace() {
        return this;
    }

    public String toString() {
        String name = getClass().getName();
        String text = getLocalizedMessage();
        return text == null ? name : name + ": " + text;
    }

    @Cold
    public void printStackTrace() {
        System.err.println(trace(this));
    }

    @Cold
    public void printStackTrace(java.io.PrintStream s) {
        s.println(trace(this));
    }

    @Cold
    public void printStackTrace(java.io.PrintWriter s) {
        s.println(trace(this));
    }

    // What printStackTrace writes of an exception, and what is reported of one nothing
    // caught: the exception, then the suppressed exceptions and the cause under it,
    // each once, the second time a circular reference. An exception written keeps the
    // number of the trace that wrote it, which the trace hands down: a trace made while
    // it runs (by a toString() it calls, or on another thread) takes a number of its
    // own and leaves its marks alone. The lines are one text built by concatenation:
    // an array of the exceptions seen and a StringBuilder cost each program that
    // reports an exception more than the trace itself (.kb/java-frontend.md,
    // "Exceptions"). Two traces of one exception at once can take each other's marks.
    @Cold
    private static String trace(Throwable thrown) {
        int number = ++traces;
        thrown.traced = number;
        return thrown.enclosed(number, "", thrown.toString());
    }

    @Cold
    private String enclosed(int number, String prefix, String lines) {
        for (int i = 0; i < suppressedCount; i++) {
            lines = suppressed[i].under(number, "Suppressed: ", prefix + "\t", lines);
        }
        Throwable next = getCause();
        return next == null ? lines : next.under(number, "Caused by: ", prefix, lines);
    }

    @Cold
    private String under(int number, String caption, String prefix, String lines) {
        String line = lines + "\n" + prefix + caption;
        if (traced == number) {
            return line + "[CIRCULAR REFERENCE: " + toString() + "]";
        }
        traced = number;
        return enclosed(number, prefix, line + toString());
    }
}
