// super.getClass() is the class of the object, as getClass() is: in a class, a class
// under it, an inner class through Outer.super, a lambda.
public class SuperClass {
    static class A {
        String mine() {
            return super.getClass().getName() + " " + (super.getClass() == getClass()) + " " + super.getClass().getSimpleName();
        }
    }

    static class B extends A {
        String up() {
            return super.getClass().getName() + " " + super.mine();
        }

        class C {
            String through() {
                return B.super.getClass().getName();
            }
        }
    }

    public static void main(String[] args) {
        System.out.println(new A().mine());
        System.out.println(new B().up());
        B b = new B();
        System.out.println(b.new C().through());
        Object o = b;
        System.out.println(o.getClass() == new B().getClass());
    }
}
