// Which clause takes what a failed static initialization throws: the first use's
// exception is an Error, which a RuntimeException's clause does not take.
class Ratio {
    static int base = 0;
    static int value;

    static {
        System.out.println("ratio");
        value = 10 / base;
    }
}

public class Catches {
    public static void main(String[] args) {
        for (int i = 0; i < 2; i++) {
            try {
                try {
                    System.out.println(Ratio.value);
                } catch (RuntimeException e) {
                    System.out.println(i + " runtime: " + e);
                }
            } catch (Error e) {
                System.out.println(i + " error: " + e + " | " + e.getCause());
            }
        }
        try {
            System.out.println(Ratio.value);
        } catch (LinkageError e) {
            System.out.println("linkage: " + e.getMessage());
        }
    }
}
