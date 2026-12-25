public class ForEachProbe {
    static int sumEach(int[] a) {
        int s = 0;
        for (int x : a) {
            s += x;
        }
        return s;
    }

    static int sumIndexed(int[] a) {
        int s = 0;
        for (int i = 0; i < a.length; i++) {
            s += a[i];
        }
        return s;
    }

    public static void main(String[] args) {
        int[] a = new int[1000];
        for (int i = 0; i < a.length; i++) {
            a[i] = i * 3;
        }
        System.out.println(sumEach(a) + " " + sumIndexed(a));
    }
}
