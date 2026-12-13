import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Properties;
import java.util.logging.Formatter;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogManager;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.StreamHandler;

// What is left after a read that fails; a logger of the program's own class added with a
// level and useParentHandlers of its own; a listed handler's level with spaces around it;
// whether a handler given a formatter makes the configuration's; the separators of a
// list; the order the bad levels are told in, beside the orders a Properties answers.
public class ReadConfig6 {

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

    static void read(String configuration) throws IOException {
        LogManager.getLogManager().readConfiguration(new ByteArrayInputStream(configuration.getBytes(StandardCharsets.UTF_8)));
    }

    static String state() {
        LogManager manager = LogManager.getLogManager();
        return "handlers=" + manager.getProperty("handlers") + " kept=" + manager.getProperty("kept") + " a="
                + Logger.getLogger("a").getLevel() + " root=" + Logger.getLogger("").getLevel() + "/"
                + Logger.getLogger("").getHandlers().length;
    }

    public static void main(String[] args) throws Exception {
        LogManager manager = LogManager.getLogManager();
        Logger a = Logger.getLogger("a");
        read("handlers = ReadConfig6$Listed\nkept = yes\na.level = FINE\n.level = WARNING\n");
        System.out.println("0 " + state());
        try {
            manager.readConfiguration(null);
        }
        catch (Exception ex) {
            System.out.println("1 " + ex);
        }
        System.out.println("1 " + state());
        read("handlers = ReadConfig6$Listed\nkept = yes\na.level = FINE\n.level = WARNING\n");
        try {
            manager.readConfiguration(new InputStream() {
                int count;

                @Override
                public int read() throws IOException {
                    if (count++ < 4) {
                        return 'k';
                    }
                    throw new IOException("the stream fails");
                }
            });
        }
        catch (Exception ex) {
            System.out.println("2 " + ex + " / " + ex.getCause());
        }
        System.out.println("2 " + state());

        // a logger of the program's own class
        read("own.one.level = FINE\nown.one.useParentHandlers = true\nown.two.useParentHandlers = false\nown.three.level = nope\n");
        System.err.flush();
        Logger one = new Logger("own.one", null) {
        };
        one.setLevel(Level.SEVERE);
        one.setUseParentHandlers(false);
        Logger two = new Logger("own.two", null) {
        };
        two.setLevel(Level.SEVERE);
        Logger three = new Logger("own.three", null) {
        };
        three.setLevel(Level.SEVERE);
        System.out.println("3 " + manager.addLogger(one) + " " + one.getLevel() + " " + one.getUseParentHandlers() + " | "
                + manager.addLogger(two) + " " + two.getLevel() + " " + two.getUseParentHandlers() + " | "
                + manager.addLogger(three) + " " + three.getLevel() + " " + three.getUseParentHandlers());

        // a listed handler's level with spaces around it, the separators of a list
        read("handlers = ReadConfig6$Listed\tReadConfig6$Listed\\fReadConfig6$Listed;ReadConfig6$Listed\n"
                + "ReadConfig6$Listed.level =  WARNING \n");
        SEEN.clear();
        Handler[] made = Logger.getLogger("").getHandlers();
        System.err.flush();
        System.out.println("4 " + made.length + " " + SEEN + (made.length > 0 ? " " + made[0].getLevel() : ""));

        // a handler given a formatter: is the configuration's made?
        read("java.util.logging.StreamHandler.formatter = ReadConfig6$Plain\n");
        SEEN.clear();
        new StreamHandler(new ByteArrayOutputStream(), new java.util.logging.SimpleFormatter());
        System.out.println("5 " + SEEN);

        // the order the bad levels are told in
        String text = "n.level = x\nhandlers = h\ne.handlers = h\ne.useParentHandlers = false\ne.level = x\nf.level = x\n"
                + "g.useParentHandlers = FALSE\nh.useParentHandlers = 0\ni.useParentHandlers = no\nj.useParentHandlers = \n"
                + "k.level = x\nl.level = x\nm.level = x\nzz.top.level = x\n.level = x\nglobal.level = x\na.level = x\n";
        Properties properties = new Properties();
        properties.load(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
        List<String> names = new ArrayList<>(properties.stringPropertyNames());
        names.removeIf(name -> !name.endsWith(".level"));
        List<String> listed = new ArrayList<>();
        for (Object name : Collections.list(properties.propertyNames())) {
            if (name.toString().endsWith(".level")) {
                listed.add(name.toString());
            }
        }
        List<String> keys = new ArrayList<>();
        for (Object name : properties.keySet()) {
            if (name.toString().endsWith(".level")) {
                keys.add(name.toString());
            }
        }
        System.out.println("6 stringPropertyNames: " + names);
        System.out.println("6 propertyNames: " + listed);
        System.out.println("6 keySet: " + keys);
        System.out.println("6 read:");
        read(text.replace("handlers = h", "handlers = "));
    }
}
