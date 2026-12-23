import java.lang.reflect.Modifier;

/** The modifiers a JDK gives the local kinds, and which classes it calls sealed. */
public class LocalBits {
    enum Bodied { A { } }
    enum Plain { A }
    sealed interface Shape permits Dot { }
    record Dot() implements Shape { }
    static Object made() {
        record InStatic() { }
        return new InStatic();
    }
    public static void main(String[] args) {
        record R(int x) { }
        enum E { A }
        interface I { }
        abstract class C { }
        final class F { }
        Runnable run = new Runnable() { public void run() { record Deep() { } System.out.println(Integer.toHexString(new Deep().getClass().getModifiers())); } };
        run.run();
        for (Class<?> c : new Class<?>[] { R.class, E.class, I.class, C.class, F.class, made().getClass() }) System.out.println(c.getName() + " " + Integer.toHexString(c.getModifiers()) + " [" + Modifier.toString(c.getModifiers()) + "] " + c.toGenericString());
        System.out.println(Bodied.class.isSealed() + " " + Plain.class.isSealed() + " " + Shape.class.isSealed() + " " + Bodied.A.getClass().isSealed());
        System.out.println(Shape.class.toGenericString() + " " + Dot.class.toGenericString());
    }
}
