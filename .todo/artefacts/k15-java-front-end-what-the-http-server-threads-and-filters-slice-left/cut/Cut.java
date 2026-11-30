// Written here (.kb/java-frontend-provenance.md): what a JDK's com.sun.net.httpserver puts
// on the wire when a body in chunks ends, by each way a program can end it -- from the
// handler's thread and from another thread once the handler returned. A raw client reads
// the bytes until the connection closes or 2 s pass.
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public class Cut {

    interface Step {
        void run(HttpExchange exchange) throws Exception;
    }

    static final ExecutorService OTHER = Executors.newCachedThreadPool();

    // the head and one chunk, flushed
    static void begin(HttpExchange exchange) throws IOException {
        exchange.sendResponseHeaders(200, 0);
        OutputStream out = exchange.getResponseBody();
        out.write("sent".getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    // the handler returns at once; another thread sends the head and a chunk, then ends
    static void later(HttpServer server, String path, Step end) {
        server.createContext(path, exchange -> OTHER.execute(() -> {
            try {
                Thread.sleep(100);
                begin(exchange);
                end.run(exchange);
            }
            catch (Exception e) {
                System.out.println("  (" + path + " on the other thread: " + e + ")");
            }
        }));
    }

    public static void main(String[] args) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        // on the handler's thread
        server.createContext("/handler-closes", exchange -> {
            begin(exchange);
            exchange.close();
        });
        server.createContext("/handler-throws-runtime", exchange -> {
            begin(exchange);
            throw new IllegalStateException("after the head");
        });
        server.createContext("/handler-throws-io", exchange -> {
            begin(exchange);
            throw new IOException("after the head");
        });
        server.createContext("/handler-returns-open", exchange -> begin(exchange));
        // the handler waits while another thread writes, then throws
        server.createContext("/handler-waits-then-throws", exchange -> {
            CountDownLatch written = new CountDownLatch(1);
            OTHER.execute(() -> {
                try {
                    begin(exchange);
                }
                catch (IOException e) {
                    System.out.println("  (the writer: " + e + ")");
                }
                written.countDown();
            });
            try {
                written.await();
            }
            catch (InterruptedException e) {
                throw new IOException(e);
            }
            throw new IllegalStateException("cut by the handler's thread");
        });
        // the handler waits while another thread writes and closes, then throws
        server.createContext("/handler-throws-after-a-close", exchange -> {
            CountDownLatch written = new CountDownLatch(1);
            OTHER.execute(() -> {
                try {
                    begin(exchange);
                    exchange.close();
                }
                catch (IOException e) {
                    System.out.println("  (the writer: " + e + ")");
                }
                written.countDown();
            });
            try {
                written.await();
            }
            catch (InterruptedException e) {
                throw new IOException(e);
            }
            throw new IllegalStateException("thrown once the body ended");
        });
        // on another thread, after the handler returned
        later(server, "/other-closes", HttpExchange::close);
        later(server, "/other-closes-the-body", exchange -> exchange.getResponseBody().close());
        later(server, "/other-closes-the-request-body", exchange -> exchange.getRequestBody().close());
        later(server, "/other-throws", exchange -> {
            throw new IllegalStateException("on the other thread");
        });
        // a filter's stream whose close does not close what it wraps, then the exchange closed
        server.createContext("/wrapped-close-kept", exchange -> {
            exchange.setStreams(null, new FilterOutputStream(exchange.getResponseBody()) {
                public void write(byte[] b, int off, int len) throws IOException {
                    out.write(b, off, len);
                }

                public void close() throws IOException {
                    out.flush();
                }
            });
            OTHER.execute(() -> {
                try {
                    Thread.sleep(100);
                    begin(exchange);
                    exchange.close();
                }
                catch (Exception e) {
                    System.out.println("  (the other thread: " + e + ")");
                }
            });
        });
        server.start();
        int port = server.getAddress().getPort();
        for (String path : new String[] { "/handler-closes", "/handler-throws-runtime", "/handler-throws-io",
                "/handler-returns-open", "/handler-waits-then-throws", "/handler-throws-after-a-close",
                "/other-closes", "/other-closes-the-body", "/other-closes-the-request-body", "/other-throws",
                "/wrapped-close-kept" }) {
            System.out.println(path);
            ask(port, path);
        }
        server.stop(0);
        OTHER.shutdownNow();
        System.exit(0);
    }

    // one request on a connection kept alive, then a second on the same connection where
    // the first ended whole
    static void ask(int port, String path) throws Exception {
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(2000);
            OutputStream out = socket.getOutputStream();
            out.write(("GET " + path + " HTTP/1.1\r\nHost: probe\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            out.flush();
            InputStream in = socket.getInputStream();
            StringBuilder got = new StringBuilder();
            String end;
            long start = System.nanoTime();
            try {
                int b;
                while ((b = in.read()) >= 0) {
                    got.append((char) b);
                    if (got.toString().endsWith("\r\n0\r\n\r\n")) {
                        break;
                    }
                }
                end = b < 0 ? "closed" : "last chunk";
            }
            catch (SocketTimeoutException e) {
                end = "timed out";
            }
            catch (IOException e) {
                end = e.toString();
            }
            long millis = (System.nanoTime() - start) / 1_000_000;
            String text = got.toString().replace("\r", "\\r").replace("\n", "\\n\n    ");
            // the date varies
            text = text.replaceAll("Date: [^\\\\]*", "Date: (a date)");
            System.out.println("  bytes:\n    " + text);
            System.out.println("  end: " + end + (millis >= 1900 ? " (after " + (millis / 1000) + " s)" : ""));
            if (end.equals("last chunk")) {
                out.write(("GET /handler-closes HTTP/1.1\r\nHost: probe\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                out.flush();
                StringBuilder again = new StringBuilder();
                try {
                    int b;
                    while ((b = in.read()) >= 0) {
                        again.append((char) b);
                        if (again.toString().endsWith("\r\n0\r\n\r\n")) {
                            break;
                        }
                    }
                    System.out.println("  the connection serves a second request: "
                            + again.toString().startsWith("HTTP/1.1 200"));
                }
                catch (IOException e) {
                    System.out.println("  a second request on the connection: " + e);
                }
            }
        }
    }
}
