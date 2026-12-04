// A finally that ends abruptly takes the place of the error of the run time a static
// initialization ended with -- returning, throwing what a catch takes --: an error
// nothing catches afterwards is reported as itself.
class Plainly {
    static int[] cells = new int[2];

    static {
        System.out.println("plainly");
        cells[3] = 1;
    }
}

class Other {
    static int[] cells = new int[2];

    static {
        System.out.println("other");
        cells[4] = 1;
    }
}

public class Swallowing {
    @SuppressWarnings("finally")
    static int swallowed() {
        try {
            return Plainly.cells.length;
        } finally {
            return -1;
        }
    }

    static int replaced(String[] args) {
        try {
            try {
                return Other.cells.length;
            } finally {
                if (args.length == 0) {
                    throw new IllegalStateException("replaced");
                }
            }
        } catch (IllegalStateException e) {
            System.out.println(e.getMessage());
            return -2;
        }
    }

    public static void main(String[] args) {
        System.out.println(swallowed());
        System.out.println(replaced(args));
        int[] xs = new int[1];
        xs[args.length + 1] = 0;
    }
}
