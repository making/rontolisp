// No catch clause and no thread: a finally that ends abruptly swallows what the first use
// of a class threw, and the second use throws NoClassDefFoundError. Table can throw an
// object; Plainly cannot.
class Table {
    static int[] cells = new int[2];

    static {
        System.out.println("filling");
        if (cells == null) {
            throw new IllegalStateException("no cells");
        }
        cells[2] = 1;
    }
}

class Plainly {
    static int[] cells = new int[2];

    static {
        System.out.println("plainly");
        cells[3] = 1;
    }
}

public class Swallowed {
    @SuppressWarnings("finally")
    static int read(boolean plainly) {
        try {
            return plainly ? Plainly.cells.length : Table.cells.length;
        } finally {
            return -1;
        }
    }

    public static void main(String[] args) {
        System.out.println(read(true));
        System.out.println(read(false));
        System.out.println(args.length == 0 ? Table.cells.length : Plainly.cells.length);
    }
}
