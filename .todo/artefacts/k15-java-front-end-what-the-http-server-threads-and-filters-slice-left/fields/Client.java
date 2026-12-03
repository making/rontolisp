// Written here (.kb/java-frontend-provenance.md): the lines a JDK's HttpClient sends for a
// field its builder was given twice, under two spellings of the name and under one, read
// off a raw socket.
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

public class Client {

    public static void main(String[] args) throws Exception {
        try (ServerSocket listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
                HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
            Thread server = new Thread(() -> {
                try {
                    for (int i = 0; i < 2; i++) {
                        try (Socket socket = listener.accept()) {
                            InputStream in = socket.getInputStream();
                            StringBuilder head = new StringBuilder();
                            while (head.indexOf("\r\n\r\n") < 0) {
                                head.append((char) in.read());
                            }
                            for (String line : head.toString().split("\r\n")) {
                                if (line.toLowerCase().startsWith("x-")) {
                                    System.out.println("request " + i + ": " + line);
                                }
                            }
                            OutputStream out = socket.getOutputStream();
                            out.write("HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                            out.flush();
                        }
                    }
                }
                catch (Exception failed) {
                    System.out.println(failed);
                }
            });
            server.start();
            URI uri = URI.create("http://127.0.0.1:" + listener.getLocalPort() + "/");
            client.send(HttpRequest.newBuilder(uri).header("X-Probe", "p1").header("x-probe", "p2").header("X-B", "a, b")
                .build(), HttpResponse.BodyHandlers.discarding());
            client.send(HttpRequest.newBuilder(uri).header("X-Probe", "p1").header("X-Probe", "p2").build(),
                    HttpResponse.BodyHandlers.discarding());
            server.join();
        }
    }
}
