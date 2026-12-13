import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.logging.ConsoleHandler;
import java.util.logging.Filter;
import java.util.logging.Formatter;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogManager;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

public class ReadConfig {

    public static class Plain extends Formatter {

        @Override
        public String format(LogRecord record) {
            return "plain " + record.getLevel() + " " + record.getLoggerName() + ": " + formatMessage(record) + "\n";
        }
    }

    public static class Kept implements Filter {

        @Override
        public boolean isLoggable(LogRecord record) {
            return !record.getMessage().startsWith("drop");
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
        Logger a = Logger.getLogger("a");
        Logger ab = Logger.getLogger("a.b");
        a.setLevel(Level.FINEST);
        Listed mine = new Listed();
        a.addHandler(mine);
        root.setLevel(Level.SEVERE);
        System.out.println("before: " + told(root));
        System.out.println(manager.getProperty("handlers") + " | " + manager.getProperty(".level") + " | "
                + manager.getProperty("java.util.logging.ConsoleHandler.level") + " | " + manager.getProperty("nope"));
        read("handlers =java.util.logging.ConsoleHandler\n" + ".level = INFO\n\n"
                + "java.util.logging.ConsoleHandler.formatter = ReadConfig$Plain\n"
                + "java.util.logging.ConsoleHandler.level = ALL\n" + "a.b.level = WARNING\n" + "c.level=FINE\n"
                + "bad.level = NOPE\n" + "spaced.level =   SEVERE   \n" + "own.key = own value \n");
        System.out.println("read: " + Listed.SEEN);
        System.out.println(told(a));
        System.out.println(told(ab));
        System.out.println("props: " + manager.getProperty("handlers") + " | " + manager.getProperty(".level") + " | "
                + manager.getProperty("java.util.logging.ConsoleHandler.level") + " | " + manager.getProperty("nope") + " | '"
                + manager.getProperty("own.key") + "' | '" + manager.getProperty("spaced.level") + "'");
        System.out.println(told(root));
        Logger c = Logger.getLogger("c");
        Logger cd = Logger.getLogger("c.d");
        Logger bad = Logger.getLogger("bad");
        Logger spaced = Logger.getLogger("spaced");
        System.out.println(told(c) + " | " + told(cd) + " | " + told(bad) + " | " + told(spaced));
        System.err.flush();
        root.info("to the root");
        c.fine("fine of c");
        cd.fine("fine of c.d");
        ab.info("info of a.b");
        ab.warning("warning of a.b");
        a.fine("fine of a");
        System.err.flush();
        List<String> names = Collections.list(manager.getLoggerNames());
        Collections.sort(names);
        System.out.println(names);

        // handlers of a logger, a filter, the list's separators, a class nobody has
        read("handlers = ReadConfig$Listed, java.util.logging.ConsoleHandler   no.such.Handler\n" + ".level = WARNING\n"
                + "java.util.logging.ConsoleHandler.filter = ReadConfig$Kept\n"
                + "java.util.logging.ConsoleHandler.formatter = no.such.Formatter\n"
                + "java.util.logging.ConsoleHandler.level = FINE\n"
                + "java.util.logging.ConsoleHandler.encoding = ISO-8859-1\n" + "e.handlers = ReadConfig$Listed\n"
                + "e.useParentHandlers = false\n" + "e.level = ALL\n" + "c.level = OFF\n");
        System.out.println("second: " + Listed.SEEN);
        System.out.println(told(c) + " | " + told(a) + " | " + told(ab));
        System.err.flush();
        System.out.println(told(root));
        System.err.flush();
        Logger e = Logger.getLogger("e");
        System.out.println(told(e));
        e.fine("fine of e");
        root.warning("drop this");
        root.warning("keep this");
        System.err.flush();
        System.out.println("after: " + Listed.SEEN);
        manager.reset();
        System.out.println("reset: " + Listed.SEEN + " " + told(root) + " " + told(e) + " " + manager.getProperty("handlers"));
        try {
            read("a = \\u00zz\n");
            System.out.println("read a bad escape");
        }
        catch (Exception ex) {
            System.out.println(ex.getClass().getName());
        }
        try {
            manager.readConfiguration(null);
        }
        catch (Exception ex) {
            System.out.println(ex.getClass().getName());
        }
        read("");
        System.out.println("empty: " + told(root) + " " + manager.getProperty("handlers"));
        root.warning("nowhere");
        manager.readConfiguration();
        System.out.println("default: " + told(root) + " " + manager.getProperty("handlers"));
    }
}
