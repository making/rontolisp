// What String.intern() answers for the text of a literal, by where the literal's code ran:
// a class initialized where the image is built (native-image --initialize-at-build-time)
// whose literal only that initialization uses, one that keeps its literal in a field, a
// method no run calls, and a method main calls first and whose literal it prints. On a
// JDK each class is initialized where main first touches it.
public class PoolNi {

    static final class AtBuild {

        static final int HASH;

        static {
            String s = "pool-literal-of-an-initializer";
            HASH = s.hashCode();
        }

    }

    static final class Kept {

        static final Object KEPT;

        static {
            KEPT = new Object[] { "pool-literal-kept-by-an-initializer" };
        }

    }

    static String never(int n) {
        return "pool-literal-never-run" + n;
    }

    static String first() {
        return "pool-literal-run-first";
    }

    public static void main(String[] args) {
        System.out.println("initialized: " + (AtBuild.HASH != 0) + " " + ((Object[]) Kept.KEPT).length);
        String literal = first();
        System.out.println("ran: " + literal);
        String a = new StringBuilder("pool-literal-of-").append("an-initializer").toString();
        System.out.println("initializer's literal pooled: " + (a.intern() != a));
        String k = new StringBuilder("pool-literal-kept-").append("by-an-initializer").toString();
        System.out.println("kept literal pooled: " + (k.intern() != k) + " " + (k.intern() == ((Object[]) Kept.KEPT)[0]));
        String b = new StringBuilder("pool-literal-").append("never-run").toString();
        System.out.println("never-run literal pooled: " + (b.intern() != b));
        String c = new StringBuilder("pool-literal-").append("run-first").toString();
        System.out.println("run literal pooled: " + (c.intern() != c) + " " + (c.intern() == literal));
        if (args.length > 5) {
            System.out.println(never(args.length));
        }
    }

}
