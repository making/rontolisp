class Report {
    static int level = 2;

    static {
        System.out.println("Report is initialized");
    }
}

public class LazyThrowable {
    public static void main(String[] args) {
        try {
            System.out.println(args[3] + Report.level);
        } catch (Throwable t) {
            System.out.println(t);
        }
    }
}
