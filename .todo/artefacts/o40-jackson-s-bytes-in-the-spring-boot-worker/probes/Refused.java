// The words a JDK's reflection refuses a member with, by its access, where a class of
// another package uses it: a method, a static one, a final one, a static final field, a
// volatile field, two constructors of no access modifier; a private and a protected method.
// Run: javac -d out Refused.java && java -cp out Refused
import java.lang.reflect.Constructor;

public class Refused {

    interface Call {
        Object call() throws Throwable;
    }

    static void tried(String what, Call call) {
        try {
            System.out.println(what + ": " + call.call());
        }
        catch (Throwable ex) {
            System.out.println(what + ": " + ex.getClass().getName() + ": " + ex.getMessage());
        }
    }

    public static void main(String[] args) throws Exception {
        Class<?> holder = Class.forName("refused.Holder");
        Constructor<?> open = holder.getConstructor(String.class);
        Object made = open.newInstance("x");
        tried("static method", () -> holder.getDeclaredMethod("plainStatic").invoke(null));
        tried("method", () -> holder.getDeclaredMethod("plain").invoke(made));
        tried("final method", () -> holder.getDeclaredMethod("plainFinal").invoke(made));
        tried("static final field", () -> holder.getDeclaredField("CONSTANT").get(null));
        tried("volatile field", () -> holder.getDeclaredField("shared").get(made));
        tried("constructor", () -> holder.getDeclaredConstructor().newInstance());
        tried("constructor of a parameter", () -> holder.getDeclaredConstructor(int.class).newInstance(1));
        tried("private method", () -> holder.getDeclaredMethod("own").invoke(made));
        tried("protected method", () -> holder.getDeclaredMethod("guarded").invoke(made));
    }
}
