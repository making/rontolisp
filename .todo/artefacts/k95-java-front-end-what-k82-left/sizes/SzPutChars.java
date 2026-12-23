// The characters of a string printed one by one.
public class SzPutChars {
    public static void main(String[] args) {
        String s = args.length > 0 ? args[0] : "a\uD83D\uDE00b";
        for (char c : s.toCharArray()) {
            System.out.print(c);
        }
        System.out.println();
    }
}
