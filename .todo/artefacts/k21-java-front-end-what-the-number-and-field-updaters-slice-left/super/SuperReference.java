import java.util.function.*;

// A method reference through a qualified super (JLS 15.13): Outer.super::m from an inner
// class, I.super::m of a default method, the class itself as the qualifier, with type
// arguments, of an overload chosen by the function's parameters.
public class SuperReference {
    interface Greeter {
        default String greet(String who) {
            return "hello " + who;
        }
    }

    interface Other {
        default String greet(String who) {
            return "hi " + who;
        }
    }

    static class Base {
        String name() {
            return "base";
        }

        String twice(int n) {
            return "base int " + n;
        }

        String twice(String s) {
            return "base string " + s;
        }

        <T> T same(T t) {
            return t;
        }
    }

    static class Outer extends Base implements Greeter, Other {
        String name() {
            return "outer";
        }

        public String greet(String who) {
            return "outer " + who;
        }

        String twice(int n) {
            return "outer int " + n;
        }

        Supplier<String> self() {
            return Outer.super::name;
        }

        Function<String, String> greeter() {
            return Greeter.super::greet;
        }

        Function<String, String> other() {
            return Other.super::greet;
        }

        class Inner {
            String name() {
                return "inner";
            }

            Supplier<String> outer() {
                return Outer.super::name;
            }

            IntFunction<String> ints() {
                return Outer.super::twice;
            }

            Function<String, String> strings() {
                return Outer.super::twice;
            }

            Function<String, String> typed() {
                return Outer.super::<String>same;
            }
        }
    }

    public static void main(String[] args) {
        Outer o = new Outer();
        Outer.Inner i = o.new Inner();
        System.out.println(o.self().get() + " " + o.greeter().apply("a") + " " + o.other().apply("b"));
        System.out.println(i.outer().get() + " " + i.ints().apply(3) + " " + i.strings().apply("s") + " " + i.typed().apply("t"));
    }
}
