// Which class a simple name means inside a nested class that inherits a member type of
// its own name from a supertype, and inside a class nested in it.
public class Shadow {

    interface Value {

        class Mismatched implements Value {

            final String how;

            Mismatched(String property, String value) {
                this.how = "Value.Mismatched(" + property + ", " + value + ")";
            }

        }

        abstract class Base implements Value {
        }

    }

    static class Pool {

        static class Mismatched extends Value.Base {

            final String how;

            Mismatched(String value, int sort) {
                this.how = "Pool.Mismatched(" + value + ", " + sort + ")";
            }

            // the simple name in the class's own body
            Object filtered(String property) {
                return new Mismatched(property, "v");
            }

            static class Deeper {
                // and in a class nested in it
                Object made() {
                    return new Mismatched("d", "w");
                }
            }

        }

        // in the class around it, the member it declares
        static Object around() {
            return new Mismatched("a", 1);
        }

    }

    public static void main(String[] args) {
        Pool.Mismatched pool = new Pool.Mismatched("p", 2);
        System.out.println(pool.how);
        Object filtered = pool.filtered("q");
        System.out.println(filtered.getClass().getName() + " " + ((Value.Mismatched) filtered).how);
        Object deeper = new Pool.Mismatched.Deeper().made();
        System.out.println(deeper.getClass().getName() + " " + ((Value.Mismatched) deeper).how);
        Object around = Pool.around();
        System.out.println(around.getClass().getName() + " " + ((Pool.Mismatched) around).how);
    }

}
