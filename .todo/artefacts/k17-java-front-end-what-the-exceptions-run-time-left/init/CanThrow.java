// A class whose initialization can throw an object and ends with a run-time error.
class Settings {
    static int[] values = new int[1];
    static int size;

    static {
        System.out.println("settings");
        if (values == null) {
            throw new IllegalStateException("no values");
        }
        size = values[1];
    }
}

public class CanThrow {
    public static void main(String[] args) {
        for (int i = 0; i < 2; i++) {
            try {
                System.out.println(Settings.size);
            } catch (Throwable t) {
                System.out.println(i + ": " + t + " | " + t.getCause());
            }
        }
    }
}
