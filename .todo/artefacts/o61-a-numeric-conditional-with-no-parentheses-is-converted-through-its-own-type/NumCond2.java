public class NumCond2 {

    static float fl() {
        return 2.5f;
    }

    public static void main(String[] args) {
        boolean r = args.length == 0;
        int big = 16777217;
        double nested = r ? (r ? big : fl()) : 0.0;
        double nestedFloat = r ? (r ? big : fl()) : 1.5f;
        double yielded = switch (args.length) {
            case 0 -> r ? big : fl();
            default -> 0.0;
        };
        double sum = 0.0;
        sum += r ? big : fl();
        double parenthesized = (r ? big : fl());
        float narrow = r ? big : fl();
        double twice = r ? big : (r ? fl() : big);
        Object boxed = r ? big : fl();
        System.out.println(nested + " " + nestedFloat + " " + yielded + " " + sum + " " + parenthesized + " " + narrow + " " + twice + " " + boxed);
    }
}
