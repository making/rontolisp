import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.logging.LogManager;
import java.util.logging.Logger;

// What a read that fails at a later line leaves of the lines before it; a class with no
// constructor of no parameter named as a handler and as a formatter.
public class ReadConfig7 {

    public static class Argued extends java.util.logging.ConsoleHandler {

        public Argued(String argument) {
        }
    }

    public static class ArguedFormatter extends java.util.logging.SimpleFormatter {

        public ArguedFormatter(String argument) {
        }
    }

    public abstract static class Abstract extends java.util.logging.ConsoleHandler {

        public Abstract() {
        }
    }

    static void read(String configuration) throws IOException {
        LogManager.getLogManager().readConfiguration(new ByteArrayInputStream(configuration.getBytes(StandardCharsets.UTF_8)));
    }

    public static void main(String[] args) throws Exception {
        LogManager manager = LogManager.getLogManager();
        Logger a = Logger.getLogger("a");
        try {
            read("a.level = FINE\nkept = yes\nhandlers = java.util.logging.ConsoleHandler\nb = \\u00zz\nlater = yes\n");
        }
        catch (IOException ex) {
            System.out.println("1 " + ex);
        }
        System.out.println("1 kept=" + manager.getProperty("kept") + " later=" + manager.getProperty("later") + " a="
                + a.getLevel() + " new=" + Logger.getLogger("a.level.none").getLevel() + " root handlers="
                + Logger.getLogger("").getHandlers().length);
        read("handlers = ReadConfig7$Argued ReadConfig7$Abstract java.util.logging.Handler java.util.logging.Formatter\n"
                + "java.util.logging.ConsoleHandler.formatter = ReadConfig7$ArguedFormatter\n");
        System.out.println("2 " + Logger.getLogger("").getHandlers().length + " "
                + new java.util.logging.ConsoleHandler().getFormatter().getClass().getName());
    }
}
