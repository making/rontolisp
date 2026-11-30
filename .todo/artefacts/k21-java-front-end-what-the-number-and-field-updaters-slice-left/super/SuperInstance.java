// The instance Outer.super names when the class it stands in is under Outer too: the
// instance around, not this one (JLS 15.11.2, 15.12.1).
public class SuperInstance {
    static class Z {
        String tag;

        String m() {
            return "z " + tag;
        }
    }

    static class A extends Z {
        A(String tag) {
            this.tag = tag;
        }

        String m() {
            return "a " + tag;
        }

        class In extends A {
            In() {
                super("inner");
            }

            String f() {
                return A.super.m() + " / " + A.super.tag + " / " + super.m() + " / " + A.this.m();
            }
        }
    }

    public static void main(String[] args) {
        A outer = new A("outer");
        System.out.println(outer.new In().f());
    }
}
