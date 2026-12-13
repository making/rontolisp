package geo;

import java.util.function.Supplier;

public final class Makers {

    private Makers() {
    }

    public static Supplier<String> maker() {
        return new Systems.Factory();
    }

    public static String outside() {
        return new Systems.Factory().outside();
    }
}
