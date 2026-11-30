// Written here (.kb/java-frontend-provenance.md): once a handler threw after a head in
// chunks -- its connection closed with no last chunk --, what closing its exchange from
// another thread sends, and whether a JDK's stop(3) still waits for that exchange; and the
// same close made by the server's executor as soon as the task it was handed returned.
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

public class Closed {

    static volatile ThreadLocal<HttpExchange> THROWN_HERE;

    public static void main(String[] args) throws Exception {
        for (String how : new String[] { "left", "closed-after-the-throw", "body-closed-after-the-throw",
                "closed-by-the-executor-once-its-task-returned" }) {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            AtomicReference<HttpExchange> held = new AtomicReference<>();
            java.util.concurrent.ExecutorService pool = Executors.newCachedThreadPool();
            if (how.startsWith("closed-by-the-executor")) {
                ThreadLocal<HttpExchange> thrownHere = new ThreadLocal<>();
                THROWN_HERE = thrownHere;
                server.setExecutor(task -> pool.execute(() -> {
                    try {
                        task.run();
                    }
                    finally {
                        HttpExchange exchange = thrownHere.get();
                        if (exchange != null) {
                            thrownHere.remove();
                            exchange.close();
                        }
                    }
                }));
            }
            else {
                THROWN_HERE = null;
                server.setExecutor(pool);
            }
            CountDownLatch thrown = new CountDownLatch(1);
            server.createContext("/", exchange -> {
                held.set(exchange);
                exchange.sendResponseHeaders(200, 0);
                exchange.getResponseBody().write("sent".getBytes(StandardCharsets.UTF_8));
                exchange.getResponseBody().flush();
                if (THROWN_HERE != null) {
                    THROWN_HERE.set(exchange);
                }
                thrown.countDown();
                throw new IOException("after the head");
            });
            server.start();
            Socket socket = new Socket("127.0.0.1", server.getAddress().getPort());
            OutputStream out = socket.getOutputStream();
            out.write("GET / HTTP/1.1\r\nHost: probe\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            out.flush();
            thrown.await();
            Thread.sleep(300);
            String closing = "nothing";
            try {
                if (how.equals("closed-after-the-throw")) {
                    held.get().close();
                    closing = "close() returned";
                }
                else if (how.equals("body-closed-after-the-throw")) {
                    held.get().getResponseBody().close();
                    closing = "the body's close() returned";
                }
            }
            catch (IOException | RuntimeException e) {
                closing = e.toString();
            }
            socket.setSoTimeout(1000);
            InputStream in = socket.getInputStream();
            StringBuilder got = new StringBuilder();
            String end;
            try {
                int b;
                while ((b = in.read()) >= 0) {
                    got.append((char) b);
                }
                end = "closed";
            }
            catch (IOException e) {
                end = e.getClass().getSimpleName();
            }
            long before = System.nanoTime();
            server.stop(3);
            long millis = (System.nanoTime() - before) / 1_000_000;
            String body = got.toString();
            System.out.println(how + ": " + closing + "; the client read " + body.length() + " bytes ending ["
                    + body.substring(Math.max(0, body.length() - 9)).replace("\r", "\\r").replace("\n", "\\n") + "], "
                    + end + "; stop(3) took " + (millis / 100) * 100 + " ms");
            socket.close();
        }
        System.exit(0);
    }
}
