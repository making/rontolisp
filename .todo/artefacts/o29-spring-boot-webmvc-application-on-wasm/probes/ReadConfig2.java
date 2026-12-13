import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.ConsoleHandler;
import java.util.logging.Formatter;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogManager;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.StreamHandler;

// What LogManager.readConfiguration(InputStream) does that ReadConfig did not ask: of a
// logger that exists when the configuration is read (its handlers, useParentHandlers),
// of a handler class under ConsoleHandler and StreamHandler (whose name its properties
// have), when the root's handlers are made, and of values that are no level, no class of
// the kind asked, or empty.
public class ReadConfig2 {

    public static class Plain extends Formatter {

        @Override
        public String format(LogRecord record) {
            return "plain " + record.getLevel() + " " + record.getLoggerName() + ": " + formatMessage(record) + "\n";
        }
    }

    public static class Other extends Formatter {

        @Override
        public String format(LogRecord record) {
            return "other " + record.getLevel() + " " + record.getLoggerName() + ": " + formatMessage(record) + "\n";
        }
    }

    public static class Listed extends Handler {

        static final List<String> SEEN = new ArrayList<>();

        public Listed() {
            SEEN.add("made");
        }

        @Override
        public void publish(LogRecord record) {
            if (isLoggable(record)) {
                SEEN.add(record.getLoggerName() + ":" + record.getMessage());
            }
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
            SEEN.add("closed");
        }
    }

    public static class Mine extends ConsoleHandler {
    }

    public static class Streamed extends StreamHandler {
    }

    public static class Hidden extends Handler {

        private Hidden() {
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

    static String told(Logger logger) {
        StringBuilder text = new StringBuilder("'" + logger.getName() + "' level=" + logger.getLevel() + " parentHandlers="
                + logger.getUseParentHandlers() + " handlers=[");
        for (Handler handler : logger.getHandlers()) {
            text.append(handler.getClass().getName())
                .append('/')
                .append(handler.getLevel())
                .append('/')
                .append(handler.getFormatter() == null ? null : handler.getFormatter().getClass().getName())
                .append('/')
                .append(handler.getFilter() == null ? null : handler.getFilter().getClass().getName())
                .append('/')
                .append(handler.getEncoding())
                .append(' ');
        }
        return text.append(']').toString();
    }

    static void read(String configuration) throws IOException {
        LogManager.getLogManager().readConfiguration(new ByteArrayInputStream(configuration.getBytes(StandardCharsets.UTF_8)));
    }

    public static void main(String[] args) throws Exception {
        LogManager manager = LogManager.getLogManager();
        Logger root = Logger.getLogger("");
        Logger e = Logger.getLogger("e");
        Logger f = Logger.getLogger("f");
        f.setUseParentHandlers(false);
        // a logger that exists: its handlers, useParentHandlers and level
        read("handlers = ReadConfig2$Listed\n" + "e.handlers = ReadConfig2$Listed\n" + "e.useParentHandlers = false\n"
                + "e.level = FINE\n" + "f.level = fine\n" + "g.useParentHandlers = FALSE\n" + "h.useParentHandlers = 0\n"
                + "i.useParentHandlers = no\n" + "j.useParentHandlers = \n" + "k.level = 800\n" + "l.level = \n"
                + "m.level = Info\n");
        System.out.println("1 read: " + Listed.SEEN);
        System.out.println("1 " + told(e) + " | " + told(f));
        System.out.println("1 after told: " + Listed.SEEN);
        // the root's handlers: made by a record of a logger under it
        Logger.getLogger("x.y").info("a record");
        System.out.println("1 after a record: " + Listed.SEEN);
        e.fine("fine of e");
        System.out.println("1 after e: " + Listed.SEEN);
        for (String name : new String[] { "g", "h", "i", "j", "k", "l", "m" }) {
            System.out.println("1 " + told(Logger.getLogger(name)));
        }
        Listed.SEEN.clear();

        // a second read: what the first made is closed, a logger's handlers made again?
        read("e.handlers = ReadConfig2$Listed\n");
        System.out.println("2 read: " + Listed.SEEN);
        System.out.println("2 " + told(e) + " | " + told(root));
        System.out.println("2 after told: " + Listed.SEEN);
        Listed.SEEN.clear();

        // handler classes under ConsoleHandler and StreamHandler: whose name the properties have
        read("handlers = ReadConfig2$Mine ReadConfig2$Streamed,java.util.logging.StreamHandler,,ReadConfig2$Hidden"
                + " ReadConfig2$Plain\n" + "java.util.logging.ConsoleHandler.level = FINE\n"
                + "java.util.logging.ConsoleHandler.formatter = ReadConfig2$Plain\n" + "ReadConfig2$Mine.level = WARNING\n"
                + "ReadConfig2$Mine.formatter = ReadConfig2$Other\n" + "java.util.logging.StreamHandler.level = SEVERE\n"
                + "java.util.logging.StreamHandler.formatter = ReadConfig2$Plain\n"
                + "ReadConfig2$Streamed.level = CONFIG\n" + "ReadConfig2$Streamed.encoding = no-such-charset\n");
        System.err.flush();
        System.out.println("3 " + told(root));
        System.err.flush();
        System.out.println("3 own: " + describe(new ConsoleHandler()) + " | " + describe(new Mine()) + " | "
                + describe(new StreamHandler()) + " | " + describe(new Streamed()));

        // values that are no level, no formatter, no filter
        read("handlers = java.util.logging.ConsoleHandler\n" + "java.util.logging.ConsoleHandler.level = NOPE\n"
                + "java.util.logging.ConsoleHandler.formatter = ReadConfig2$Listed\n"
                + "java.util.logging.ConsoleHandler.filter = ReadConfig2$Plain\n" + ".level = NOPE\n");
        System.err.flush();
        System.out.println("4 " + told(root));
        System.err.flush();

        // no handlers property; a level alone
        read(".level = FINE\n" + "java.util.logging.ConsoleHandler.level = FINEST\n");
        System.out.println("5 " + told(root) + " " + describe(new ConsoleHandler()) + " " + manager.getProperty("handlers"));
        // the properties a key written twice, with separators and continuation
        read("a.b : one\n" + "a.b = two\n" + "c\\ d = three \\\n   four\n" + "# e = five\n" + "! f = six\n" + "g\n");
        System.out.println("6 '" + manager.getProperty("a.b") + "' '" + manager.getProperty("c d") + "' '"
                + manager.getProperty("e") + "' '" + manager.getProperty("f") + "' '" + manager.getProperty("g") + "'");
        try {
            manager.getProperty(null);
            System.out.println("6 a null name answers");
        }
        catch (Exception ex) {
            System.out.println("6 " + ex.getClass().getName());
        }
    }

    static String describe(Handler handler) {
        return handler.getClass().getSimpleName() + "/" + handler.getLevel() + "/"
                + (handler.getFormatter() == null ? null : handler.getFormatter().getClass().getSimpleName()) + "/"
                + handler.getEncoding();
    }
}
