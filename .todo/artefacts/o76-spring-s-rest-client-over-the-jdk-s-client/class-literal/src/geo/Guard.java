package geo;

import org.marks.Fault;

// its verification loads Fault: a handler's class
public class Guard {

    public static String name() {
        return "guard";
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
}
