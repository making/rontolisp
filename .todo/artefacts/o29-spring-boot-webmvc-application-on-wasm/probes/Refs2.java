public class Refs2 {

    interface One { boolean accept(String file); }
    interface Two { boolean accept(String dir, String name); }

    static String pick(One one) { return "one"; }
    static String pick(Two two) { return "two"; }

    static class Base {
        boolean above(String dir, String name) { return true; }
    }

    static class Helper extends Base {
        boolean single(String file) { return file.isEmpty(); }
        boolean pair(String dir, String name) { return dir.equals(name); }
        static boolean fixed(String dir, String name) { return false; }

        String viaThis() { return pick(this::single) + " " + pick(this::pair); }
        String viaSuper() { return pick(super::above); }
    }

    private final Helper field = new Helper();

    String run() {
        Helper local = new Helper();
        return pick(local::single) + " " + pick(local::pair) + " " + pick(this.field::single) + " "
                + pick(field::pair) + " " + pick(new Helper()::single) + " " + local.viaThis() + " " + local.viaSuper()
                + " " + pick(Helper::fixed);
    }

    public static void main(String[] args) {
        System.out.println(new Refs2().run());
    }
}
