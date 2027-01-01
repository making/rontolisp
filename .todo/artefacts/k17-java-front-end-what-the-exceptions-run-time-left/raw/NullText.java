public class NullText {
    static class Quiet extends RuntimeException {
        Quiet(String m) { super(m); }
        @Override public String toString() { return null; }
    }
    public static void main(String[] args) {
        try {
            throw new Quiet("x");
        } catch (RuntimeException e) {
            System.out.println("caught " + e + " " + e.getMessage());
        }
        throw new Quiet("y");
    }
}
