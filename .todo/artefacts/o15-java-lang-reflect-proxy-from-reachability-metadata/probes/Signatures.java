// The words refusing a list whose methods of one signature return incompatible types, where
// the signature has parameters, and which refusal comes first.
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;

public class Signatures {

    interface One {
        int m(int a, String b, long[] c, List<String> d, Map.Entry<String, Integer>[] e);

        String n();
    }

    interface Two {
        String m(int a, String b, long[] c, List<String> d, Map.Entry<String, Integer>[] e);

        int n();
    }

    interface Varied {
        int v(String... all);
    }

    interface Fixed {
        long v(String[] all);
    }

    interface OneM {
        int m(int a, String b, long[] c, List<String> d, Map.Entry<String, Integer>[] e);
    }

    interface TwoM {
        String m(int a, String b, long[] c, List<String> d, Map.Entry<String, Integer>[] e);
    }

    interface RunM {
        Runnable r();
    }

    interface ComparableM {
        Comparable<String> r();
    }

    interface StringsM {
        String[] r();
    }

    interface IntegersM {
        Integer[] r();
    }

    interface IntsM {
        int[] r();
    }

    interface ObjectsM {
        Object[] r();
    }

    interface Voided {
        Void r();
    }

    sealed interface Shut permits Under {
    }

    non-sealed interface Under extends Shut {
    }

    static void refused(Class<?>... interfaces) {
        InvocationHandler handler = (proxy, method, arguments) -> null;
        try {
            Proxy.newProxyInstance(Signatures.class.getClassLoader(), interfaces, handler);
            System.out.println("accepted");
        }
        catch (RuntimeException ex) {
            System.out.println(ex);
        }
    }

    public static void main(String[] args) {
        refused(One.class, Two.class);
        refused(Two.class, One.class);
        refused(Varied.class, Fixed.class);
        // which refusal is first
        refused(One.class, Two.class, Shut.class);
        refused(Shut.class, One.class, Two.class);
        refused(One.class, Two.class, String.class);
        refused(One.class, Two.class, One.class);
        refused(Shut.class, Shut.class);
        refused(Shut.class, String.class);
        refused(String.class, Shut.class);
        refused(One.class, One.class, String.class);
        refused(One.class, String.class, One.class);
        refused();
        refused(OneM.class, TwoM.class);
        refused(TwoM.class, OneM.class);
        // the types the refusal lists: interfaces and arrays
        refused(RunM.class, ComparableM.class);
        refused(StringsM.class, IntegersM.class);
        refused(StringsM.class, IntsM.class);
        refused(StringsM.class, ObjectsM.class);
        refused(RunM.class, StringsM.class, Voided.class);
    }
}
