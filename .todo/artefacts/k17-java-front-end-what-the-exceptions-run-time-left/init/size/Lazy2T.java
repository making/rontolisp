class Report {
    static int level = 2;

    static {
        System.out.println("Report is initialized");
        if (level < 0) throw new IllegalStateException();
    }
}

public class Lazy2T {
    public static void main(String[] args) {
        System.out.println("main");
        int[] cells = new int[2];
        System.out.println(cells[args.length] + Report.level);
    }
}
