// Which of several signatures whose methods return incompatible types the refusal names:
// neither the first declared nor the first by name.
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;

public class Which {
    interface A1 { int a(); int b(); }
    interface A2 { String a(); String b(); }
    interface B1 { int b(); int a(); }
    interface B2 { String b(); String a(); }
    interface C1 { int x(); int y(); int z(); }
    interface C2 { String x(); String y(); String z(); }
    interface D1 { int z(); int y(); int x(); }
    interface D2 { String z(); String y(); String x(); }
    interface E1 { int m(int a); int m(String a); int m(); }
    interface E2 { String m(int a); String m(String a); String m(); }
    interface F1 { int alpha(); int beta(); int gamma(); int delta(); }
    interface F2 { String alpha(); String beta(); String gamma(); String delta(); }

    static void refused(Class<?>... interfaces) {
        InvocationHandler handler = (proxy, method, arguments) -> null;
        try {
            Proxy.newProxyInstance(Which.class.getClassLoader(), interfaces, handler);
            System.out.println("accepted");
        }
        catch (RuntimeException ex) {
            System.out.println(ex.getMessage());
        }
    }

    public static void main(String[] args) {
        refused(A1.class, A2.class);
        refused(A2.class, A1.class);
        refused(B1.class, B2.class);
        refused(B2.class, B1.class);
        refused(C1.class, C2.class);
        refused(D1.class, D2.class);
        refused(E1.class, E2.class);
        refused(F1.class, F2.class);
    }
}
