import java.lang.StackWalker.Option;
import java.lang.StackWalker.StackFrame;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Stream;

public class Walk4 {

    static String say(Supplier<Object> asked) {
        try {
            return String.valueOf(asked.get());
        }
        catch (RuntimeException e) {
            return e.getClass().getName() + ": " + e.getMessage();
        }
    }

    static Optional<StackFrame> mainFrame(StackWalker walker) {
        return walker.walk(frames -> frames.filter(frame -> frame.getMethodName().equals("main")).findFirst());
    }

    public static void main(String[] args) throws Exception {
        System.out.println(Arrays.toString(Option.values()));
        StackWalker plain = StackWalker.getInstance();
        StackWalker retaining = StackWalker.getInstance(Option.RETAIN_CLASS_REFERENCE);
        System.out.println("all " + plain.walk(frames -> frames.map(StackFrame::toString).toList()));
        StackFrame frame = mainFrame(retaining).orElseThrow();
        System.out.println("class " + frame.getClassName() + " " + frame.getDeclaringClass() + " " + frame.getMethodName());
        System.out.println("where " + frame.getFileName() + " " + (frame.getLineNumber() > 0) + " " + (frame.getByteCodeIndex() >= 0) + " " + frame.isNativeMethod());
        System.out.println("type " + say(frame::getMethodType) + " " + say(frame::getDescriptor));
        System.out.println("element " + frame.toStackTraceElement().getClassName() + " " + frame.toStackTraceElement().getMethodName());
        StackFrame bare = mainFrame(plain).orElseThrow();
        System.out.println("bare " + say(bare::getDeclaringClass) + " | " + say(bare::getMethodType) + " | " + say(bare::getDescriptor) + " | " + bare.getMethodName());
        System.out.println("dropped " + say(() -> StackWalker.getInstance(Option.DROP_METHOD_INFO).walk(frames -> frames.map(StackFrame::getMethodName).toList())));
        StackWalker dropping = StackWalker.getInstance(Set.of(Option.DROP_METHOD_INFO, Option.RETAIN_CLASS_REFERENCE));
        System.out.println("dropping " + say(() -> dropping.walk(frames -> frames.map(each -> each.getDeclaringClass().getName()).toList()))
                + " | " + say(() -> dropping.walk(frames -> frames.map(each -> each.getClassName()).toList()))
                + " | " + say(() -> dropping.walk(frames -> frames.findFirst().get().toStackTraceElement()))
                + " | " + say(() -> dropping.walk(frames -> frames.findFirst().get().getLineNumber()))
                + " | " + say(() -> dropping.walk(frames -> frames.findFirst().get().getFileName()))
                + " | " + say(() -> dropping.walk(frames -> frames.findFirst().get().getByteCodeIndex()))
                + " | " + say(() -> dropping.walk(frames -> frames.findFirst().get().isNativeMethod()))
                + " | " + say(() -> dropping.walk(frames -> frames.findFirst().get().getMethodType()))
                + " | " + say(() -> dropping.walk(frames -> frames.findFirst().get().toString())));
        System.out.println("nulls " + say(() -> StackWalker.getInstance((Option) null)) + " | " + say(() -> StackWalker.getInstance((Set<Option>) null))
                + " | " + say(() -> StackWalker.getInstance(Set.of(), 0)) + " | " + say(() -> StackWalker.getInstance(Set.of(), -1)) + " | " + say(() -> StackWalker.getInstance(Set.of(), 1) != null)
                + " | " + say(() -> plain.walk(null)) + " | " + say(() -> { plain.forEach(null); return "none"; }));
        Stream<StackFrame> leaked = plain.walk(frames -> frames);
        System.out.println("leaked " + say(leaked::count));
        System.out.println("nothing " + say(() -> plain.walk(frames -> null)));
        System.out.println("same " + (StackWalker.getInstance() == StackWalker.getInstance()) + " " + (retaining == StackWalker.getInstance(Option.RETAIN_CLASS_REFERENCE)));
        int[] count = new int[1];
        retaining.forEach(each -> count[0]++);
        System.out.println("each " + (count[0] > 0));
        Thread other = new Thread(() -> System.out.println("thread " + mainFrame(retaining).map(StackFrame::getClassName)));
        other.start();
        other.join();
        System.out.println("string " + plain + " " + frame.equals(mainFrame(retaining).orElseThrow()) + " " + frame.toString().startsWith("Walk4.main(Walk4.java:"));
    }
}
