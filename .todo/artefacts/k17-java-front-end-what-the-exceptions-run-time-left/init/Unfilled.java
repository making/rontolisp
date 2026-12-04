// An error of the run time ends a static initialization and nothing catches it: the
// report names the ExceptionInInitializerError, the error its cause. A finally that
// can end abruptly and does not, and a catch inside it, leave it so.
class Table {
    static final int[] CELLS = new int[2];

    static {
        System.out.println("filling");
        CELLS[2] = 1;
    }
}

public class Unfilled {
    static int read(String[] args) {
        try {
            return Table.CELLS.length;
        } finally {
            try {
                if (args.length == 0) {
                    throw new IllegalStateException("inside");
                }
            } catch (IllegalStateException e) {
                System.out.println("caught " + e.getMessage());
            }
            if (args.length > 5) {
                return -1;
            }
        }
    }

    public static void main(String[] args) {
        System.out.println("main");
        System.out.println(read(args));
    }
}
