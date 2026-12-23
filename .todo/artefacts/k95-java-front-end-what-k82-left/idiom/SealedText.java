import java.util.Arrays;

/** Where a JDK writes sealed and non-sealed in Class.toGenericString. */
public class SealedText {
    sealed interface S permits A, B, C, D, E { }
    static non-sealed class A implements S { }
    non-sealed interface B extends S { }
    static final class C implements S { }
    enum D implements S { X, Y }
    enum E implements S { X { } }
    static class Under extends A { }
    interface UnderB extends B { }
    static abstract sealed class T permits U, V, W { }
    static non-sealed abstract class U extends T { }
    static sealed class V extends T permits V2 { }
    static final class V2 extends V { }
    static non-sealed class W extends T implements B { }
    static class Usual<Q extends Number & Comparable<Q>> { }
    public static void main(String[] args) {
        for (Class<?> c : new Class<?>[] { S.class, A.class, B.class, C.class, D.class, E.class, Under.class, UnderB.class, T.class, U.class, V.class, V2.class, W.class, Usual.class, S[].class, int.class, Object.class, Runnable.class, E.X.getClass(), D.X.getClass(), new A() { }.getClass() })
            System.out.println(c.toGenericString() + " " + c.isSealed());
    }
}
