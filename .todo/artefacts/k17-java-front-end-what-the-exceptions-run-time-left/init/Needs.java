// A class whose initialization needs a class whose initialization fails.
class Table {
    static final int[] CELLS = new int[2];

    static {
        System.out.println("filling");
        CELLS[2] = 1;
    }
}

class User {
    static int n = Table.CELLS.length + 1;

    static {
        System.out.println("user");
    }
}

public class Needs {
    public static void main(String[] args) {
        for (int i = 0; i < 2; i++) {
            try {
                System.out.println(User.n);
            } catch (Throwable t) {
                System.out.println(i + ": " + t + " | " + t.getCause());
            }
        }
        try {
            System.out.println(Table.CELLS.length);
        } catch (Throwable t) {
            System.out.println("table: " + t + " | " + t.getCause());
        }
    }
}
