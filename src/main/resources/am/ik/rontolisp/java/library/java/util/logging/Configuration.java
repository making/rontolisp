// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.util.logging;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.Properties;
import rontolisp.internal.Cold;

// The configuration a program gave the log manager to read
// (LogManager.readConfiguration(InputStream)), and what is done with it: what a JDK 25 did
// with each key, asked key by key (.kb/java-frontend.md, "A configuration read") -- the
// API documentation names the keys and leaves when and how each is applied. A JDK has no
// such class, and no program names it: the library writes its name only behind
// LogManager.reads(), so a program giving no configuration reads nothing of this file.
@Cold
final class Configuration {

    // what the stream gave, or null: none was read, or the manager was reset
    static Properties given;

    private Configuration() {
    }

    /**
     * The properties of a stream, kept before the read so that the lines ahead of a
     * failure are there; then each key ending in .level is the level of the logger named
     * before it, where there is one. A value that is no level is told on the standard
     * error.
     */
    static void read(LogManager manager, InputStream ins) throws IOException {
        Properties properties = new Properties();
        given = properties;
        try {
            properties.load(ins);
        }
        catch (IllegalArgumentException malformed) {
            throw new IOException(malformed.getMessage(), malformed);
        }
        // in the order a JDK tells the bad ones: the table's
        Enumeration<?> keys = properties.propertyNames();
        while (keys.hasMoreElements()) {
            String key = (String) keys.nextElement();
            if (!key.endsWith(".level")) {
                continue;
            }
            Level level;
            try {
                level = Level.parse(properties.getProperty(key).trim());
            }
            catch (IllegalArgumentException bad) {
                System.err.println("Bad level value for property: " + key);
                continue;
            }
            Logger logger = manager.getLogger(key.substring(0, key.length() - 6));
            if (logger != null) {
                logger.setLevel(level);
            }
        }
    }

    /**
     * What the configuration has for a logger that is added: its level where it has none,
     * the handlers of its list, and no handing on to its parent's where
     * useParentHandlers is false or 0.
     */
    static void added(Logger logger, String name) {
        Properties properties = given;
        if (properties == null) {
            return;
        }
        String level = properties.getProperty(name + ".level");
        if (level != null && logger.getLevel() == null) {
            try {
                logger.setLevel(Level.parse(level.trim()));
            }
            catch (IllegalArgumentException bad) {
                // told where the configuration was read
            }
        }
        for (Handler handler : listed(properties, name + ".handlers")) {
            logger.addHandler(handler);
        }
        String parents = properties.getProperty(name + ".useParentHandlers");
        if (parents != null && (parents.equalsIgnoreCase("false") || parents.equals("0"))) {
            logger.setUseParentHandlers(false);
        }
    }

    /**
     * The root's handlers where they are first asked for: the ones the configuration
     * lists, or the default one where none was read.
     */
    static Handler[] rootHandlers() {
        Properties properties = given;
        return properties == null ? new Handler[] { LogManager.defaultHandler() } : listed(properties, "handlers");
    }

    /**
     * The handlers a key lists, class names apart by whitespace and commas: each made by
     * the manager (LogManager.instance), then given the level the configuration has under
     * the name. One that cannot be made, or is no handler, is told on the standard error
     * and left out.
     */
    private static Handler[] listed(Properties properties, String key) {
        ArrayList<Handler> made = new ArrayList<>();
        String names = properties.getProperty(key);
        int length = names == null ? 0 : names.length();
        int from = 0;
        while (from < length) {
            int to = from;
            while (to < length && names.charAt(to) != ',' && !Character.isWhitespace(names.charAt(to))) {
                to++;
            }
            if (to > from) {
                String name = names.substring(from, to);
                try {
                    Handler handler = (Handler) LogManager.instance(name);
                    String level = properties.getProperty(name + ".level");
                    if (level != null) {
                        try {
                            handler.setLevel(Level.parse(level));
                        }
                        catch (IllegalArgumentException bad) {
                            System.err.println("Can't set level for " + name);
                        }
                    }
                    made.add(handler);
                }
                catch (Exception ex) {
                    System.err.println("Can't load log handler \"" + name + "\"");
                    System.err.println("" + ex);
                    ex.printStackTrace();
                }
            }
            from = to + 1;
        }
        return made.toArray(new Handler[0]);
    }

    /** An instance of the class a handler's property names, or null where none is made. */
    private static Object made(String name) {
        if (name == null) {
            return null;
        }
        try {
            return LogManager.instance(name);
        }
        catch (Exception ex) {
            return null;
        }
    }

    /**
     * What the configuration has for a handler of a stream that is made, under the name
     * of the handler's class: its level, its filter, its formatter where it was given
     * none, its encoding. A value that is no level, no class of the kind or no encoding
     * leaves what the handler has.
     */
    static void configure(StreamHandler handler, boolean formatted) {
        Properties properties = given;
        if (properties == null) {
            return;
        }
        String name = handler.getClass().getName();
        String level = properties.getProperty(name + ".level");
        if (level != null) {
            try {
                handler.setLevel(Level.parse(level.trim()));
            }
            catch (IllegalArgumentException bad) {
                // the level it has
            }
        }
        if (made(properties.getProperty(name + ".filter")) instanceof Filter filter) {
            handler.setFilter(filter);
        }
        if (formatted) {
            format(handler);
        }
        String encoding = properties.getProperty(name + ".encoding");
        if (encoding != null) {
            try {
                handler.setEncoding(encoding.trim());
            }
            catch (Exception unknown) {
                // the encoding it has
            }
        }
    }

    /** The formatter the configuration names for a handler's class, where it names one. */
    static void format(StreamHandler handler) {
        Properties properties = given;
        if (properties != null && made(
                properties.getProperty(handler.getClass().getName() + ".formatter")) instanceof Formatter formatter) {
            handler.setFormatter(formatter);
        }
    }

}
