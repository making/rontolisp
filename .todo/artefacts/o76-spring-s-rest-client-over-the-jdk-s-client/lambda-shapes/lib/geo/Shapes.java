package geo;

import java.util.function.Supplier;

import org.marks.Gone;

// The three shapes of a lambda or a method reference whose making loads a class nobody has
// and which the lowering's rule for a function's own types does not see.
public final class Shapes {

    static Gone made() {
        return null;
    }

    static <T> boolean pass(Supplier<T> given) {
        return given != null;
    }

    public static String shape(int asked) {
        if (asked == 1) {
            // a method reference whose own method returns the class, the function an Object
            Supplier<Object> maker = Shapes::made;
            return "made " + (maker != null);
        }
        if (asked == 2) {
            // a captured variable of the class
            Gone held = null;
            Supplier<Object> holder = () -> held;
            return "made " + (holder != null);
        }
        if (asked == 3) {
            // a type argument inferred as the class
            return "made " + pass(() -> (Gone) null);
        }
        return "none";
    }
}
