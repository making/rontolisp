import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.logging.Filter;
import java.util.logging.Formatter;
import java.util.logging.Handler;
import java.util.logging.LogManager;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

// Which properties the manager itself gives a handler it makes of a list, where the
// handler's class reads none: one directly under Handler.
public class ReadConfig4 {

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

    public static class Plain extends Formatter {

        @Override
        public String format(LogRecord record) {
            return "plain";
        }
    }

    public static class Kept implements Filter {

        @Override
        public boolean isLoggable(LogRecord record) {
            return true;
        }
    }

    static String describe(Handler handler) {
        return handler.getClass().getSimpleName() + "/" + handler.getLevel() + "/"
                + (handler.getFormatter() == null ? null : handler.getFormatter().getClass().getSimpleName()) + "/"
                + (handler.getFilter() == null ? null : handler.getFilter().getClass().getSimpleName()) + "/"
                + handler.getEncoding();
    }

    static void read(String configuration) throws IOException {
        LogManager.getLogManager().readConfiguration(new ByteArrayInputStream(configuration.getBytes(StandardCharsets.UTF_8)));
    }

    public static void main(String[] args) throws Exception {
        read("handlers = ReadConfig4$Listed\n" + "e.handlers = ReadConfig4$Listed\n" + "ReadConfig4$Listed.level = WARNING\n"
                + "ReadConfig4$Listed.formatter = ReadConfig4$Plain\n" + "ReadConfig4$Listed.filter = ReadConfig4$Kept\n"
                + "ReadConfig4$Listed.encoding = ISO-8859-1\n");
        System.out.println("listed: " + describe(Logger.getLogger("").getHandlers()[0]) + " | "
                + describe(Logger.getLogger("e").getHandlers()[0]) + " | made by the program: " + describe(new Listed()));
        read("handlers = ReadConfig4$Listed\n" + "e.handlers = ReadConfig4$Listed\n" + "ReadConfig4$Listed.level = nope\n");
        System.err.flush();
        System.out.println("bad level: " + describe(Logger.getLogger("").getHandlers()[0]));
        System.err.flush();
        System.out.println("e exists, so it has: " + Logger.getLogger("e").getHandlers().length);
        System.out.println("f, new: " + describe(Logger.getLogger("f").getHandlers().length == 0 ? new Listed() : null));
    }
}
