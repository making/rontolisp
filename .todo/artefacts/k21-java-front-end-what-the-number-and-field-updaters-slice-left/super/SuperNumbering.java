import java.util.function.Supplier;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

// The name of the method a compiler makes of a lambda after a method reference through a
// qualified super, as a logger's record tells it: such a reference counts as a lambda.
public class SuperNumbering {
    static final Logger LOG = Logger.getLogger("numbering");

    interface Greeter {
        default String greet() {
            return "hello";
        }
    }

    static class Base {
        String name() {
            return "base";
        }
    }

    static class Outer extends Base implements Greeter {
        void f() {
            Supplier<String> first = Greeter.super::greet;
            Supplier<String> second = Outer.super::name;
            Runnable logged = () -> LOG.info(first.get() + " " + second.get());
            logged.run();
        }

        class Inner {
            void g() {
                Supplier<String> above = Outer.super::name;
                Runnable logged = () -> LOG.info(above.get());
                logged.run();
            }
        }
    }

    public static void main(String[] args) {
        LOG.setUseParentHandlers(false);
        LOG.addHandler(new Handler() {
            public void publish(LogRecord record) {
                System.out.println(record.getSourceClassName() + " " + record.getSourceMethodName() + " " + record.getMessage());
            }

            public void flush() {
            }

            public void close() {
            }
        });
        Outer outer = new Outer();
        outer.f();
        outer.new Inner().g();
    }
}
