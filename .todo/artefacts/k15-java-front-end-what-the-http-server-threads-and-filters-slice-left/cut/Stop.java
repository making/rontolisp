// Written here (.kb/java-frontend-provenance.md): how long a JDK's HttpServer.stop(3) takes
// while a handler still runs whose exchange is closed, while one runs with its exchange
// open, with an exchange open whose handler returned, and once a handler threw after a
// head in chunks (its connection closed with no last chunk) or before any head.
import com.sun.net.httpserver.HttpServer;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public class Stop {

    public static void main(String[] args) throws Exception {
        for (String how : new String[] { "closed-then-running", "open-and-running", "open-and-returned",
                "thrown-after-the-head", "thrown-before-a-head" }) {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(Executors.newCachedThreadPool());
            CountDownLatch entered = new CountDownLatch(1);
            CountDownLatch never = new CountDownLatch(1);
            server.createContext("/", exchange -> {
                if (how.equals("thrown-after-the-head")) {
                    exchange.sendResponseHeaders(200, 0);
                    exchange.getResponseBody().write('x');
                    exchange.getResponseBody().flush();
                    entered.countDown();
                    throw new java.io.IOException("after the head");
                }
                if (how.equals("thrown-before-a-head")) {
                    entered.countDown();
                    throw new java.io.IOException("before a head");
                }
                if (how.equals("closed-then-running")) {
                    exchange.sendResponseHeaders(204, -1);
                    exchange.close();
                }
                entered.countDown();
                if (!how.equals("open-and-returned")) {
                    try {
                        never.await(10, TimeUnit.SECONDS);
                    }
                    catch (InterruptedException e) {
                        System.out.println("  the handler interrupted");
                    }
                }
            });
            server.start();
            Socket socket = new Socket("127.0.0.1", server.getAddress().getPort());
            OutputStream out = socket.getOutputStream();
            out.write("GET / HTTP/1.1\r\nHost: probe\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            out.flush();
            entered.await();
            Thread.sleep(200);
            long before = System.nanoTime();
            server.stop(3);
            long millis = (System.nanoTime() - before) / 1_000_000;
            InputStream in = socket.getInputStream();
            socket.setSoTimeout(1000);
            StringBuilder got = new StringBuilder();
            try {
                int b;
                while ((b = in.read()) >= 0) {
                    got.append((char) b);
                }
            }
            catch (java.io.IOException e) {
                got.append("<" + e.getClass().getSimpleName() + ">");
            }
            String first = got.toString().split("\r\n", 2)[0];
            System.out.println(how + ": stop(3) took " + (millis / 100) * 100 + " ms (to the 100 ms below); the client read ["
                    + first + "]");
            never.countDown();
            socket.close();
        }
        System.exit(0);
    }
}
