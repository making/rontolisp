import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.logging.Formatter;
import java.util.logging.Handler;
import java.util.logging.LogManager;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.StreamHandler;

// The classes a logging configuration names, in an image: one no metadata registers and
// nothing else of the program names, one registered with its constructor, one registered
// without it; as a handler of a list and as a handler's formatter.
public class ReadConfigNi {

    public static class Plain extends Formatter {

        @Override
        public String format(LogRecord record) {
            return "plain " + formatMessage(record) + "\n";
        }
    }

    public static class Registered extends Formatter {

        @Override
        public String format(LogRecord record) {
            return "registered " + formatMessage(record) + "\n";
        }
    }

    public static class Bare extends Formatter {

        @Override
        public String format(LogRecord record) {
            return "bare " + formatMessage(record) + "\n";
        }
    }

    public static class Listed extends Handler {

        @Override
        public void publish(LogRecord record) {
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    }

    public static class ListedRegistered extends Handler {

        @Override
        public void publish(LogRecord record) {
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    }

    public static class Console extends java.util.logging.ConsoleHandler {
    }

    static String describe(Handler handler) {
        return handler.getClass().getName() + "/" + handler.getLevel() + "/"
                + (handler.getFormatter() == null ? null : handler.getFormatter().getClass().getName());
    }

    static void read(String configuration) throws IOException {
        LogManager.getLogManager().readConfiguration(new ByteArrayInputStream(configuration.getBytes(StandardCharsets.UTF_8)));
    }

    public static void main(String[] args) throws Exception {
        read("handlers = java.util.logging.ConsoleHandler ReadConfigNi$Listed ReadConfigNi$ListedRegistered\n"
                + "java.util.logging.ConsoleHandler.formatter = ReadConfigNi$Plain\n"
                + "java.util.logging.ConsoleHandler.level = FINE\n"
                + "java.util.logging.StreamHandler.formatter = ReadConfigNi$Registered\n"
                + "ReadConfigNi$Console.formatter = ReadConfigNi$Bare\n" + "a.level = FINE\n");
        StringBuilder root = new StringBuilder();
        for (Handler handler : Logger.getLogger("").getHandlers()) {
            root.append(describe(handler)).append(' ');
        }
        System.err.flush();
        System.out.println("root: " + root);
        System.out.println("stream: " + describe(new StreamHandler()));
        System.out.println("console of the program: " + describe(new Console()));
        System.out.println("a: " + Logger.getLogger("a").getLevel());
        read("handlers = java.util.logging.ConsoleHandler\n"
                + "java.util.logging.ConsoleHandler.formatter = java.util.logging.SimpleFormatter\n");
        System.out.println("root: " + describe(Logger.getLogger("").getHandlers()[0]));
        LogManager.getLogManager().readConfiguration();
        System.out.println("default: " + describe(Logger.getLogger("").getHandlers()[0]) + " "
                + LogManager.getLogManager().getProperty("handlers"));
    }
}
