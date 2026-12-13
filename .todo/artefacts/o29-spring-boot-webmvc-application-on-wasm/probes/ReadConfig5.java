import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.ConsoleHandler;
import java.util.logging.Filter;
import java.util.logging.Formatter;
import java.util.logging.Handler;
import java.util.logging.LogManager;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.StreamHandler;

// The values of a handler's own properties with spaces around them; which of the classes
// a configuration names are instantiated where they are not of the kind asked; a class
// that is not public, a constructor that throws; whether the stream is closed.
public class ReadConfig5 {

    static final List<String> SEEN = new ArrayList<>();

    public static class Plain extends Formatter {

        public Plain() {
            SEEN.add("Plain");
        }

        @Override
        public String format(LogRecord record) {
            return "plain " + formatMessage(record) + "\n";
        }
    }

    public static class Kept implements Filter {

        public Kept() {
            SEEN.add("Kept");
        }

        @Override
        public boolean isLoggable(LogRecord record) {
            return true;
        }
    }

    public static class Listed extends Handler {

        public Listed() {
            SEEN.add("Listed");
        }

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

    public static class Failing extends Handler {

        public Failing() {
            throw new IllegalStateException("no handler today");
        }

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

    public static class HiddenFormatter extends Formatter {

        private HiddenFormatter() {
            SEEN.add("HiddenFormatter");
        }

        @Override
        public String format(LogRecord record) {
            return "hidden";
        }
    }

    public static class FailingFormatter extends Formatter {

        public FailingFormatter() {
            throw new IllegalStateException("no formatter today");
        }

        @Override
        public String format(LogRecord record) {
            return "failing";
        }
    }

    static String describe(Handler handler) {
        return handler.getClass().getSimpleName() + "/" + handler.getLevel() + "/"
                + (handler.getFormatter() == null ? null : handler.getFormatter().getClass().getSimpleName()) + "/"
                + (handler.getFilter() == null ? null : handler.getFilter().getClass().getSimpleName()) + "/"
                + handler.getEncoding();
    }

    static void read(String configuration) throws IOException {
        LogManager.getLogManager().readConfiguration(new ByteArrayInputStream(configuration.getBytes(StandardCharsets.UTF_8)) {
            @Override
            public void close() throws IOException {
                SEEN.add("stream closed");
                super.close();
            }
        });
    }

    static void tell(String label, Runnable asked) {
        SEEN.clear();
        try {
            asked.run();
        }
        catch (RuntimeException ex) {
            SEEN.add(ex.toString());
        }
        System.err.flush();
        System.out.println(label + " " + SEEN);
    }

    public static void main(String[] args) throws Exception {
        read("java.util.logging.StreamHandler.level =  SEVERE  \n" + "java.util.logging.StreamHandler.formatter = ReadConfig5$Plain \n"
                + "java.util.logging.StreamHandler.filter = ReadConfig5$Kept \n"
                + "java.util.logging.StreamHandler.encoding = ISO-8859-1 \n" + "java.util.logging.ConsoleHandler.level = \tWARNING\t\n"
                + "java.util.logging.ConsoleHandler.formatter =   ReadConfig5$Plain\n"
                + "java.util.logging.ConsoleHandler.encoding = ISO-8859-1\n");
        System.out.println("1 " + SEEN);
        System.out.println("1 " + describe(new StreamHandler()) + " | " + describe(new ConsoleHandler()) + " " + SEEN);

        // a class of another kind named: is it instantiated?
        read("handlers = ReadConfig5$Plain, ReadConfig5$Kept\n" + "java.util.logging.ConsoleHandler.formatter = ReadConfig5$Listed\n"
                + "java.util.logging.ConsoleHandler.filter = ReadConfig5$Plain\n");
        tell("2 the root's handlers:", () -> Logger.getLogger("").getHandlers());
        tell("2 a console handler:", () -> System.out.println("2 " + describe(new ConsoleHandler())));

        // a class that is not public, a constructor that throws, in both places
        read("handlers = Unseen ReadConfig5$Failing ReadConfig5$Listed\n" + "a.handlers = ReadConfig5$Failing, no.such.Handler\n"
                + "java.util.logging.ConsoleHandler.formatter = ReadConfig5$HiddenFormatter\n"
                + "java.util.logging.StreamHandler.formatter = ReadConfig5$FailingFormatter\n"
                + "java.util.logging.StreamHandler.filter = UnseenFilter\n");
        tell("3 the root's handlers:", () -> System.out.println("3 " + Logger.getLogger("").getHandlers().length));
        tell("3 a's handlers:", () -> System.out.println("3 " + Logger.getLogger("a").getHandlers().length));
        tell("3 a console handler:", () -> System.out.println("3 " + describe(new ConsoleHandler())));
        tell("3 a stream handler:", () -> System.out.println("3 " + describe(new StreamHandler())));

        // reset: the properties
        LogManager.getLogManager().reset();
        System.out.println("4 " + LogManager.getLogManager().getProperty("handlers") + " " + describe(new ConsoleHandler()) + " "
                + Logger.getLogger("").getHandlers().length);
        // an empty handlers value, and the same class for a logger and the root
        read("handlers = \n" + "b.handlers = , ,\n");
        System.out.println("5 " + Logger.getLogger("").getHandlers().length + " " + Logger.getLogger("b").getHandlers().length
                + " '" + LogManager.getLogManager().getProperty("handlers") + "'");
    }
}

class Unseen extends Handler {

    public Unseen() {
        ReadConfig5.SEEN.add("Unseen");
    }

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

class UnseenFilter implements Filter {

    public UnseenFilter() {
        ReadConfig5.SEEN.add("UnseenFilter");
    }

    @Override
    public boolean isLoggable(LogRecord record) {
        return true;
    }
}
