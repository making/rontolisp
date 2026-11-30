public class Throws {
    public static void main(String[] args) {
        for (int i = 0; i < 3; i++) {
            if (i == 2) {
                throw new IllegalStateException("two");
            }
            System.out.println(i);
        }
    }
}
