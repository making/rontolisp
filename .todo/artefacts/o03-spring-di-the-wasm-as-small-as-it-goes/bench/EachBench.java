public class EachBench {
    static int seen;

    static int weigh(String word, int salt) {
        return word.length() * 31 + salt;
    }

    // An enhanced for whose body is past what a loop is compiled twice for: two calls,
    // a test and three assignments a turn.
    static long walk(String[] words, int[] salts, long[] wide) {
        long sum = 0;
        for (String word : words) {
            int at = seen++ & 7;
            int weight = weigh(word, salts[at]);
            if ((weight & 1) == 0) {
                sum += weight;
            } else {
                sum -= weigh(word, at);
            }
            for (long each : wide) {
                sum += each & 3;
            }
        }
        for (int salt : salts) {
            sum += salt;
        }
        return sum;
    }

    public static void main(String[] args) {
        String[] words = new String[64];
        for (int i = 0; i < words.length; i++) {
            words[i] = "w" + i;
        }
        int[] salts = {3, 1, 4, 1, 5, 9, 2, 6};
        long[] wide = {1L << 40, 7, -9, 1L << 62};
        long total = 0;
        for (int round = 0; round < 60000; round++) {
            total += walk(words, salts, wide);
        }
        System.out.println(total);
    }
}
