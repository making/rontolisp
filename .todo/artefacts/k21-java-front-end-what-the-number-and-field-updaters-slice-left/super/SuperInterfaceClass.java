// I.super.getClass() and the other members of Object through an interface's super:
// what they answer.
public class SuperInterfaceClass {
    interface I {
    }

    static class O implements I {
        public String toString() {
            return "own";
        }

        String f() {
            return I.super.getClass().getName() + " " + (I.super.getClass() == getClass()) + " " + I.super.toString().startsWith("SuperInterfaceClass$O@")
                + " " + (I.super.hashCode() == System.identityHashCode(this)) + " " + I.super.equals(this);
        }
    }

    public static void main(String[] args) {
        System.out.println(new O().f());
    }
}
