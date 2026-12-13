public class Alias {
    static class Base {
        static { if (true) throw new IllegalStateException("no base"); }
    }

    static class Derived extends Base {
        static int count;

        static int next() { return 1; }
    }

    interface Marked {
        Object MARK = fail();

        default Object mark() { return MARK; }
    }

    static Object fail() { throw new IllegalStateException("no mark"); }

    static class Impl implements Marked { }

    static class Loud {
        static { System.out.println("init Loud"); }
    }

    static class Quiet extends Loud {
        static int count;
    }

    interface Shown {
        Object MARK = shown("Shown");

        default Object mark() { return MARK; }
    }

    static Object shown(String name) { System.out.println("init " + name); return name; }

    static class Held implements Shown {
        static int count;
    }

    public static void main(String[] args) {
        for (int i = 0; i < 2; i++) {
            try { System.out.println(Derived.next()); } catch (Throwable t) { System.out.println("derived " + i + ": " + t + " | " + t.getCause()); }
        }
        for (int i = 0; i < 2; i++) {
            try { System.out.println(new Impl()); } catch (Throwable t) { System.out.println("impl " + i + ": " + t + " | " + t.getCause()); }
        }
        System.out.println("before a field");
        Quiet.count = 2;
        System.out.println("a field above " + Quiet.count);
        Held.count = 3;
        System.out.println("a field under an interface " + Held.count);
    }
}
