import java.util.function.DoubleSupplier;

public class NumCond {

    static float fl() {
        return 2.5f;
    }

    static double id(double x) {
        return x;
    }

    static double ret(boolean r, int big) {
        return r ? big : fl();
    }

    static String kind(Object o) {
        return o.getClass().getSimpleName();
    }

    public static void main(String[] args) {
        boolean r = args.length == 0;
        int big = 16777217;
        long huge = 9007199254740995L;
        byte b = 1;
        short sh = 2;
        char ch = 'x';
        double d1 = r ? big : fl();
        double d2;
        d2 = r ? big : fl();
        double d3 = id(r ? big : fl());
        double d4 = ret(r, big);
        double d5 = (double) (r ? big : fl());
        double d6 = 0.0 + (r ? big : fl());
        double[] d7 = { r ? big : fl() };
        DoubleSupplier d8 = () -> r ? big : fl();
        double d9 = r ? huge : fl();
        var d10 = r ? big : fl();
        System.out.println(d1 + " " + d2 + " " + d3 + " " + d4 + " " + d5 + " " + d6 + " " + d7[0] + " " + d8.getAsDouble() + " " + d9 + " " + d10);
        System.out.println(r ? big : fl());
        Object o1 = r ? b : 'c';
        Object o2 = r ? b : 99;
        Object o3 = r ? ch : 99;
        Object o4 = r ? sh : b;
        Object o5 = r ? b : ch;
        Object o6 = r ? 1 : 'c';
        Object o7 = r ? big : 'c';
        System.out.println(kind(o1) + " " + kind(o2) + " " + kind(o3) + " " + kind(o4) + " " + kind(o5) + " " + kind(o6) + " " + kind(o7));
    }
}
