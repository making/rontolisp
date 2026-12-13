// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.util.logging;

// The standard error as it is when the handler is made, flushed after every record and
// never closed. Its level, filter, formatter and encoding are the ones a configuration
// read has under the name of its class (Configuration.configure).
public class ConsoleHandler extends StreamHandler {

    public ConsoleHandler() {
        super(System.err, new SimpleFormatter());
        if (LogManager.reads()) {
            Configuration.format(this);
        }
    }

    public void publish(LogRecord record) {
        super.publish(record);
        flush();
    }

    public void close() {
        flush();
    }

}
