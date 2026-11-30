package q;

import java.util.concurrent.atomic.*;
import java.util.function.Supplier;
import p.Holder;

// The classes around a class under Holder in another package, a class nested in such a
// class, a lambda and an anonymous class in it; the fields of a class of no access
// modifier; the instance an updater of a protected field is asked about.
public class Deep {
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

        static class StaticNested {
            static String make() {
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

        static String lambda() {
            Supplier<Object> made = () -> AtomicIntegerFieldUpdater.newUpdater(Holder.class, "prot");
            return tried(made);
        }

        static void instances() {
            AtomicIntegerFieldUpdater<Holder> u = AtomicIntegerFieldUpdater.newUpdater(Holder.class, "prot");
            System.out.println("null " + tried(() -> u.get(null)));
            System.out.println("cas plain " + tried(() -> u.compareAndSet(new Holder(), 0, 1)));
            System.out.println("own sub " + tried(() -> u.incrementAndGet(new Below())));
            Object raw = "text";
            @SuppressWarnings({"unchecked", "rawtypes"})
            AtomicIntegerFieldUpdater<Object> r = (AtomicIntegerFieldUpdater) u;
            System.out.println("string " + tried(() -> r.get(raw)));
            AtomicReferenceFieldUpdater<Holder, String> s = AtomicReferenceFieldUpdater.newUpdater(Holder.class, String.class, "protS");
            System.out.println("ref plain " + tried(() -> s.getAndSet(new Holder(), "x")));
            @SuppressWarnings({"unchecked", "rawtypes"})
            AtomicReferenceFieldUpdater<Holder, Object> sr = (AtomicReferenceFieldUpdater) s;
            System.out.println("ref plain wrong value " + tried(() -> sr.getAndSet(new Holder(), 1)));
            System.out.println("ref own wrong value " + tried(() -> sr.getAndSet(new Sub(), 1)));
            AtomicLongFieldUpdater<Holder> l = AtomicLongFieldUpdater.newUpdater(Holder.class, "protLong");
            System.out.println("long plain " + tried(() -> l.get(new Holder())));
        }
    }

    static class Below extends Sub {
    }

    public static void main(String[] args) {
        System.out.println("nested " + new Sub().new Nested().make());
        System.out.println("static nested " + Sub.StaticNested.make());
        System.out.println("anonymous " + Sub.anonymous());
        System.out.println("lambda " + Sub.lambda());
        Sub.instances();
        @SuppressWarnings("unchecked")
        Class<Object> hidden = (Class<Object>) p.Open.hidden2();
        System.out.println("hidden pack " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(hidden, "hpack")));
        System.out.println("hidden prot " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(hidden, "hprot")));
        System.out.println("hidden pub " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(hidden, "hpub")));
        System.out.println("hidden priv " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(hidden, "hpriv")));
        System.out.println("hidden none " + tried(() -> AtomicIntegerFieldUpdater.newUpdater(hidden, "none")));
    }
}
