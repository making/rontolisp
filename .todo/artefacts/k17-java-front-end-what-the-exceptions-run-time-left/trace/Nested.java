// A toString() that prints a trace, on an exception whose cause leads back to it.
public class Nested {
    static class Loud extends RuntimeException {
        Loud(String message) {
            super(message);
        }

        @Override
        public String toString() {
            new IllegalStateException("inner").printStackTrace();
            return super.toString();
        }
    }

    public static void main(String[] args) {
        Loud loud = new Loud("outer");
        RuntimeException middle = new RuntimeException("middle", loud);
        loud.initCause(middle);
        loud.printStackTrace();
        System.err.println("done");
    }
}
