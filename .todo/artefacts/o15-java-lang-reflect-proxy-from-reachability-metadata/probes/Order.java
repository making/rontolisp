// Which Method a proxy hands its handler where an interface has a method by more than one
// path, what a list whose methods' return types differ is refused with, and what the
// answer of a method of two return types is cast to.
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;

public class Order {

    interface A1 {
        String m();
    }

    interface A2 {
        String m();
    }

    interface C12 extends A1, A2 {
    }

    interface C21 extends A2, A1 {
    }

    interface B1 extends A1 {
        String b1();
    }

    interface B2 {
        String m();
    }

    // A1.m through B1, B2.m directly below
    interface Deep extends B1, B2 {
    }

    interface Shallow extends B2, B1 {
    }

    interface P {
        Object v();
    }

    interface Q extends P {
        String v();
    }

    interface X {
        default String d() {
            return "X";
        }
    }

    interface Y extends X {
        default String d() {
            return "Y";
        }
    }

    interface IntM {
        int m();
    }

    interface LongM {
        long m();
    }

    interface StringM {
        String m();
    }

    interface IntegerM {
        Integer m();
    }

    interface ObjectM {
        Object m();
    }

    interface VoidM {
        void m();
    }

    interface CollM {
        Collection<String> c();
    }

    interface ListM {
        List<String> c();
    }

    interface Generic<T extends Comparable<T>> {
        <U> U pick(U one, T other);

        T least(List<? extends T> all);
    }

    static final List<String> seen = new ArrayList<>();

    static Object made(Object answer, Class<?>... interfaces) {
        InvocationHandler handler = (proxy, method, arguments) -> {
            seen.add(method.getDeclaringClass().getSimpleName() + "." + method.getName() + ":"
                    + method.getReturnType().getSimpleName());
            return answer;
        };
        return Proxy.newProxyInstance(Order.class.getClassLoader(), interfaces, handler);
    }

    static void show(String label) {
        System.out.println(label + " " + seen);
        seen.clear();
    }

    static void refused(Class<?>... interfaces) {
        try {
            made("x", interfaces);
            System.out.println("accepted");
        }
        catch (RuntimeException ex) {
            System.out.println(ex);
        }
    }

    public static void main(String[] args) {
        ((A1) made("x", C12.class)).m();
        ((A2) made("x", C12.class)).m();
        ((C12) made("x", C12.class)).m();
        show("C12");
        ((A1) made("x", C21.class)).m();
        ((A2) made("x", C21.class)).m();
        ((C21) made("x", C21.class)).m();
        show("C21");
        ((A1) made("x", Deep.class)).m();
        ((B2) made("x", Deep.class)).m();
        ((Deep) made("x", Deep.class)).m();
        show("Deep");
        ((A1) made("x", Shallow.class)).m();
        ((B2) made("x", Shallow.class)).m();
        ((Shallow) made("x", Shallow.class)).m();
        show("Shallow");
        ((P) made("x", Q.class)).v();
        ((Q) made("x", Q.class)).v();
        show("Q");
        ((P) made("x", P.class, Q.class)).v();
        ((Q) made("x", P.class, Q.class)).v();
        show("P,Q");
        ((P) made("x", Q.class, P.class)).v();
        ((Q) made("x", Q.class, P.class)).v();
        show("Q,P");
        ((X) made("x", Y.class)).d();
        ((Y) made("x", Y.class)).d();
        show("Y");
        // an answer that is no String, through each reference
        for (Class<?>[] list : new Class<?>[][] { { Q.class }, { P.class, Q.class }, { Q.class, P.class } }) {
            try {
                System.out.print(((P) made(1, list)).v() + " ");
            }
            catch (RuntimeException ex) {
                System.out.print(ex.getClass().getSimpleName() + " ");
            }
            try {
                System.out.print(((Q) made(1, list)).v() + " ");
            }
            catch (RuntimeException ex) {
                System.out.print(ex.getClass().getSimpleName() + " ");
            }
        }
        System.out.println();
        seen.clear();
        // a Collection method and a List method of one signature
        for (Class<?>[] list : new Class<?>[][] { { CollM.class, ListM.class }, { ListM.class, CollM.class } }) {
            Object proxy = made(new HashSet<String>(), list);
            try {
                System.out.print(((CollM) proxy).c() + " ");
            }
            catch (RuntimeException ex) {
                System.out.print(ex.getClass().getSimpleName() + " ");
            }
            try {
                System.out.print(((ListM) proxy).c() + " ");
            }
            catch (RuntimeException ex) {
                System.out.print(ex.getClass().getSimpleName() + " ");
            }
            show("");
        }
        refused(IntM.class, StringM.class);
        refused(StringM.class, IntM.class);
        refused(IntM.class, LongM.class);
        refused(LongM.class, IntM.class);
        refused(StringM.class, IntegerM.class);
        refused(IntegerM.class, StringM.class);
        refused(StringM.class, IntegerM.class, ObjectM.class);
        refused(ObjectM.class, StringM.class, IntegerM.class);
        refused(ObjectM.class, StringM.class);
        refused(VoidM.class, ObjectM.class);
        refused(ObjectM.class, VoidM.class);
        refused(VoidM.class, IntM.class);
        refused(IntM.class, IntegerM.class);
        refused(CollM.class, ListM.class, P.class, Q.class);
        // a generic interface and a generic method
        @SuppressWarnings("unchecked")
        Generic<String> generic = (Generic<String>) made("x", Generic.class);
        generic.pick("a", "b");
        generic.least(List.of("b", "a"));
        show("Generic");
        try {
            Integer picked = generic.pick(1, "b");
            System.out.println(picked);
        }
        catch (RuntimeException ex) {
            System.out.println(ex.getClass().getSimpleName());
        }
    }
}
