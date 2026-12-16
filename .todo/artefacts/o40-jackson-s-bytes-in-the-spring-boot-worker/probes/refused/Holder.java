package refused;

public class Holder {

    static final int CONSTANT = 3;

    volatile int shared;

    Holder() {
    }

    Holder(int x) throws java.io.IOException {
    }

    public Holder(String s) {
    }

    static String plainStatic() {
        return "s";
    }

    String plain() {
        return "p";
    }

    final String plainFinal() {
        return "f";
    }

    private void own() {
    }

    protected void guarded() {
    }
}
