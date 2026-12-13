import java.lang.StackWalker.Option;
import java.lang.StackWalker.StackFrame;
import java.util.EnumSet;
import java.util.Set;

public class Walk3 {

    static { System.out.println("initializer " + StackWalker.getInstance().walk(frames -> frames.filter(frame -> frame.getMethodName().equals("main")).map(StackFrame::getClassName).toList())); }

    public static void main(String[] args) throws Exception {
        System.out.println("empty " + (StackWalker.getInstance(Set.of()) == StackWalker.getInstance()) + " " + (StackWalker.getInstance(EnumSet.noneOf(Option.class), 4) == StackWalker.getInstance()));
        StackWalker walker = StackWalker.getInstance(Option.RETAIN_CLASS_REFERENCE);
        System.out.println("twice " + walker.walk(frames -> frames.count() > 0) + " " + walker.walk(frames -> frames.count() > 0));
        System.out.println("closed " + walker.walk(frames -> { frames.close(); try { return frames.count(); } catch (RuntimeException e) { return e.toString(); } }));
        System.out.println("inner " + walker.walk(frames -> walker.walk(inner -> inner.count() > 0) + " " + (frames.count() > 0)));
        Set<Option> options = EnumSet.of(Option.RETAIN_CLASS_REFERENCE);
        StackWalker made = StackWalker.getInstance(options);
        options.clear();
        System.out.println("copied " + made.walk(frames -> frames.findFirst().get().getDeclaringClass().getName()));
        new Walk3().instance();
    }

    void instance() {
        System.out.println("skip " + StackWalker.getInstance().walk(frames -> frames.skip(1).findFirst().map(StackFrame::getMethodName)));
    }
}
