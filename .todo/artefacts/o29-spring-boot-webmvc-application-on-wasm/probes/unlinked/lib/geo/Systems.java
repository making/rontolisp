package geo;

import java.util.function.Supplier;

import org.marks.Fault;

// A class a JVM refuses to link where org.marks is gone: its verification loads Fault.
// The class declared in it links: it names what stands around it, a class of its package,
// and carries annotations.
public class Systems {

    public static String told() {
        return "told";
    }

    static String guarded(Runnable run) {
        try {
            run.run();
            return "ran";
        }
        catch (Fault fault) {
            return "fault";
        }
    }

    @Tag(type = Factory.class, counts = Marks.LOW - 1)
    public static class Factory implements Supplier<String> {

        private static final String HELD = Marks.name();

        @Tag(type = String.class, value = "made")
        public String get() {
            return "made by " + HELD;
        }

        public String outside() {
            return told();
        }
    }
}
