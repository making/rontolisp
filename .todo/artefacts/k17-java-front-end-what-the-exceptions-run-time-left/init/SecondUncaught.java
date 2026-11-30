// The second use of a class whose initialization failed, uncaught.
class Table {
    static final int[] CELLS = new int[2];

    static {
        System.out.println("filling");
        CELLS[2] = 1;
    }
}

public class SecondUncaught {
    public static void main(String[] args) {
        try {
            System.out.println(Table.CELLS.length);
        } catch (Throwable t) {
            System.out.println("first: " + t);
        }
        System.out.println(Table.CELLS.length);
    }
}
