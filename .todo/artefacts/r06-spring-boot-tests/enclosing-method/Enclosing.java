import java.util.function.Supplier;

public class Enclosing {

    static class Member {
    }

    record Held(int x) {
    }

    enum Mode {
        ON {
        }
    }

    static final Object FIELD = new Object() {
    };

    final Object made;

    Enclosing() {
        class Local {
        }
        this.made = new Local();
    }

    static Object local() {
        class Local {
        }
        return new Local();
    }

    static Object anonymous(int x) {
        return new Object() {
        };
    }

    public static void main(String[] args) {
        Supplier<String> lambda = () -> "";
        record Row(int x) {
        }
        for (Class<?> type : new Class<?>[] { Enclosing.class, Member.class, Held.class, Mode.class, int.class,
                int[].class, Member[].class, Runnable.class, String.class, lambda.getClass(), Mode.ON.getClass(),
                FIELD.getClass(), new Enclosing().made.getClass(), local().getClass(), anonymous(1).getClass(),
                Row.class }) {
            System.out.println(type.getName().replaceAll("Lambda.*", "Lambda") + " " + type.getEnclosingMethod());
        }
    }

}
