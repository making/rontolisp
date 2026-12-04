// A class whose initialization a finally swallowed the error of, used by another
// class's initialization: the NoClassDefFoundError passes that initialization as it is.
class Plainly {
    static int[] cells = new int[2];

    static {
        System.out.println("plainly");
        cells[3] = 1;
    }
}

class User {
    static int n = Plainly.cells.length;

    static {
        System.out.println("user");
    }
}

public class Unusable {
    @SuppressWarnings("finally")
    static int swallowed() {
        try {
            return Plainly.cells.length;
        } finally {
            return -1;
        }
    }

    public static void main(String[] args) {
        System.out.println(swallowed());
        System.out.println(User.n);
    }
}
