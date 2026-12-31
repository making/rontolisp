// Written for rontolisp's experimental Java subset; nothing here is copied or translated
// from a JDK or from a test library (.kb/java-frontend-provenance.md). Lowered with
// every program that names it.
package rontolisp.internal;

import org.opentest4j.AssertionFailedError;

// Where in a run's own files a throwable was made: the mark it took as it was made
// (JavaLowering.TEST_MARK), what surefire and AssertJ write of it, and the mark of a
// failure an assertion class of the program made. Outside a run of tests no throwable
// has a mark, and nothing here writes a line.
public final class Where {

    private Where() {
    }

    // The mark of a throwable, frame << 16 | line, 0 for none.
    static native int at(Throwable thrown);

    // The frame a mark's index names: "pkg.Class.method(File.java".
    static native String frame(int index);

    private static native void mark(Throwable thrown, int mark);

    // The functions of the program's assertion classes that are running, the innermost
    // first: a list of the frame of each and the mark it was called at.
    private static native Object checks();

    private static native int checkFrame(Object checks);

    private static native int checkCalled(Object checks);

    private static native Object outerChecks(Object checks);

    // The line of a throwable's trace surefire writes under a problem, the first of the
    // run's own files, "" for none.
    static String trace(Throwable thrown) {
        int mark = at(thrown);
        return mark == 0 ? "" : "\n\tat " + frame(mark >>> 16) + ':' + (mark & 0xFFFF) + ')';
    }

    // The frames Thread.getStackTrace() answers in a program that reads its own AssertJ,
    // soft assertions or not: a JDK's stack is longer than the one frame a mark names,
    // and AssertJ's GroupTypeDescription reads the frame at depth 5 of it.
    public static StackTraceElement[] stack() {
        StackTraceElement[] frames = new StackTraceElement[6];
        StackTraceElement frame = new StackTraceElement("java.lang.Thread", "getStackTrace", "Thread.java", 0);
        for (int i = 0; i < frames.length; i++) {
            frames[i] = frame;
        }
        return frames;
    }

    // The frames setStackTrace kept on a throwable, null where it kept none: a program
    // that makes soft assertions of its own AssertJ has the slot.
    private static native StackTraceElement[] stored(Throwable thrown);

    // Keeps the frames a throwable is given, for the copy a failure's decoration makes.
    private static native void store0(Throwable thrown, StackTraceElement[] stackTrace);

    // setStackTrace of a program that makes soft assertions of its own AssertJ: the
    // frames are kept where getStackTrace answers them.
    public static void setStackTrace(Throwable thrown, StackTraceElement[] stackTrace) {
        thrown.setStackTrace(stackTrace);
        store0(thrown, stackTrace);
    }

    // The frames Throwable.getStackTrace() answers in a program that makes soft
    // assertions of its own AssertJ: the ones setStackTrace kept where it kept any, else
    // the one of its mark.
    public static StackTraceElement[] framesKept(Throwable thrown) {
        StackTraceElement[] kept = stored(thrown);
        if (kept != null && kept.length > 0) {
            return kept;
        }
        return frames(thrown);
    }

    // The frames Throwable.getStackTrace() answers in a run: the one of its mark, none
    // where it has no mark.
    public static StackTraceElement[] frames(Throwable thrown) {
        int mark = at(thrown);
        if (mark == 0) {
            return new StackTraceElement[0];
        }
        String frame = frame(mark >>> 16);
        int open = frame.indexOf('(');
        int dot = frame.lastIndexOf('.', open);
        return new StackTraceElement[] { new StackTraceElement(frame.substring(0, dot),
                frame.substring(dot + 1, open), frame.substring(open + 1), mark & 0xFFFF) };
    }

    // The frame a walk of the stack finds running in a run: the code that calls a mock,
    // where that is not of the run's own files (JavaLowering.MOCK_MARK), else theirs.
    public static StackTraceElement[] running() {
        Throwable here = new Throwable();
        int mark = calling();
        if (mark != 0) {
            mark(here, mark);
        }
        return frames(here);
    }

    private static native int calling();

    // The line AssertJ ends a failure's message with, "at Class.method(Class.java:12)" --
    // the class by its binary name in its package and the file named after it, as
    // measured --, or null where none is written: a failure with no message, with no
    // mark, or of another class than AssertionError and AssertionFailedError. Measured of
    // AssertJ 3.27: those two get one, and so does a class of the program's with a public
    // constructor of a message and a cause, which is not written here; a class with none,
    // an anonymous one and a MultipleFailuresError get none.
    private static String line(Throwable failure) {
        Class<?> type = failure.getClass();
        int mark = type == AssertionError.class || type == AssertionFailedError.class ? at(failure) : 0;
        if (mark == 0 || failure.getMessage() == null) {
            return null;
        }
        String frame = frame(mark >>> 16);
        int open = frame.indexOf('(');
        int dot = frame.lastIndexOf('.', open);
        String name = frame.substring(0, dot);
        name = name.substring(name.lastIndexOf('.') + 1);
        return "at " + name + frame.substring(dot, open) + '(' + name + ".java:" + (mark & 0xFFFF) + ')';
    }

    // A message ended with a line: in place of the line break it ends with, never twice.
    private static String ended(String message, String line) {
        if (message.endsWith(line)) {
            return message;
        }
        return message + (message.endsWith("\n") ? "" : "\n") + line;
    }

    // What AssertJ writes of a failure among others: its message with the line, or,
    // where no line is known of a failure that has one under AssertJ, AssertJ's text
    // without it -- and without the line break it takes the place of.
    public static String said(Throwable failure) {
        String message = failure.getMessage();
        String line = line(failure);
        if (line != null) {
            return ended(message, line);
        }
        Class<?> type = failure.getClass();
        if (message != null && message.endsWith("\n")
                && (type == AssertionError.class || type == AssertionFailedError.class)) {
            return message.substring(0, message.length() - 1);
        }
        return String.valueOf(message);
    }

    // A failure as soft assertions answer what they collected: a copy whose message ends
    // with the line, with the cause, what was suppressed and the mark of the failure;
    // the failure itself where no line is written. Measured: each answer is a copy of its
    // own, and the failure handed to what is told of each is not changed.
    @SuppressWarnings("unchecked")
    public static <T extends Throwable> T copy(T failure) {
        String line = line(failure);
        if (line == null) {
            return failure;
        }
        String message = ended(failure.getMessage(), line);
        Throwable copy;
        if (failure instanceof AssertionFailedError failed) {
            // the values compared are not kept: the subset has no getter of them
            copy = failed.isExpectedDefined() ? new AssertionFailedError(message, null, null, failure.getCause())
                    : new AssertionFailedError(message, failure.getCause());
        }
        else {
            copy = new AssertionError(message, failure.getCause());
        }
        for (Throwable suppressed : failure.getSuppressed()) {
            copy.addSuppressed(suppressed);
        }
        mark(copy, at(failure));
        return (T) copy;
    }

    // A failure a check made of its own (failWithMessage) names the code that called the
    // check: measured, a JDK's trace of it starts past the frames of the classes the
    // assertion is an instance of, which are left out from the innermost on.
    public static void calledBy(Throwable failure, Object assertion) {
        int mark = at(failure);
        for (Object checks = checks(); mark != 0 && checks != null; checks = outerChecks(checks)) {
            int frame = checkFrame(checks);
            if (frame != mark >>> 16 || !of(assertion, frame(frame))) {
                break;
            }
            mark = checkCalled(checks);
        }
        if (mark != at(failure)) {
            mark(failure, mark);
        }
    }

    // Whether an object is an instance of the class a frame is a function of.
    private static boolean of(Object value, String frame) {
        String owner = frame.substring(0, frame.lastIndexOf('.', frame.indexOf('(')));
        for (Class<?> type = value.getClass(); type != null; type = type.getSuperclass()) {
            if (type.getName().equals(owner)) {
                return true;
            }
        }
        return false;
    }
}
