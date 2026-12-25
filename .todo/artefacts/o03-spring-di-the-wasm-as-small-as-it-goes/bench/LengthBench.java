public class LengthBench {
    // Lengths compared and computed with: a string's, an array's, a builder's.
    static int measure(String[] words, StringBuilder text) {
        int n = 0;
        for (int i = 0; i < words.length; i++) {
            String word = words[i];
            if (!word.isEmpty() && word.length() - 1 > i % 3) {
                n += word.length() + text.length();
            }
            if (word.length() == 2) {
                n++;
            }
        }
        return n;
    }

    public static void main(String[] args) {
        String[] words = {"", "a", "bc", "def", "ghij", "", "kl", "mnopq"};
        StringBuilder text = new StringBuilder("xy");
        long total = 0;
        for (int round = 0; round < 6000000; round++) {
            total += measure(words, text);
        }
        System.out.println(total);
    }
}
