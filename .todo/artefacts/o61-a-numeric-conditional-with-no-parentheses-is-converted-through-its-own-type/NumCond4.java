public class NumCond4 {

    static final boolean SF = true;

    static final boolean NC = check();

    static boolean check() {
        return true;
    }

    static float fl() {
        return 2.5f;
    }

    static double id(double x) {
        return x;
    }

    public static void main(String[] args) {
        boolean r = args.length == 0;
        int big = 16777217;
        final boolean T = true;
        StringBuilder out = new StringBuilder();
        double sf = SF ? big : fl();
        out.append("staticConstant ").append(sf).append('\n');
        double nc = NC ? big : fl();
        out.append("staticNotConstant ").append(nc).append('\n');
        double nf = r ? r ? big : fl() : 1.5f;
        out.append("nestedBareFloat ").append(nf).append('\n');
        String s = "";
        s += r ? big : fl();
        out.append("stringPlus ").append(s).append('\n');
        double outerConst = T ? r ? big : fl() : 0.0;
        out.append("outerConst ").append(outerConst).append('\n');
        double innerConst = r ? T ? big : fl() : 0.0;
        out.append("innerConst ").append(innerConst).append('\n');
        out.append("argConst ").append(id(T ? big : fl())).append('\n');
        double litCond = true ? big : fl();
        out.append("literalCond ").append(litCond).append('\n');
        double notConst = !T ? fl() : big;
        out.append("notConst ").append(notConst).append('\n');
        double andNonConst = T && r ? big : fl();
        out.append("andNonConst ").append(andNonConst).append('\n');
        System.out.print(out);
    }
}
