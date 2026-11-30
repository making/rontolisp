class Report {
    static int level = 2;

    static {
        System.out.println("Report is initialized");
    }
}

public class Lazy {
    public static void main(String[] args) {
        System.out.println("main");
        System.out.println(Report.level);
    }
}
