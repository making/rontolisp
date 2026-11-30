package q;

import java.util.concurrent.atomic.*;
import java.util.function.Supplier;
import p.Holder;

// A class of another package making updaters of Holder's fields: under it, and not.
public class Main {
    static String tried(Supplier<Object> s) {
        try { return String.valueOf(s.get() != null); } catch (RuntimeException e) {
            return e.getClass().getName() + ": " + e.getMessage();
        }
    }

    static class Sub extends Holder {
        static void run() {
            System.out.println("sub prot " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(Holder.class, "prot")));
            System.out.println("sub protS " + tried(() -> AtomicReferenceFieldUpdater.newUpdater(Holder.class, String.class, "protS")));
            System.out.println("sub protStatic " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(Holder.class, "protStatic")));
            System.out.println("sub protPlain " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(Holder.class, "protPlain")));
            System.out.println("sub pack " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(Holder.class, "pack")));
            System.out.println("sub pub " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(Holder.class, "pub")));
            System.out.println("sub priv " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(Holder.class, "priv")));
            System.out.println("sub own " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(Sub.class, "prot")));
            System.out.println("sub sub2 " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(p.Sub2.class, "prot")));
            AtomicIntegerFieldUpdater<Holder> u = AtomicIntegerFieldUpdater.newUpdater(Holder.class, "prot");
            Holder plain = new Holder();
            Sub mine = new Sub();
            System.out.println("sub incr own " + tried(() -> u.incrementAndGet(mine)));
            System.out.println("sub incr plain " + tried(() -> u.incrementAndGet(plain)));
            System.out.println("sub get plain " + tried(() -> u.get(plain)));
            System.out.println("sub set plain " + tried(() -> { u.set(plain, 3); return "x"; }));
            System.out.println("sub sub2 obj " + tried(() -> u.incrementAndGet(new p.Sub2())));
        }
    }

    public static void main(String[] args) {
        Sub.run();
        System.out.println("other prot " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(Holder.class, "prot")));
        System.out.println("other pack " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(Holder.class, "pack")));
        System.out.println("other pub " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(Holder.class, "pub")));
        System.out.println("other nested prot " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(Holder.Nested.class, "nprot")));
        System.out.println("other nested pub " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(Holder.Nested.class, "npub")));
        System.out.println("other hidden pub " + tried(() -> AtomicIntegerFieldUpdater.newUpdater((Class<Object>) Holder.hidden(), "hpub")));
    }
}
