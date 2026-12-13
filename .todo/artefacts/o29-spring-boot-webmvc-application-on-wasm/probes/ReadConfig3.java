import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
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
import java.util.logging.SimpleFormatter;
import java.util.logging.StreamHandler;

// What ReadConfig and ReadConfig2 left open: when a logger's own handlers are made, the
// words useParentHandlers takes, a handler made with a stream and a formatter, a handler
// class listed twice, and the exception of a stream that is no properties file.
public class ReadConfig3 {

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

    public static class Plain extends Formatter {

        @Override
        public String format(LogRecord record) {
            return "plain " + record.getLevel() + " " + record.getLoggerName() + ": " + formatMessage(record) + "\n";
        }
    }

    static void read(String configuration) throws IOException {
        LogManager.getLogManager().readConfiguration(new ByteArrayInputStream(configuration.getBytes(StandardCharsets.UTF_8)));
    }

    static String describe(Handler handler) {
        return handler.getClass().getSimpleName() + "/" + handler.getLevel() + "/"
                + (handler.getFormatter() == null ? null : handler.getFormatter().getClass().getSimpleName()) + "/"
                + handler.getEncoding();
    }

    public static void main(String[] args) throws Exception {
        LogManager manager = LogManager.getLogManager();
        read("e.handlers = ReadConfig3$Listed, ReadConfig3$Listed\n" + "handlers = ReadConfig3$Listed ReadConfig3$Listed\n"
                + "a.useParentHandlers = TRUE\n" + "b.useParentHandlers = 1\n" + "c.useParentHandlers = false \n"
                + "d.useParentHandlers = False\n" + "f.useParentHandlers = off\n"
                + "java.util.logging.StreamHandler.level = SEVERE\n"
                + "java.util.logging.StreamHandler.formatter = ReadConfig3$Plain\n"
                + "java.util.logging.StreamHandler.encoding = ISO-8859-1\n"
                + "java.util.logging.ConsoleHandler.level =  warning \n" + "g.level =  WARNING  \n" + "h.level = 1000\n"
                + "i.level = 801\n");
        System.out.println("1 read: " + Listed.SEEN);
        Logger e = Logger.getLogger("e");
        System.out.println("1 getLogger: " + Listed.SEEN);
        e.getLevel();
        System.out.println("1 getLevel: " + Listed.SEEN);
        e.getHandlers();
        System.out.println("1 getHandlers: " + Listed.SEEN + " " + e.getHandlers().length);
        Logger.getLogger("").getHandlers();
        System.out.println("1 the root's: " + Listed.SEEN + " " + Logger.getLogger("").getHandlers().length);
        for (String name : new String[] { "a", "b", "c", "d", "f", "g", "h", "i" }) {
            Logger logger = Logger.getLogger(name);
            System.out.println("1 " + name + " " + logger.getUseParentHandlers() + " " + logger.getLevel());
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        System.out.println("1 " + describe(new StreamHandler(out, new SimpleFormatter())) + " | " + describe(new StreamHandler())
                + " | " + describe(new ConsoleHandler()));
        System.err.flush();
        try {
            read("a = \\u00zz\n");
        }
        catch (Exception ex) {
            System.out.println("2 " + ex + " / " + ex.getCause());
        }
        System.out.println("2 " + manager.getProperty("handlers") + " " + Logger.getLogger("g").getLevel() + " "
                + Logger.getLogger("").getHandlers().length);
        // a logger made by a program's own class and added
        Logger own = new Logger("own.one", null) {
        };
        read("own.one.level = FINE\nown.one.useParentHandlers = false\nown.one.handlers = ReadConfig3$Listed\n");
        Listed.SEEN.clear();
        System.out.println("3 " + manager.addLogger(own) + " " + own.getLevel() + " " + own.getUseParentHandlers() + " "
                + own.getHandlers().length + " " + Listed.SEEN);
        // the anonymous logger and the global one
        read("global.level = FINE\n.level = WARNING\n");
        System.out.println("4 " + Logger.getGlobal().getLevel() + " " + Logger.getAnonymousLogger().getLevel() + " "
                + Logger.getLogger("").getLevel());
    }
}
