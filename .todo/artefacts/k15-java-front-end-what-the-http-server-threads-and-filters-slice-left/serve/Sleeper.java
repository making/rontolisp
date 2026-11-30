// Written here (.kb/java-frontend-provenance.md): when a thread main puts to sleep goes on
// under a host that starts the program for requests (wasmtime serve), against a JDK. The
// program logs the milliseconds since main began at each step; /when answers what the
// sleeper had done by then.
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

public class Sleeper {

    static final long BEGAN = System.nanoTime();

    static volatile String sleeper = "asleep";

    static long since() {
        return (System.nanoTime() - BEGAN) / 1_000_000;
    }

    public static void main(String[] args) throws IOException {
        System.out.println("| main began");
        Thread thread = new Thread(() -> {
            try {
                Thread.sleep(300);
            }
            catch (InterruptedException e) {
                return;
            }
            sleeper = "woke at " + since() + " ms";
            System.out.println("| the sleeper " + sleeper);
        });
        thread.setDaemon(true);
        thread.start();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/when", exchange -> {
            byte[] body = ("asked at " + since() + " ms, the sleeper " + sleeper).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        System.out.println("listening " + server.getAddress().getPort());
    }
}
