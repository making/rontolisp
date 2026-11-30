// Written here (.kb/java-frontend-provenance.md): what a JDK's HttpExchange answers for a
// request field sent more than once, against one sent once with a comma in its value.
import com.sun.net.httpserver.HttpServer;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

public class Twice {

    public static void main(String[] args) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String seen = "x-a " + exchange.getRequestHeaders().get("x-a") + " (" + exchange.getRequestHeaders().get("x-a").size()
                    + " values), first " + exchange.getRequestHeaders().getFirst("X-A") + "; x-b "
                    + exchange.getRequestHeaders().get("X-B") + " (" + exchange.getRequestHeaders().get("X-B").size()
                    + " value); cookie " + exchange.getRequestHeaders().get("Cookie") + "; keys "
                    + new java.util.TreeSet<>(exchange.getRequestHeaders().keySet());
            byte[] body = seen.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        try (Socket socket = new Socket("127.0.0.1", server.getAddress().getPort())) {
            OutputStream out = socket.getOutputStream();
            out.write(("GET / HTTP/1.1\r\nHost: probe\r\nX-A: 1\r\nX-B: a, b\r\nx-a: 2\r\nCookie: c=1\r\n"
                    + "Cookie: d=2\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            out.flush();
            InputStream in = socket.getInputStream();
            String reply = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            System.out.println(reply.substring(reply.indexOf("\r\n\r\n") + 4));
        }
        server.stop(0);
    }
}
