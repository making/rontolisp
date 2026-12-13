import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;

public class InitDefault2 {

    static final class Early implements Named {

        static final String SEEN = new Early().name();
    }

    interface Named {

        String NAME = "na".concat("me");

        default String name() {
            return NAME;
        }
    }

    interface Fn {

        Object MARK = InitDefault2.shown("Fn");

        void run();

        default Object mark() {
            return MARK;
        }
    }

    interface Ref {

        Object MARK = InitDefault2.shown("Ref");

        void run();

        default Object mark() {
            return MARK;
        }
    }

    interface Anon {

        Object MARK = InitDefault2.shown("Anon");

        default Object mark() {
            return MARK;
        }
    }

    interface OfEnum {

        Object MARK = InitDefault2.shown("OfEnum");

        default Object mark() {
            return MARK;
        }
    }

    enum Kind implements OfEnum {

        ONE

    }

    interface OfRecord {

        Object MARK = InitDefault2.shown("OfRecord");

        default Object mark() {
            return MARK;
        }
    }

    record Point(int x) implements OfRecord {
    }

    interface Proxied {

        Object MARK = InitDefault2.shown("Proxied");

        String call();

        default Object mark() {
            return MARK;
        }
    }

    interface Counted {

        Object MARK = InitDefault2.shown("Counted");

        default Object mark() {
            return MARK;
        }
    }

    static class Counter implements Counted {

        static int count;

        static int next() {
            return 7;
        }
    }

    static class Stepper implements Counted {

        static int next() {
            return 8;
        }
    }

    static void nothing() {
    }

    static Object shown(String name) {
        System.out.println("init " + name);
        return name;
    }

    public static void main(String[] args) {
        System.out.println(Early.SEEN);
        Fn fn = () -> { };
        System.out.println("lambda made");
        System.out.println(fn.mark());
        Ref ref = InitDefault2::nothing;
        System.out.println("reference made");
        System.out.println(ref.mark());
        Anon anon = new Anon() { };
        System.out.println("anonymous made");
        System.out.println(anon.mark());
        Kind kind = Kind.ONE;
        System.out.println("enum read");
        System.out.println(kind.mark());
        Point point = new Point(1);
        System.out.println("record made");
        System.out.println(point.mark());
        InvocationHandler handler = (proxy, method, arguments) -> method.isDefault()
                ? InvocationHandler.invokeDefault(proxy, method, arguments) : "called";
        Proxied proxied = (Proxied) Proxy.newProxyInstance(InitDefault2.class.getClassLoader(),
                new Class<?>[] { Proxied.class }, handler);
        System.out.println("proxy made");
        System.out.println(proxied.call() + " " + proxied.mark());
        System.out.println(Stepper.next());
        System.out.println("static called");
        Counter.count = 3;
        System.out.println("static written " + Counter.count);
    }
}
