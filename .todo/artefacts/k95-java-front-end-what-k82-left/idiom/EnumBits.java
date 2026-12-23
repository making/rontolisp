import java.lang.reflect.Modifier;
import java.util.function.*;

/** The modifiers a JDK gives an enum and the classes of its constants' bodies, by where the enum is written. */
public class EnumBits {
    enum Declared { A { int f() { return 1; } }; abstract int f(); }
    public enum Inherited implements IntSupplier { A { public int getAsInt() { return 1; } } }
    private enum Mixed implements IntSupplier { A { public int getAsInt() { return 1; } }, B; public int getAsInt() { return 2; } }
    protected enum Bodied { A { } }
    enum Plain { A }
    interface Holder { enum Inside implements IntSupplier { A { public int getAsInt() { return 1; } } } }
    static class Usual { }
    static void show(Class<?> c) {
        System.out.println(c.getName() + " " + Integer.toHexString(c.getModifiers()) + " [" + Modifier.toString(c.getModifiers()) + "] " + c.toGenericString() + " " + c.isEnum() + c.isAnonymousClass() + c.isMemberClass());
    }
    public static void main(String[] args) {
        enum Local implements IntSupplier { A { public int getAsInt() { return 1; } } }
        enum LocalPlain { A }
        Object usual = new Usual() { };
        for (Class<?> c : new Class<?>[] { Declared.class, Inherited.class, Mixed.class, Bodied.class, Plain.class, Holder.Inside.class, Local.class, LocalPlain.class, Top.class, TopPlain.class }) show(c);
        for (Object o : new Object[] { Declared.A, Inherited.A, Mixed.A, Mixed.B, Bodied.A, Plain.A, Holder.Inside.A, Local.A, Top.A, TopPlain.A, usual }) show(o.getClass());
    }
}
enum Top implements IntSupplier { A { public int getAsInt() { return 1; } } }
enum TopPlain { A }
