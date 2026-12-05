// Written here (.kb/java-frontend-provenance.md): what Probe2.java left of a JDK's
// SimpleFileServer -- a root named through a link under each context, the fields a server
// adds to the head of a HEAD request and of an HTTP/1.0 one, the filter's line for a peer
// of sixteen octets, and how often the filter flushes its stream.
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.SimpleFileServer;
import com.sun.net.httpserver.SimpleFileServer.OutputLevel;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public class Probe3 {

    static String ROOT = "<none>";

    static String raw(InetAddress host, int port, String request) throws Exception {
        try (Socket socket = new Socket(host, port)) {
            socket.setSoTimeout(3000);
            OutputStream out = socket.getOutputStream();
            out.write(request.getBytes(StandardCharsets.ISO_8859_1));
            out.flush();
            InputStream in = socket.getInputStream();
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            try {
                in.transferTo(all);
            }
            catch (java.net.SocketTimeoutException open) {
                all.write("<<still open>>".getBytes(StandardCharsets.ISO_8859_1));
            }
            return new String(all.toByteArray(), StandardCharsets.UTF_8).replace("\r", "").replace(ROOT, "<root>")
                .replaceAll("(?m)^Date: .*$", "Date: <now>");
        }
    }

    static String ask(int port, String line) throws Exception {
        return raw(InetAddress.getLoopbackAddress(), port, line + " HTTP/1.1\r\nHost: probe\r\nConnection: close\r\n\r\n");
    }

    static String status(String answer) {
        int end = answer.indexOf('\n');
        return end < 0 ? "<" + answer + ">" : answer.substring(0, end);
    }

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory(Path.of("").toAbsolutePath(), "n78-probe3").toRealPath();
        ROOT = root.toString();
        Files.writeString(root.resolve("f.txt"), "file\n");
        Files.createDirectory(root.resolve("sub"));
        Files.writeString(root.resolve("sub/in.txt"), "in\n");
        Path link = root.resolveSibling(root.getFileName() + "-link");
        Files.createSymbolicLink(link, root);

        System.out.println("--- a root named through a link, under each context");
        for (Path given : new Path[] { root, link }) {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            for (String context : new String[] { "/", "/v", "/w/" }) {
                server.createContext(context, SimpleFileServer.createFileHandler(given)).getFilters()
                    .add(SimpleFileServer.createOutputFilter(out, OutputLevel.VERBOSE));
            }
            server.start();
            StringBuilder line = new StringBuilder(given == root ? "the root itself:" : "a link to it:");
            for (String path : new String[] { "/f.txt", "/sub/in.txt", "/sub/", "/", "/v/f.txt", "/v/sub/in.txt", "/v/sub/", "/v/",
                    "/w/f.txt", "/w/sub/" }) {
                line.append(' ').append(path).append(' ').append(status(ask(server.getAddress().getPort(), "GET " + path)).substring(9, 12));
            }
            Thread.sleep(100);
            server.stop(0);
            System.out.println(line);
            for (String text : out.toString(StandardCharsets.UTF_8).split("\n")) {
                if (text.startsWith("Resource") || text.startsWith("127")) {
                    System.out.println("  " + text.replace(ROOT, "<root>").replaceAll("\\[[^\\]]*\\]", "[<when>]"));
                }
            }
        }
        Files.delete(link);

        System.out.println("--- the fields a server adds to a HEAD's head, and to an HTTP/1.0 one");
        HttpServer heads = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        heads.createContext("/own-length", exchange -> {
            exchange.getResponseHeaders().set("Content-length", "9");
            exchange.sendResponseHeaders(200, -1);
            System.out.println("  fields: " + exchange.getResponseHeaders());
            exchange.close();
        });
        heads.createContext("/told", exchange -> {
            exchange.sendResponseHeaders(200, 9);
            System.out.println("  fields: " + exchange.getResponseHeaders());
            exchange.close();
        });
        heads.createContext("/none", exchange -> {
            exchange.sendResponseHeaders(404, -1);
            System.out.println("  fields: " + exchange.getResponseHeaders());
            exchange.close();
        });
        heads.createContext("/chunked", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            System.out.println("  fields: " + exchange.getResponseHeaders());
            exchange.close();
        });
        heads.start();
        int port = heads.getAddress().getPort();
        for (String request : new String[] { "HEAD /own-length HTTP/1.1\r\nHost: p\r\nConnection: close\r\n\r\n",
                "HEAD /told HTTP/1.1\r\nHost: p\r\nConnection: close\r\n\r\n", "HEAD /none HTTP/1.1\r\nHost: p\r\nConnection: close\r\n\r\n",
                "HEAD /chunked HTTP/1.1\r\nHost: p\r\nConnection: close\r\n\r\n", "GET /told HTTP/1.0\r\nHost: p\r\n\r\n",
                "GET /none HTTP/1.0\r\nHost: p\r\nConnection: keep-alive\r\n\r\n", "GET /chunked HTTP/1.0\r\nHost: p\r\n\r\n",
                "GET /none HTTP/1.1\r\nHost: p\r\nConnection: close\r\n\r\n", "GET /none HTTP/1.1\r\nHost: p\r\nConnection: keep-alive\r\n\r\n" }) {
            System.out.println(request.substring(0, request.indexOf('\r')) + " " + request.contains("keep-alive"));
            System.out.println("  the client read " + raw(InetAddress.getLoopbackAddress(), port, request).replace("\n", "|"));
        }
        heads.stop(0);
        Thread.sleep(100);

        System.out.println("--- the filter's line for a peer of sixteen octets");
        ByteArrayOutputStream six = new ByteArrayOutputStream();
        HttpServer v6 = HttpServer.create(new InetSocketAddress(InetAddress.getByName("::1"), 0), 0);
        v6.createContext("/", SimpleFileServer.createFileHandler(root)).getFilters()
            .add(SimpleFileServer.createOutputFilter(six, OutputLevel.INFO));
        v6.start();
        raw(InetAddress.getByName("::1"), v6.getAddress().getPort(), "GET /f.txt HTTP/1.1\r\nHost: p\r\nConnection: close\r\n\r\n");
        Thread.sleep(100);
        v6.stop(0);
        System.out.print(six.toString(StandardCharsets.UTF_8).replaceAll("\\[[^\\]]*\\]", "[<when>]"));

        System.out.println("--- how the filter writes to its stream");
        StringBuilder calls = new StringBuilder();
        OutputStream counting = new OutputStream() {
            public void write(int b) {
                calls.append("1");
            }

            public void write(byte[] b, int off, int len) {
                calls.append("[" + len + "]");
            }

            public void flush() {
                calls.append("F");
            }

            public void close() {
                calls.append("C");
            }
        };
        HttpServer counted = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        counted.createContext("/", SimpleFileServer.createFileHandler(root)).getFilters()
            .add(SimpleFileServer.createOutputFilter(counting, OutputLevel.VERBOSE));
        counted.start();
        ask(counted.getAddress().getPort(), "GET /f.txt");
        Thread.sleep(100);
        counted.stop(0);
        System.out.println("VERBOSE, one request: " + calls);
    }
}
