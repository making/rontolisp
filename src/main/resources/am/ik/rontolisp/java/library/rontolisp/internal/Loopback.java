// Written for rontolisp's experimental Java subset; nothing here is copied or translated
// from a JDK (.kb/java-frontend-provenance.md). Lowered with a run of tests that serves,
// compiled for a wasm command.
//
// The transport between the server of com.sun.net.httpserver and the client of
// java.net.http inside one program. No request reaches a wasm command, so the server of a
// run of tests answers the requests the run itself sends: HttpServing and Http call the
// members here in the place of the host's (JavaIntrinsics). A port is an entry of a
// table, and a request to one is an exchange both ends hold: a thread started for the
// request has the server answer it, and the client waits until the response has ended. A
// request to any other address goes to the host, where the target has a transport.
package rontolisp.internal;

import java.io.ByteArrayOutputStream;
import java.net.InetAddress;
import java.net.URI;
import java.util.ArrayList;
import java.util.Locale;

public final class Loopback {

    private Loopback() {
    }

    private static final String LOOPBACK = "127.0.0.1";

    private static final String LOOPBACK_6 = "0:0:0:0:0:0:0:1";

    private static final String[] DAYS = { "Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat" };

    private static final String[] MONTHS = { "Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct",
            "Nov", "Dec" };

    /** A port a server is bound to, until it is closed. */
    private static final class Port {

        final Object server;

        /** The address in numbers, or null for every one of the host's. */
        final String host;

        final int number;

        final ArrayList<Exchange> inHand = new ArrayList<>();

        Port(Object server, String host, int number) {
            this.server = server;
            this.host = host;
            this.number = number;
        }
    }

    private static final ArrayList<Port> ports = new ArrayList<>();

    /** The next port of a server that asks for any, of those RFC 6335 leaves to such. */
    private static int free = 49152;

    private static Port bound(int number) {
        for (Port port : ports) {
            if (port.number == number) {
                return port;
            }
        }
        return null;
    }

    /** A host of a URL or of a bind in the numbers the table has it in. */
    private static String numbers(String host) {
        if (host.equalsIgnoreCase("localhost")) {
            return LOOPBACK;
        }
        return host.equals("[::1]") ? LOOPBACK_6 : host;
    }

    private static boolean local(String numbers) {
        return numbers.startsWith("127.") || numbers.equals(LOOPBACK_6);
    }

    // --- the server's end -----------------------------------------------------------------

    /** The port bound, or the text of what failed; a null host is every address. */
    static Object open(Object server, int number, String host) {
        String numbers = host == null ? null : numbers(host);
        if (numbers != null && Character.digit(numbers.charAt(0), 16) < 0) {
            return host + ": Unresolved address";
        }
        if (number == 0) {
            while (bound(free) != null) {
                free++;
            }
            number = free++;
        }
        else if (bound(number) != null) {
            return "Address already in use";
        }
        Port port = new Port(server, numbers, number);
        ports.add(port);
        return port;
    }

    static int port(Object port) {
        return ((Port) port).number;
    }

    static byte[] address(Object port) {
        String host = ((Port) port).host;
        return host == null ? new byte[16] : InetAddress.ofLiteral(host).getAddress();
    }

    /**
     * No request finds the port from here on. One in hand and not answered is cut, or,
     * of a method a JDK's client sends again where a connection gave it nothing (its
     * module's jdk.httpclient.enableAllMethodRetry), finds no server the second time.
     */
    static void close(Object handle, boolean answered) {
        Port port = (Port) handle;
        ports.remove(port);
        if (!answered) {
            for (Exchange each : port.inHand.toArray(new Exchange[0])) {
                if (each.answer == null && (each.method.equals("GET") || each.method.equals("HEAD"))) {
                    each.end("cannot connect to " + each.host + ":" + port.number);
                }
                else {
                    each.cut();
                }
            }
        }
    }

    /** What holds a request back until its server has started. */
    private static final class Gate {

        boolean turned;

        boolean started;
    }

    static Object gate() {
        return new Gate();
    }

    static void turn(Object gate, Object handle, boolean started) {
        Gate turned = (Gate) gate;
        synchronized (turned) {
            turned.turned = true;
            turned.started = started;
            turned.notifyAll();
        }
    }

    static boolean admitted(Object gate) {
        Gate asked = (Gate) gate;
        synchronized (asked) {
            while (!asked.turned) {
                try {
                    asked.wait();
                }
                catch (InterruptedException none) {
                    // no program holds the thread of a request not admitted yet
                }
            }
            return asked.started;
        }
    }

    static String method(Object exchange) {
        return ((Exchange) exchange).method;
    }

    static String target(Object exchange) {
        return ((Exchange) exchange).target;
    }

    static String protocol(Object exchange) {
        return "HTTP/1.1";
    }

    static String[] fields(Object exchange, Object responder) {
        return ((Exchange) exchange).fields;
    }

    static byte[] body(Object exchange) {
        byte[] body = ((Exchange) exchange).body;
        return body == null ? new byte[0] : body;
    }

    static Object[] end(Object exchange, boolean local) {
        Exchange asked = (Exchange) exchange;
        return new Object[] { asked.host, local ? asked.port.number : asked.from };
    }

    static void respond(Object exchange, int status, String[] fields, byte[] octets) {
        Exchange answered = (Exchange) exchange;
        if (answered.head(status, fields, octets.length)) {
            answered.octets.write(octets, 0, octets.length);
            answered.end(null);
        }
    }

    static Object stream(Object exchange, int status, String[] fields) {
        ((Exchange) exchange).head(status, fields, -1);
        return exchange;
    }

    static void write(Object exchange, byte[] octets) {
        ((Exchange) exchange).octets.write(octets, 0, octets.length);
    }

    static void finish(Object exchange) {
        ((Exchange) exchange).end(null);
    }

    static void cut(Object exchange, String report) {
        ((Exchange) exchange).cut();
    }

    // a handler that runs on another thread keeps no transport waiting here
    static void handling(Object exchange, boolean handling) {
    }

    // --- the client's end -----------------------------------------------------------------

    /** A request sent, or the text of what failed. */
    static Object start(String url, String method, String[] fields, byte[] body) {
        Object exchange = sent(url, method, fields, body, 0);
        return exchange == null ? fetch0(url, method, fields, body) : exchange;
    }

    /** start under time limits in milliseconds, 0 for none: a port here takes a request at once. */
    static Object timed(String url, String method, String[] fields, byte[] body, long connect, long reply) {
        Object exchange = sent(url, method, fields, body, reply);
        return exchange == null ? fetchTimed0(url, method, fields, body, connect, reply) : exchange;
    }

    /** The reply once all of it is in, as the status, the fields and the octets, or the text of what failed. */
    static Object reply(Object exchange) {
        return exchange instanceof Exchange ? ((Exchange) exchange).reply() : fetched0(exchange);
    }

    /** The exchange of a request to a port bound here, its server's thread started, or null. */
    private static Exchange sent(String url, String method, String[] fields, byte[] body, long limit) {
        URI uri = URI.create(url);
        if (!"http".equalsIgnoreCase(uri.getScheme())) {
            return null;
        }
        String host = numbers(uri.getHost());
        Port port = bound(uri.getPort() == -1 ? 80 : uri.getPort());
        if (port == null || !(port.host == null ? local(host) : host.equals(port.host))) {
            return null;
        }
        Exchange exchange = new Exchange(port, host, uri, method, fields, body, limit);
        port.inHand.add(exchange);
        Thread serving = new Thread(() -> HttpServing.answer(port.server, exchange, exchange), "HTTP-Dispatcher");
        serving.setDaemon(true);
        serving.start();
        return exchange;
    }

    /** What failed of a request no server of the program's takes, on a target with no transport. */
    static String unreached(String url) {
        URI uri = URI.create(url);
        if (local(numbers(uri.getHost()))) {
            return "cannot connect to " + uri.getRawAuthority();
        }
        return "no transport to " + uri.getRawAuthority()
                + ": a run of tests compiled to a plain Preview 1 module reaches its own servers alone;"
                + " compile with --component";
    }

    /** A request and its response, held by both ends. */
    private static final class Exchange {

        /** The port of the client's end of the next one. */
        private static int next = 32768;

        final Port port;

        final String host;

        final int from = next++;

        final String method;

        final String target;

        final String[] fields;

        final byte[] body;

        /** When the client gives up waiting for the head of the response, 0 for never. */
        private final long deadline;

        private int status;

        private String[] answer;

        final ByteArrayOutputStream octets = new ByteArrayOutputStream();

        private boolean over;

        private String failure;

        Exchange(Port port, String host, URI uri, String method, String[] fields, byte[] body, long limit) {
            this.port = port;
            this.host = host;
            this.method = method;
            String path = uri.getRawPath();
            String query = uri.getRawQuery();
            this.target = (path.isEmpty() ? "/" : path) + (query == null ? "" : "?" + query);
            this.body = body;
            this.deadline = limit == 0 ? 0 : System.nanoTime() + limit * 1000000L;
            ArrayList<String> all = new ArrayList<>();
            boolean named = false;
            for (int i = 0; i < fields.length; i += 2) {
                named |= fields[i].equalsIgnoreCase("User-Agent");
                all.add(fields[i]);
                all.add(fields[i + 1]);
            }
            all.add("Host");
            all.add(uri.getRawAuthority());
            if (!named) {
                all.add("User-Agent");
                all.add(agent0());
            }
            if (body != null || (!method.equals("GET") && !method.equals("HEAD") && !method.equals("DELETE"))) {
                all.add("Content-Length");
                all.add(String.valueOf(body == null ? 0 : body.length));
            }
            this.fields = all.toArray(new String[0]);
        }

        /**
         * The status and the fields of the response, with those the transport writes: the
         * date, and how long the body is, -1 for one in chunks.
         */
        synchronized boolean head(int status, String[] fields, int length) {
            if (answer != null) {
                return false;
            }
            this.status = status;
            ArrayList<String> all = new ArrayList<>();
            boolean bodiless = method.equals("HEAD");
            for (int i = 0; i < fields.length; i += 2) {
                String name = fields[i].toLowerCase(Locale.ROOT);
                if (!name.equals("date") && (bodiless || !name.equals("content-length"))) {
                    all.add(name);
                    all.add(fields[i + 1]);
                }
            }
            all.add("date");
            all.add(date(System.currentTimeMillis() / 1000L));
            if (!bodiless && status >= 200 && status != 204 && status != 304) {
                all.add(length < 0 ? "transfer-encoding" : "content-length");
                all.add(length < 0 ? "chunked" : String.valueOf(length));
            }
            answer = all.toArray(new String[0]);
            notifyAll();
            return true;
        }

        /** The response has ended, or the connection for the reason the client is given. */
        synchronized void end(String failure) {
            if (!over) {
                over = true;
                this.failure = failure;
                port.inHand.remove(this);
                notifyAll();
            }
        }

        /** The connection closed before the response had ended. */
        void cut() {
            end(answer == null ? "HTTP/1.1 header parser received no bytes"
                    : "chunked transfer encoding, state: READING_LENGTH");
        }

        synchronized Object reply() {
            boolean interrupted = false;
            while (!over) {
                long millis = 0;
                if (deadline != 0 && answer == null) {
                    long left = deadline - System.nanoTime();
                    if (left <= 0) {
                        return "request timed out";
                    }
                    millis = (left + 999999L) / 1000000L;
                }
                try {
                    wait(millis);
                }
                catch (InterruptedException late) {
                    // as where the host waits: the send goes on, and the thread is told after it
                    interrupted = true;
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
            return failure != null ? failure : new Object[] { status, answer, octets.toByteArray() };
        }

        private static String date(long seconds) {
            long day = seconds / 86400L;
            long time = seconds % 86400L;
            long[] date = Dates.civil(day);
            return DAYS[(int) ((day + 4) % 7L)] + ", " + Dates.two(date[2]) + " " + MONTHS[(int) date[1] - 1] + " "
                    + date[0] + " " + Dates.two(time / 3600) + ":" + Dates.two(time / 60 % 60) + ":"
                    + Dates.two(time % 60) + " GMT";
        }
    }

    /** What a request that names no User-Agent is sent with. */
    private static native String agent0();

    /** The request as the host's transport sends it: Http's own start0, timed0 and reply0. */
    private static native Object fetch0(String url, String method, String[] fields, byte[] body);

    private static native Object fetchTimed0(String url, String method, String[] fields, byte[] body, long connect,
            long reply);

    private static native Object fetched0(Object exchange);
}
