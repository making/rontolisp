// The first use of a class whose initialization fails, uncaught.
class Table {
    static final int[] CELLS = new int[2];

    static {
        System.out.println("filling");
        CELLS[2] = 1;
    }
}

public class FirstUncaught {
    public static void main(String[] args) {
        System.out.println("main");
        System.out.println(Table.CELLS.length);
    }
}
