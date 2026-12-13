import java.util.function.Supplier;

public class InitDefault {

    interface Shown {

        Object MARK = InitDefault.shown("Shown");

        default Object mark() {
            return MARK;
        }
    }

    interface Plain {

        Object MARK = InitDefault.shown("Plain");

        void run();
    }

    interface Above {

        Object MARK = InitDefault.shown("Above");

        default Object above() {
            return MARK;
        }
    }

    interface Sub extends Above, Shown {

        Object MARK = InitDefault.shown("Sub");
    }

    interface Later extends Plain {

        Object MARK = InitDefault.shown("Later");

        default Object later() {
            return MARK;
        }
    }

    static class Base implements Later {

        static final Object MARK = InitDefault.shown("Base");

        public void run() {
        }
    }

    static class Impl extends Base implements Sub, Plain {

        static final Object MARK = InitDefault.shown("Impl");
    }

    interface Quiet {

        Supplier<String> NAMED = () -> "quiet";

        default Supplier<String> named() {
            return NAMED;
        }
    }

    static final class Held implements Quiet {

        static final Held INSTANCE = new Held();
    }

    static Object shown(String name) {
        System.out.println("init " + name);
        return name;
    }

    public static void main(String[] args) {
        Impl impl = new Impl();
        System.out.println("made");
        System.out.println(impl.mark() + " " + impl.above() + " " + impl.later());
        System.out.println(Held.INSTANCE.named() == Quiet.NAMED);
        System.out.println(Sub.MARK + " " + Plain.MARK);
    }
}
