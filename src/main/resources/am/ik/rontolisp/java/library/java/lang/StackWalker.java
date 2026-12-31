// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.lang;

import java.util.Objects;
import java.util.Set;
import java.util.Spliterator;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

// No frame is kept where a program runs (Throwable.getStackTrace() answers none), so a
// walk hands the one frame known: the main the program was launched by, on the thread
// running it and once it is called. A program launched by no main and any other thread
// walk no frame. In a run of tests a walk hands two (walked): the code that called it,
// which the compiler tells, and the code of the run's own files that is running, which
// the run marks (rontolisp.internal.Where), or where none is, the run.
public final class StackWalker {

    public enum Option {

        RETAIN_CLASS_REFERENCE, DROP_METHOD_INFO, SHOW_REFLECT_FRAMES, SHOW_HIDDEN_FRAMES

    }

    public interface StackFrame {

        String getClassName();

        String getMethodName();

        Class<?> getDeclaringClass();

        default java.lang.invoke.MethodType getMethodType() {
            throw new UnsupportedOperationException();
        }

        default String getDescriptor() {
            throw new UnsupportedOperationException();
        }

        int getByteCodeIndex();

        String getFileName();

        int getLineNumber();

        boolean isNativeMethod();

        StackTraceElement toStackTraceElement();

    }

    private static final StackWalker PLAIN = new StackWalker(false, false);

    private final boolean retains;

    private final boolean drops;

    private StackWalker(boolean retains, boolean drops) {
        this.retains = retains;
        this.drops = drops;
    }

    public static StackWalker getInstance() {
        return PLAIN;
    }

    public static StackWalker getInstance(Option option) {
        Objects.requireNonNull(option);
        return new StackWalker(option == Option.RETAIN_CLASS_REFERENCE, option == Option.DROP_METHOD_INFO);
    }

    public static StackWalker getInstance(Set<Option> options) {
        return options.isEmpty() ? PLAIN : made(options);
    }

    public static StackWalker getInstance(Set<Option> options, int estimateDepth) {
        if (estimateDepth <= 0) {
            throw new IllegalArgumentException("estimateDepth must be > 0");
        }
        return made(options);
    }

    private static StackWalker made(Set<Option> options) {
        return new StackWalker(options.contains(Option.RETAIN_CLASS_REFERENCE),
                options.contains(Option.DROP_METHOD_INFO));
    }

    public <T> T walk(Function<? super Stream<StackFrame>, ? extends T> function) {
        Objects.requireNonNull(function);
        Class<?> launched = launched0();
        Walk walk = new Walk(launched == null ? null : new Launched(launched, this.retains, this.drops));
        try {
            return function.apply(StreamSupport.stream(walk, false));
        }
        finally {
            walk.over = true;
        }
    }

    public void forEach(Consumer<? super StackFrame> action) {
        Objects.requireNonNull(action);
        Class<?> launched = launched0();
        if (launched != null) {
            action.accept(new Launched(launched, this.retains, this.drops));
        }
    }

    // walk and forEach as a call of them in a run of tests makes them (JavaLowering.call):
    // told where the code calling is, by no class where it is of the run's own files,
    // whose mark tells it. The frames between it and the next are not known.
    static <T> T walked(StackWalker walker, Function<? super Stream<StackFrame>, ? extends T> function, String type,
            String method, String file, int line) {
        Objects.requireNonNull(function);
        return function.apply(walker.known(type, method, file, line).stream());
    }

    static void eached(StackWalker walker, Consumer<? super StackFrame> action, String type, String method,
            String file, int line) {
        Objects.requireNonNull(action);
        walker.known(type, method, file, line).forEach(action);
    }

    private java.util.List<StackFrame> known(String type, String method, String file, int line) {
        java.util.List<StackFrame> frames = new java.util.ArrayList<>();
        if (type != null) {
            frames.add(new Marked(new StackTraceElement(type, method, file, line), this.retains, this.drops));
        }
        StackTraceElement[] running = rontolisp.internal.Where.running();
        if (running.length == 0) {
            running = new StackTraceElement[] {
                    new StackTraceElement("rontolisp.internal.TestRun", "test", "TestRun.java", -1) };
        }
        for (StackTraceElement frame : running) {
            frames.add(new Marked(frame, this.retains, this.drops));
        }
        return frames;
    }

    // The class declaring the main the program was launched by, where that main is
    // running on this thread; null anywhere else.
    private static native Class<?> launched0();

    // The frames of one walk, which end with it: a stream kept past its walk walks
    // nothing.
    private static final class Walk implements Spliterator<StackFrame> {

        private StackFrame next;

        boolean over;

        Walk(StackFrame only) {
            this.next = only;
        }

        @Override
        public boolean tryAdvance(Consumer<? super StackFrame> action) {
            if (this.over) {
                throw new IllegalStateException("This stack stream is not valid for walking.");
            }
            StackFrame frame = this.next;
            if (frame == null) {
                return false;
            }
            this.next = null;
            action.accept(frame);
            return true;
        }

        @Override
        public Spliterator<StackFrame> trySplit() {
            return null;
        }

        @Override
        public long estimateSize() {
            return this.next == null ? 0 : 1;
        }

        @Override
        public int characteristics() {
            return ORDERED | IMMUTABLE | NONNULL;
        }

    }

    // A frame a run of tests knows.
    private static final class Marked implements StackFrame {

        private final StackTraceElement element;

        private final boolean retains;

        private final boolean drops;

        Marked(StackTraceElement element, boolean retains, boolean drops) {
            this.element = element;
            this.retains = retains;
            this.drops = drops;
        }

        private StackTraceElement kept() {
            if (this.drops) {
                throw new UnsupportedOperationException();
            }
            return this.element;
        }

        @Override
        public String getClassName() {
            return this.element.getClassName();
        }

        @Override
        public String getMethodName() {
            return kept().getMethodName();
        }

        @Override
        public Class<?> getDeclaringClass() {
            throw new UnsupportedOperationException(this.retains
                    ? "the class of a frame of a run of tests is not supported by the experimental Java subset yet"
                    : "No access to RETAIN_CLASS_REFERENCE");
        }

        @Override
        public int getByteCodeIndex() {
            kept();
            return -1;
        }

        @Override
        public String getFileName() {
            return kept().getFileName();
        }

        @Override
        public int getLineNumber() {
            return kept().getLineNumber();
        }

        @Override
        public boolean isNativeMethod() {
            kept();
            return false;
        }

        @Override
        public StackTraceElement toStackTraceElement() {
            return kept();
        }

        @Override
        public String toString() {
            return this.drops ? getClassName() + " " : this.element.toString();
        }

    }

    // The main a program was launched by. Where it runs has no file, line or code
    // index a frame could name.
    private static final class Launched implements StackFrame {

        private final Class<?> declaring;

        private final boolean retains;

        private final boolean drops;

        Launched(Class<?> declaring, boolean retains, boolean drops) {
            this.declaring = declaring;
            this.retains = retains;
            this.drops = drops;
        }

        private void methodKept() {
            if (this.drops) {
                throw new UnsupportedOperationException();
            }
        }

        @Override
        public String getClassName() {
            return this.declaring.getName();
        }

        @Override
        public String getMethodName() {
            methodKept();
            return "main";
        }

        @Override
        public Class<?> getDeclaringClass() {
            if (!this.retains) {
                throw new UnsupportedOperationException("No access to RETAIN_CLASS_REFERENCE");
            }
            return this.declaring;
        }

        @Override
        public int getByteCodeIndex() {
            methodKept();
            return -1;
        }

        @Override
        public String getFileName() {
            methodKept();
            return null;
        }

        @Override
        public int getLineNumber() {
            methodKept();
            return -1;
        }

        @Override
        public boolean isNativeMethod() {
            methodKept();
            return false;
        }

        @Override
        public StackTraceElement toStackTraceElement() {
            methodKept();
            return new StackTraceElement(getClassName(), "main", null, -1);
        }

        @Override
        public String toString() {
            return this.drops ? getClassName() + " " : toStackTraceElement().toString();
        }

    }

}
