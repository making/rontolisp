import java.util.logging.Logger;

public class ForNameProbe {

    static String find(String name) {
        try {
            return Class.forName(name, false, ForNameProbe.class.getClassLoader()).getName();
        }
        catch (Throwable e) {
            return e.getClass().getName() + ": " + e.getMessage();
        }
    }

    public static void main(String[] args) {
        // names no constant reaches forName by: what an image answers of a class nothing declares
        String[] names = { "java.util.logging.LogManager", "java.util.logging.Logger", "java.util.logging.FileHandler",
                "java.util.ArrayList", "java.lang.String", "java.sql.Driver", "javax.naming.InitialContext",
                "ForNameProbe", "ForNameProbe$Unused", "no.such.Type" };
        for (String name : names) {
            System.out.println(name + " -> " + find(args.length > 0 ? args[0] + name : name));
        }
        Logger.getLogger("probe").fine("unseen");
    }

    static class Unused {
    }
}
