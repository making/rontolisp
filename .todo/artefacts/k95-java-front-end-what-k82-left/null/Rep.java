public class Rep {
    static void say(String name, Runnable r) {
        try {
            r.run();
            System.out.println(name + " ran");
        } catch (RuntimeException e) {
            System.out.println(name + " " + e);
        }
    }

    public static void main(String[] args) {
        String none = args.length > 5 ? "x" : null;
        for (int[] each : new int[][] {{3, 4}, {-1, 1}, {1, 0}, {2, 9}, {0, 1}, {1, 5}, {3, 2}}) {
            say("replace " + each[0] + " " + each[1] + " null", () -> new StringBuilder("ab").replace(each[0], each[1], none));
            say("replace " + each[0] + " " + each[1] + " text", () -> new StringBuilder("ab").replace(each[0], each[1], "x"));
            say("delete " + each[0] + " " + each[1], () -> new StringBuilder("ab").delete(each[0], each[1]));
        }
    }
}
