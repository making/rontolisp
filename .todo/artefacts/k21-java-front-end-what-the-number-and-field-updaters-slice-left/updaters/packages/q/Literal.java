package q;

import java.util.concurrent.atomic.*;
import java.util.function.Supplier;
import p.Holder;

// The cases of Main and Deep a class literal can write, and a protected class nested in
// Holder named from a class under Holder: which updater another package's classes may
// make, and which instances an updater of a protected field takes.
public class Literal {
    static String tried(Supplier<Object> s) {
        try { return String.valueOf(s.get() != null); } catch (RuntimeException e) {
            return e.getClass().getName() + ": " + e.getMessage();
        }
    }

    static class Sub extends Holder {
        class Nested {
            String make() {
                return tried(() -> AtomicIntegerFieldUpdater.newUpdater(Holder.class, "prot"));
            }
        }

        static String anonymous() {
            return new Object() {
                public String toString() {
                    return tried(() -> AtomicIntegerFieldUpdater.newUpdater(Holder.class, "prot"));
                }
            }.toString();
        }

        static void run() {
            System.out.println("sub prot " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(Holder.class, "prot")));
            System.out.println("sub protS " + tried(() -> AtomicReferenceFieldUpdater.newUpdater(Holder.class, String.class, "protS")));
            System.out.println("sub protStatic " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(Holder.class, "protStatic")));
            System.out.println("sub protPlain " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(Holder.class, "protPlain")));
            System.out.println("sub pack " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(Holder.class, "pack")));
            System.out.println("sub pub " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(Holder.class, "pub")));
            System.out.println("sub priv " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(Holder.class, "priv")));
            System.out.println("sub own " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(Sub.class, "prot")));
            System.out.println("sub guarded pub " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(Holder.Guarded.class, "gpub")));
            System.out.println("sub guarded prot " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(Holder.Guarded.class, "gprot")));
            System.out.println("nested " + new Sub().new Nested().make());
            System.out.println("anonymous " + anonymous());
            AtomicIntegerFieldUpdater<Holder> u = AtomicIntegerFieldUpdater.newUpdater(Holder.class, "prot");
            System.out.println("incr own " + tried(() -> u.incrementAndGet(new Sub())) + " " + tried(() -> u.incrementAndGet(new Below())));
            System.out.println("incr plain " + tried(() -> u.incrementAndGet(new Holder())));
            System.out.println("get other " + tried(() -> u.get(new p.Sub2())));
            System.out.println("null " + (tried(() -> u.get(null)).startsWith("java.lang.NullPointerException")));
            @SuppressWarnings({"unchecked", "rawtypes"})
            AtomicIntegerFieldUpdater<Object> r = (AtomicIntegerFieldUpdater) u;
            System.out.println("string " + tried(() -> r.get("text")));
            AtomicReferenceFieldUpdater<Holder, String> s = AtomicReferenceFieldUpdater.newUpdater(Holder.class, String.class, "protS");
            @SuppressWarnings({"unchecked", "rawtypes"})
            AtomicReferenceFieldUpdater<Holder, Object> sr = (AtomicReferenceFieldUpdater) s;
            System.out.println("ref plain " + tried(() -> s.getAndSet(new Holder(), "x")) + " " + tried(() -> sr.getAndSet(new Holder(), 1)));
            Sub mine = new Sub();
            System.out.println("ref own " + tried(() -> s.getAndSet(mine, "x")) + " " + s.get(mine) + " " + tried(() -> sr.getAndSet(mine, 1)));
            AtomicLongFieldUpdater<Holder> l = AtomicLongFieldUpdater.newUpdater(Holder.class, "protLong");
            System.out.println("long " + tried(() -> l.get(new Holder())) + " " + l.addAndGet(mine, 7));
        }
    }

    static class Below extends Sub {
    }

    public static void main(String[] args) {
        Sub.run();
        System.out.println("other prot " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(Holder.class, "prot")));
        System.out.println("other pack " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(Holder.class, "pack")));
        System.out.println("other pub " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(Holder.class, "pub")));
        System.out.println("other nested prot " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(Holder.Nested.class, "nprot")));
        System.out.println("other nested pub " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(Holder.Nested.class, "npub")));
    }
}
