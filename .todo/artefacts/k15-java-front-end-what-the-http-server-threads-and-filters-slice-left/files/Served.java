// Written here (.kb/java-frontend-provenance.md): what a JDK's SimpleFileServer answers,
// read off raw sockets -- the head and the body of each request against a directory this
// program makes, the refusals of its three factories, and the lines of its output filter.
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
import java.nio.file.attribute.FileTime;
import java.util.concurrent.Callable;

public class Served {

    static String ROOT = "<none>";

    static String attempt(Callable<Object> body) {
        try {
            return String.valueOf(body.call()).replace(ROOT, "<root>");
        }
        catch (Throwable thrown) {
            return thrown.toString().replace(ROOT, "<root>");
        }
    }

    static String raw(int port, String request) throws Exception {
        try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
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
            byte[] octets = all.toByteArray();
            // a body that is no text is shown in hex, so that this output stays one
            int body = new String(octets, StandardCharsets.ISO_8859_1).indexOf("\r\n\r\n") + 4;
            for (int i = Math.max(body, 4); i < octets.length; i++) {
                if (octets[i] >= 0 && octets[i] < 9) {
                    return new String(octets, 0, body, StandardCharsets.UTF_8) + "<" + (octets.length - body) + " octets: "
                            + java.util.HexFormat.of().formatHex(octets, body, octets.length) + ">\n";
                }
            }
            return new String(octets, StandardCharsets.UTF_8);
        }
    }

    static void show(int port, String line, String... fields) throws Exception {
        StringBuilder request = new StringBuilder(line).append(" HTTP/1.1\r\nHost: probe\r\nConnection: close\r\n");
        for (String field : fields) {
            request.append(field).append("\r\n");
        }
        request.append("\r\n");
        String answer = raw(port, request.toString());
        System.out.println("=== " + line + (fields.length == 0 ? "" : " " + String.join(" | ", fields)));
        // the date moves: its value is left out
        System.out.println(answer.replaceAll("(?m)^Date: .*$", "Date: <now>").replace("\r", "").replace(ROOT, "<root>"));
    }

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("k15-files").toRealPath();
        ROOT = root.toString();
        Files.writeString(root.resolve("plain.txt"), "plain text\n");
        Files.writeString(root.resolve("page.html"), "<p>page</p>\n");
        Files.writeString(root.resolve("data.json"), "{}\n");
        Files.writeString(root.resolve("style.css"), "p {}\n");
        Files.writeString(root.resolve("code.js"), "1\n");
        Files.write(root.resolve("image.png"), new byte[] { (byte) 0x89, 'P', 'N', 'G' });
        Files.write(root.resolve("octets.bin"), new byte[] { 0, 1, 2, (byte) 0xff });
        Files.writeString(root.resolve("noextension"), "bare\n");
        Files.writeString(root.resolve("odd.zzz"), "odd\n");
        Files.writeString(root.resolve("empty.txt"), "");
        Files.writeString(root.resolve(".hidden"), "hidden\n");
        Files.writeString(root.resolve("a b&<c>.txt"), "spaced\n");
        Files.writeString(root.resolve("é.txt"), "accent\n");
        Files.createDirectory(root.resolve("sub"));
        Files.writeString(root.resolve("sub/inner.txt"), "inner\n");
        Files.createDirectory(root.resolve("indexed"));
        Files.writeString(root.resolve("indexed/index.html"), "<p>index html</p>\n");
        Files.writeString(root.resolve("indexed/index.htm"), "<p>index htm</p>\n");
        Files.createDirectory(root.resolve("htm"));
        Files.writeString(root.resolve("htm/index.htm"), "<p>only htm</p>\n");
        Files.createDirectory(root.resolve("vide"));
        Files.createDirectory(root.resolve(".dot"));
        Files.writeString(root.resolve(".dot/in.txt"), "in a hidden directory\n");
        Files.createSymbolicLink(root.resolve("link.txt"), root.resolve("plain.txt"));
        Files.createSymbolicLink(root.resolve("linked"), root.resolve("sub"));
        FileTime then = FileTime.fromMillis(1_000_000_000_000L);
        for (String name : new String[] { "plain.txt", "page.html", "sub", "indexed/index.html", "indexed" }) {
            Files.setLastModifiedTime(root.resolve(name), then);
        }

        System.out.println("--- the factories' refusals");
        Path relative = Path.of("relative");
        System.out.println("handler of a relative path: " + attempt(() -> SimpleFileServer.createFileHandler(relative)));
        System.out.println("handler of null: " + attempt(() -> SimpleFileServer.createFileHandler(null)));
        System.out.println("handler of a file: " + attempt(() -> SimpleFileServer.createFileHandler(root.resolve("plain.txt"))));
        System.out.println("handler of nothing there: " + attempt(() -> SimpleFileServer.createFileHandler(root.resolve("absent"))));
        System.out.println("handler of a directory: " + attempt(() -> SimpleFileServer.createFileHandler(root).getClass().getName().startsWith("sun.") ? "a class of the JDK's" : "another class"));
        System.out.println("server of a null address: " + attempt(() -> SimpleFileServer.createFileServer(null, root, OutputLevel.NONE)));
        System.out.println("server of a null level: " + attempt(() -> SimpleFileServer.createFileServer(new InetSocketAddress(0), root, null)));
        System.out.println("server of a relative path: " + attempt(() -> SimpleFileServer.createFileServer(new InetSocketAddress(0), relative, OutputLevel.NONE)));
        System.out.println("filter of a null stream: " + attempt(() -> SimpleFileServer.createOutputFilter(null, OutputLevel.INFO)));
        System.out.println("filter of a null level: " + attempt(() -> SimpleFileServer.createOutputFilter(System.out, null)));
        System.out.println("filter of NONE: " + attempt(() -> SimpleFileServer.createOutputFilter(System.out, OutputLevel.NONE)));
        System.out.println("filter of INFO describes itself: " + attempt(() -> SimpleFileServer.createOutputFilter(System.out, OutputLevel.INFO).description()));
        System.out.println("filter of VERBOSE describes itself: " + attempt(() -> SimpleFileServer.createOutputFilter(System.out, OutputLevel.VERBOSE).description()));
        System.out.println("levels: " + java.util.Arrays.toString(OutputLevel.values()));

        HttpServer server = SimpleFileServer.createFileServer(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), root,
                OutputLevel.NONE);
        System.out.println("server before start: address " + (server.getAddress().getPort() > 0) + " executor " + server.getExecutor());
        server.start();
        int port = server.getAddress().getPort();
        System.out.println("--- the answers");
        show(port, "GET /plain.txt");
        show(port, "HEAD /plain.txt");
        show(port, "GET /page.html");
        show(port, "GET /data.json");
        show(port, "GET /style.css");
        show(port, "GET /code.js");
        show(port, "GET /image.png");
        show(port, "GET /octets.bin");
        show(port, "GET /noextension");
        show(port, "GET /odd.zzz");
        show(port, "GET /empty.txt");
        show(port, "GET /.hidden");
        show(port, "GET /.dot/in.txt");
        show(port, "GET /.dot/");
        show(port, "GET /link.txt");
        show(port, "GET /linked/inner.txt");
        show(port, "GET /a%20b&%3Cc%3E.txt");
        show(port, "GET /%C3%A9.txt");
        show(port, "GET /absent.txt");
        show(port, "HEAD /absent.txt");
        show(port, "GET /sub");
        show(port, "GET /sub?q=1");
        show(port, "GET /sub/");
        show(port, "HEAD /sub/");
        show(port, "GET /sub/inner.txt");
        show(port, "GET /indexed/");
        show(port, "GET /indexed");
        show(port, "GET /htm/");
        show(port, "GET /vide/");
        show(port, "GET /");
        show(port, "HEAD /");
        show(port, "GET /plain.txt?q=1");
        show(port, "GET /plain.txt/");
        show(port, "GET /../plain.txt");
        show(port, "GET /sub/../plain.txt");
        show(port, "GET /sub/%2e%2e/plain.txt");
        show(port, "GET /%2e%2e/plain.txt");
        show(port, "GET /./plain.txt");
        show(port, "GET //plain.txt");
        show(port, "GET /sub//inner.txt");
        show(port, "POST /plain.txt", "Content-Length: 0");
        show(port, "PUT /plain.txt", "Content-Length: 0");
        show(port, "DELETE /plain.txt");
        show(port, "OPTIONS /plain.txt");
        show(port, "TRACE /plain.txt");
        show(port, "GET /plain.txt", "If-Modified-Since: Sun, 09 Sep 2001 01:46:40 GMT");
        show(port, "GET /plain.txt", "If-Modified-Since: Sun, 09 Sep 2001 01:46:39 GMT");
        show(port, "GET /plain.txt", "If-Modified-Since: Mon, 10 Sep 2001 01:46:40 GMT");
        show(port, "GET /plain.txt", "If-Modified-Since: nonsense");
        show(port, "GET /plain.txt", "If-None-Match: *");
        show(port, "GET /plain.txt", "Range: bytes=0-3");
        show(port, "GET /sub/", "If-Modified-Since: Mon, 10 Sep 2001 01:46:40 GMT");
        server.stop(0);

        System.out.println("--- the output filter's lines");
        for (OutputLevel level : new OutputLevel[] { OutputLevel.INFO, OutputLevel.VERBOSE }) {
            ByteArrayOutputStream lines = new ByteArrayOutputStream();
            HttpServer logged = SimpleFileServer.createFileServer(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0),
                    root, level);
            // the server's own filter writes to the standard output: a second, to a stream read here
            logged.stop(0);
            HttpServer own = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            own.createContext("/", SimpleFileServer.createFileHandler(root)).getFilters()
                .add(SimpleFileServer.createOutputFilter(lines, level));
            own.start();
            int logging = own.getAddress().getPort();
            raw(logging, "GET /plain.txt?q=1 HTTP/1.1\r\nHost: probe\r\nX-A: 1\r\nx-a: 2\r\nConnection: close\r\n\r\n");
            raw(logging, "GET /absent HTTP/1.1\r\nHost: probe\r\nConnection: close\r\n\r\n");
            raw(logging, "POST /plain.txt HTTP/1.1\r\nHost: probe\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
            raw(logging, "HEAD /sub/ HTTP/1.1\r\nHost: probe\r\nConnection: close\r\n\r\n");
            Thread.sleep(300);
            own.stop(0);
            System.out.println("=== " + level);
            System.out.println(lines.toString(StandardCharsets.UTF_8)
                .replace(root.toString(), "<root>")
                .replaceAll("\\[\\d\\d/\\w+/\\d{4}:\\d\\d:\\d\\d:\\d\\d [+-]\\d{4}\\]", "[<when>]")
                .replaceAll("(?m)^(. )?Date: .*$", "$1Date: <now>")
                .replaceAll("127\\.0\\.0\\.1:\\d+", "127.0.0.1:<port>"));
        }
    }
}
