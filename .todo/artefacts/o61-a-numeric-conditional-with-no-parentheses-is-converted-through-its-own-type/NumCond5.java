public class NumCond5 {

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

    static Object obj(Object x) {
        return x;
    }

    public static void main(String[] args) {
        boolean r = args.length == 0;
        int big = 16777217;
        StringBuilder out = new StringBuilder();
        double w = (r ? r ? big : fl() : 0.0);
        out.append("parenOuterInnerBare ").append(w).append('\n');
        var v = r ? r ? big : fl() : 0.0;
        out.append("varOuterInnerBare ").append(v).append('\n');
        out.append("plusOuterInnerBare ").append(0.0 + (r ? r ? big : fl() : 0.0)).append('\n');
        out.append("objOuterInnerBare ").append(obj(r ? r ? big : fl() : 0.0)).append('\n');
        double sum = 0.0;
        sum += NC ? big : fl();
        out.append("compoundDecided ").append(sum).append('\n');
        double pd = (NC ? big : fl());
        out.append("parenDecided ").append(pd).append('\n');
        out.append("argDecided ").append(id(NC ? big : fl())).append('\n');
        double cast = (double) (r ? big : fl());
        out.append("cast ").append(cast).append('\n');
        double sumR = 0.0;
        sumR += (r ? big : fl());
        out.append("compoundParen ").append(sumR).append('\n');
        double nestedBareInnerParenDouble = r ? (r ? big : fl()) : 0.0;
        out.append("nestedInnerParen ").append(nestedBareInnerParenDouble).append('\n');
        double[] a = new double[1];
        a[0] += r ? big : fl();
        out.append("arrayCompound ").append(a[0]).append('\n');
        System.out.print(out);
    }
}
