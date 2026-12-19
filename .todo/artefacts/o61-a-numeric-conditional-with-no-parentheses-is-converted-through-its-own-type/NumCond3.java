import java.util.function.DoubleSupplier;
import java.util.function.Supplier;

public class NumCond3 {

    static float fl() {
        return 2.5f;
    }

    static double id(double x) {
        return x;
    }

    static double vid(double... x) {
        return x[0];
    }

    static String ov(float x) {
        return "f" + x;
    }

    static String ov(double x) {
        return "d" + x;
    }

    static <T> T g(T x) {
        return x;
    }

    record Box(double v) {
    }

    double field = 0.0;

    static double lam(boolean r, int big) {
        DoubleSupplier s = () -> {
            return r ? big : fl();
        };
        return s.getAsDouble();
    }

    public static void main(String[] args) {
        boolean r = args.length == 0;
        int big = 16777217;
        long huge = 9007199254740995L;
        Integer boxedBig = big;
        final boolean T = true;
        StringBuilder out = new StringBuilder();
        double nestedBare = r ? r ? big : fl() : 0.0;
        out.append("nestedBare ").append(nestedBare).append('\n');
        double nestedBare2 = r ? (r ? big : 1L) : fl();
        out.append("nestedBare2 ").append(nestedBare2).append('\n');
        double boxArm = r ? boxedBig : fl();
        out.append("boxArm ").append(boxArm).append('\n');
        double constCond = T ? big : fl();
        out.append("constCond ").append(constCond).append('\n');
        double constAll = true ? 16777217 : 2.5f;
        out.append("constAll ").append(constAll).append('\n');
        out.append("vid ").append(vid(r ? big : fl())).append('\n');
        out.append("ov ").append(ov(r ? big : fl())).append('\n');
        out.append("g ").append((Object) g(r ? big : fl())).append('\n');
        out.append("box ").append(new Box(r ? big : fl()).v()).append('\n');
        out.append("lamBlock ").append(lam(r, big)).append('\n');
        long L = 0;
        L += r ? big : fl();
        out.append("longPlus ").append(L).append('\n');
        double sum = 0.0;
        sum -= r ? big : fl();
        out.append("doubleMinus ").append(sum).append('\n');
        double prod = 1.0;
        prod *= r ? huge : fl();
        out.append("doubleTimesHuge ").append(prod).append('\n');
        float fsum = 0f;
        fsum += r ? big : fl();
        out.append("floatPlus ").append(fsum).append('\n');
        NumCond3 self = new NumCond3();
        self.field = r ? big : fl();
        out.append("field ").append(self.field).append('\n');
        double[] arr = new double[1];
        arr[0] = r ? big : fl();
        out.append("arrayStore ").append(arr[0]).append('\n');
        double chain;
        double chain2 = chain = r ? big : fl();
        out.append("chain ").append(chain).append(' ').append(chain2).append('\n');
        double viaInt = r ? big : 'c';
        out.append("viaInt ").append(viaInt).append('\n');
        Double boxedTarget = (double) (r ? big : fl());
        out.append("boxedTarget ").append(boxedTarget).append('\n');
        Supplier<Double> sup = () -> id(r ? big : fl());
        out.append("supId ").append(sup.get()).append('\n');
        double sw = switch (args.length) {
            case 0 -> {
                yield r ? big : fl();
            }
            default -> 0.0;
        };
        out.append("yield ").append(sw).append('\n');
        double[][] nestedArr = { { r ? big : fl() } };
        out.append("nestedArr ").append(nestedArr[0][0]).append('\n');
        double[] newArr = new double[] { r ? big : fl() };
        out.append("newArr ").append(newArr[0]).append('\n');
        double unary = -(r ? big : fl());
        out.append("unary ").append(unary).append('\n');
        double viaSwitchInCond = r ? switch (args.length) { case 0 -> big; default -> fl(); } : 0.0;
        out.append("switchInCond ").append(viaSwitchInCond).append('\n');
        double ternLong = r ? huge : 1.5f;
        out.append("ternLong ").append(ternLong).append('\n');
        System.out.print(out);
    }
}
