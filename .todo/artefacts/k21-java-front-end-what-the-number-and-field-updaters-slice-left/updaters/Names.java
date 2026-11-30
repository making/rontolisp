import java.util.concurrent.atomic.*;
import static java.util.concurrent.atomic.AtomicIntegerFieldUpdater.newUpdater;

// newUpdater behind a static import, of a name that is no constant, and of a class that
// is no literal: through a method of the program's own, a variable, getClass().
public class Names {
    static class H {
        volatile int count;
        volatile long total;
        volatile String label = "a";
        volatile int other;
        int plain;
    }

    static class G extends H {
        volatile int count;
    }

    static <T> AtomicIntegerFieldUpdater<T> ints(Class<T> type, String name) {
        return AtomicIntegerFieldUpdater.newUpdater(type, name);
    }

    static <T> AtomicLongFieldUpdater<T> longs(Class<T> type, String name) {
        return AtomicLongFieldUpdater.newUpdater(type, name);
    }

    static <T, V> AtomicReferenceFieldUpdater<T, V> refs(Class<T> type, Class<V> value, String name) {
        return AtomicReferenceFieldUpdater.newUpdater(type, value, name);
    }

    static String tried(java.util.function.Supplier<Object> s) {
        try { return String.valueOf(s.get()); } catch (RuntimeException e) {
            return e.getClass().getName() + ": " + e.getMessage();
        }
    }

    public static void main(String[] args) {
        H h = new H();
        AtomicIntegerFieldUpdater<H> a = newUpdater(H.class, "count");
        System.out.println(a.incrementAndGet(h) + " " + h.count);
        String[] names = {"count", "other"};
        for (String name : names) {
            AtomicIntegerFieldUpdater<H> u = ints(H.class, name);
            System.out.println(name + " " + u.addAndGet(h, 10) + " " + h.count + " " + h.other);
        }
        System.out.println(longs(H.class, "total").addAndGet(h, 5) + " " + h.total);
        System.out.println(refs(H.class, String.class, "label").getAndSet(h, "b") + " " + h.label);
        Class<H> type = H.class;
        System.out.println(AtomicIntegerFieldUpdater.newUpdater(type, "count").get(h));
        Class<? extends H> runtime = new G().getClass();
        AtomicIntegerFieldUpdater<? extends H> g = AtomicIntegerFieldUpdater.newUpdater(runtime, "count");
        System.out.println(g.getClass().getName());
        System.out.println(tried(() -> ints(H.class, "missing")));
        System.out.println(tried(() -> ints(H.class, "total")));
        System.out.println(tried(() -> ints(H.class, "plain")));
        System.out.println(tried(() -> ints(H.class, "label")));
        System.out.println(tried(() -> longs(H.class, "count")));
        System.out.println(tried(() -> refs(H.class, Integer.class, "label")));
        System.out.println(tried(() -> refs(H.class, Object.class, "label")));
        System.out.println(tried(() -> ints(H.class, null)));
        System.out.println(tried(() -> ints(null, "count")));
        System.out.println(tried(() -> refs(H.class, null, "label")));
        System.out.println(tried(() -> AtomicIntegerFieldUpdater.newUpdater(H.class, null)));
        System.out.println(tried(() -> AtomicIntegerFieldUpdater.newUpdater(null, "count")));
        System.out.println(tried(() -> AtomicReferenceFieldUpdater.newUpdater(H.class, null, "label")));
        System.out.println(tried(() -> AtomicReferenceFieldUpdater.newUpdater(null, String.class, "label")));
    }
}
