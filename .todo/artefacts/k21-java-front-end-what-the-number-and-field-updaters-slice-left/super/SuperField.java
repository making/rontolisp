// A field through a qualified super, Outer.super.x (JLS 15.11.2): read, assigned,
// compounded, incremented, static, hidden twice, from a lambda, an anonymous and a local
// class, the class itself as the qualifier; super.getClass().
public class SuperField {
    static class Base {
        int x = 1;
        static int s = 10;
        String name = "base";
        int[] cells = {5, 6};
    }

    static class Middle extends Base {
        int x = 2;
        String name = "middle";
    }

    static class Outer extends Middle {
        int x = 3;
        String name = "outer";

        class Inner {
            int x = 4;

            String show() {
                return x + " " + Outer.this.x + " " + Outer.super.x + " " + Outer.super.name + " " + Outer.super.s;
            }

            void change() {
                Outer.super.x = 20;
                Outer.super.x += 5;
                Outer.super.x++;
                ++Outer.super.x;
                Outer.super.s *= 2;
                Outer.super.cells[1] = 60;
                Outer.super.name += "!";
            }

            Runnable later() {
                return () -> System.out.println("lambda " + Outer.super.x);
            }

            Object anonymous() {
                return new Object() {
                    public String toString() {
                        return "anonymous " + Outer.super.x + " " + Outer.super.name;
                    }
                };
            }
        }

        String self() {
            return Outer.super.x + " " + super.x + " " + ((Middle) this).x + " " + ((Base) this).x;
        }

        String local() {
            class Local {
                String get() {
                    return "local " + Outer.super.x;
                }
            }
            return new Local().get();
        }
    }

    public static void main(String[] args) {
        Outer o = new Outer();
        Outer.Inner i = o.new Inner();
        System.out.println(i.show());
        i.change();
        System.out.println(i.show() + " " + ((Base) o).x + " " + ((Middle) o).x + " " + o.x + " " + o.cells[1] + " " + Base.s);
        i.later().run();
        System.out.println(i.anonymous());
        System.out.println(o.self());
        System.out.println(o.local());

    }
}
