// A run-time error out of a lazy class's static initialization, caught three times.
class Table {
    static final int[] CELLS = new int[2];

    static {
        System.out.println("filling");
        CELLS[2] = 1;
    }
}

public class Plain {
    static void show(int i, Throwable t) {
        System.out.println(i + ": " + t + " | cause " + t.getCause()
                + (t.getCause() != null ? " | " + t.getCause().getCause() : ""));
        if (t instanceof ExceptionInInitializerError e) {
            System.out.println("  getException " + e.getException() + " | message " + e.getMessage());
        }
    }

    public static void main(String[] args) {
        for (int i = 0; i < 3; i++) {
            try {
                System.out.println(Table.CELLS.length);
            } catch (Throwable t) {
                show(i, t);
            }
        }
        try {
            Table.CELLS[0] = 4;
        } catch (Throwable t) {
            show(3, t);
        }
    }
}
