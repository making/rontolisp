import java.util.concurrent.atomic.*;
import java.util.function.Supplier;

// Which field a class may make an updater of, and what is thrown where it may not: a
// private field of another top-level class of the file, of a class nested in the caller,
// of the class the caller is nested in, of a sibling; the order beside the checks of the
// field's type, volatile and static.
class Far {
    private volatile int pv;
    private int pn;
    private volatile long plv;
    private volatile String ps;
    private static volatile int psv;
    private volatile Object po;
    volatile int open;
    private volatile int[] parr;
}

class Near {
    static String tried(Supplier<Object> s) {
        try { return String.valueOf(s.get() != null); } catch (RuntimeException e) {
            return e.getClass().getName() + ": " + e.getMessage() + (e.getCause() == null ? "" : " / cause " + e.getCause().getClass().getName() + ": " + e.getCause().getMessage());
        }
    }

    static class Inner {
        private volatile int iv;
        private volatile String is;
    }

    private volatile int mine;

    static void run() {
        System.out.println("pv " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(Far.class, "pv")));
        System.out.println("pn " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(Far.class, "pn")));
        System.out.println("pn long " + tried(() -> AtomicLongFieldUpdater.newUpdater(Far.class, "pn")));
        System.out.println("plv int " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(Far.class, "plv")));
        System.out.println("plv " + tried(() -> AtomicLongFieldUpdater.newUpdater(Far.class, "plv")));
        System.out.println("ps " + tried(() -> AtomicReferenceFieldUpdater.newUpdater(Far.class, String.class, "ps")));
        System.out.println("ps Object " + tried(() -> AtomicReferenceFieldUpdater.newUpdater(Far.class, Object.class, "ps")));
        System.out.println("ps int " + tried(() -> AtomicReferenceFieldUpdater.newUpdater(Far.class, int.class, "ps")));
        System.out.println("psv " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(Far.class, "psv")));
        System.out.println("po " + tried(() -> AtomicReferenceFieldUpdater.newUpdater(Far.class, Object.class, "po")));
        System.out.println("parr " + tried(() -> AtomicReferenceFieldUpdater.newUpdater(Far.class, int[].class, "parr")));
        System.out.println("none " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(Far.class, "none")));
        System.out.println("open " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(Far.class, "open")));
        System.out.println("inner " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(Inner.class, "iv")));
        System.out.println("inner s " + tried(() -> AtomicReferenceFieldUpdater.newUpdater(Inner.class, String.class, "is")));
        System.out.println("mine " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(Near.class, "mine")));
        InnerCaller.fromInside();
        Sibling.fromSibling();
    }

    static class Sibling {
        static void fromSibling() {
            System.out.println("sibling inner " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(Inner.class, "iv")));
            System.out.println("sibling outer " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(Near.class, "mine")));
        }
    }
}

public class Access {
    public static void main(String[] args) {
        Near.run();
        System.out.println("main far " + Near.tried(() -> AtomicIntegerFieldUpdater.newUpdater(Far.class, "pv")));
    }
}

class InnerCaller {
    static void fromInside() {
    }
}
