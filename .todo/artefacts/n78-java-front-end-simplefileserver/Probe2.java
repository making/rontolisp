// Written here (.kb/java-frontend-provenance.md): what Probe.java left of a JDK's
// SimpleFileServer -- the zone of the filter's line, what the filter does with a
// handler that throws, the attribute the file handler leaves for each kind of answer, the
// fields a server adds to a head of no body, a 404 page under a context that is not the
// root, a file's time as the file system keeps it beside the one served, and a root named
// through a link.
import com.sun.net.httpserver.Filter;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.SimpleFileServer;
import com.sun.net.httpserver.SimpleFileServer.OutputLevel;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;

public class Probe2 {

    static String ROOT = "<none>";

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
            catch (java.net.SocketException reset) {
                all.write(("<<" + reset.getMessage() + ">>").getBytes(StandardCharsets.ISO_8859_1));
            }
            return new String(all.toByteArray(), StandardCharsets.UTF_8).replace("\r", "").replace(ROOT, "<root>")
                .replaceAll("(?m)^Date: .*$", "Date: <now>");
        }
    }

    static String ask(int port, String line) throws Exception {
        return raw(port, line + " HTTP/1.1\r\nHost: probe\r\nConnection: close\r\n\r\n");
    }

    static String field(String answer, String name) {
        for (String line : answer.split("\n")) {
            if (line.toLowerCase().startsWith(name.toLowerCase() + ":")) {
                return line.substring(name.length() + 1).trim();
            }
            if (line.isEmpty()) {
                break;
            }
        }
        return null;
    }

    static String status(String answer) {
        int end = answer.indexOf('\n');
        return end < 0 ? "<" + answer + ">" : answer.substring(0, end);
    }

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory(Path.of("").toAbsolutePath(), "n78-probe2").toRealPath();
        ROOT = root.toString();
        Files.writeString(root.resolve("f.txt"), "file\n");
        Files.createDirectory(root.resolve("sub"));
        Files.writeString(root.resolve("sub/in.txt"), "in\n");
        Files.createDirectory(root.resolve("idx"));
        Files.writeString(root.resolve("idx/index.html"), "<p>i</p>\n");
        Files.writeString(root.resolve(".hid"), "h\n");

        System.out.println("--- the filter's line in the zone " + java.util.TimeZone.getDefault().getID());
        ByteArrayOutputStream zoned = new ByteArrayOutputStream();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", SimpleFileServer.createFileHandler(root)).getFilters()
            .add(SimpleFileServer.createOutputFilter(zoned, OutputLevel.INFO));
        server.start();
        ask(server.getAddress().getPort(), "GET /f.txt");
        Thread.sleep(200);
        server.stop(0);
        System.out.print(zoned.toString(StandardCharsets.UTF_8).replaceAll(":\\d\\d:\\d\\d:\\d\\d ", ":<hh:mm:ss> "));
        if (args.length > 0) {
            return;
        }

        System.out.println("--- a handler that throws, inside the output filter");
        for (OutputLevel level : new OutputLevel[] { OutputLevel.INFO, OutputLevel.VERBOSE }) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            Filter outer = new Filter() {
                public void doFilter(HttpExchange exchange, Chain chain) throws IOException {
                    try {
                        chain.doFilter(exchange);
                        System.out.println("  the filter before it saw nothing thrown");
                    }
                    catch (Throwable thrown) {
                        System.out.println("  the filter before it saw " + thrown);
                        throw thrown;
                    }
                }

                public String description() {
                    return "outer";
                }
            };
            String[] paths = { "/io", "/runtime", "/nomessage", "/error", "/headfirst" };
            HttpServer own = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            for (String path : paths) {
                var context = own.createContext(path, exchange -> {
                    switch (exchange.getRequestURI().getPath()) {
                        case "/io" -> throw new IOException("an io");
                        case "/runtime" -> throw new IllegalStateException("a runtime");
                        case "/nomessage" -> throw new IllegalStateException();
                        case "/error" -> throw new AssertionError("an error");
                        default -> {
                            exchange.sendResponseHeaders(200, 4);
                            throw new IOException("after the head");
                        }
                    }
                });
                context.getFilters().add(outer);
                context.getFilters().add(SimpleFileServer.createOutputFilter(out, level));
            }
            own.start();
            int p = own.getAddress().getPort();
            for (String path : paths) {
                System.out.println(level + " " + path + ": the client read " + status(ask(p, "GET " + path)));
            }
            Thread.sleep(200);
            own.stop(0);
            System.out.println("=== " + level);
            System.out.print(out.toString(StandardCharsets.UTF_8).replaceAll("\\[[^\\]]*\\]", "[<when>]")
                .replaceAll("(?m)^(. )?Date: .*$", "$1Date: <now>"));
        }

        System.out.println("--- the attribute the file handler leaves, each request on a context of its own");
        String[] asked = { "POST /f.txt", "GET /f.txt", "GET /sub", "GET /sub/", "GET /idx/", "GET /absent", "GET /.hid", "HEAD /f.txt",
                "GET /sub/in.txt/" };
        for (String line : asked) {
            HttpServer fresh = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            var context = fresh.createContext("/", SimpleFileServer.createFileHandler(root));
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            context.getFilters().add(SimpleFileServer.createOutputFilter(out, OutputLevel.VERBOSE));
            fresh.start();
            ask(fresh.getAddress().getPort(), line);
            Thread.sleep(100);
            fresh.stop(0);
            System.out.println(line + ": " + context.getAttributes().toString().replace(ROOT, "<root>"));
            System.out.print(out.toString(StandardCharsets.UTF_8).replace(ROOT, "<root>").replaceAll("\\[[^\\]]*\\]", "[<when>]")
                .replaceAll("(?m)^(. )?Date: .*$", "$1Date: <now>").replaceAll("(?m)^(. )?Last-modified: .*$", "$1Last-modified: <then>"));
        }

        System.out.println("--- the fields a server adds to a head of no body");
        HttpServer heads = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        for (int code : new int[] { 200, 301, 404, 405, 204, 304, 101 }) {
            heads.createContext("/" + code, exchange -> {
                exchange.sendResponseHeaders(code, -1);
                System.out.println(code + " of -1: " + exchange.getResponseHeaders());
                exchange.close();
            });
        }
        heads.createContext("/len0", exchange -> {
            exchange.getResponseHeaders().set("Content-length", "9");
            exchange.sendResponseHeaders(200, -1);
            System.out.println("200 of -1 with a Content-length of its own: " + exchange.getResponseHeaders());
            exchange.close();
        });
        heads.start();
        for (String path : new String[] { "/200", "/301", "/404", "/405", "/204", "/304", "/len0" }) {
            String answer = ask(heads.getAddress().getPort(), "GET " + path);
            System.out.println("  the client read " + answer.replace("\n", "|"));
        }
        heads.stop(0);

        System.out.println("--- a context that is not the root");
        HttpServer under = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        under.createContext("/files", SimpleFileServer.createFileHandler(root));
        under.createContext("/deep/er/", SimpleFileServer.createFileHandler(root));
        under.start();
        for (String line : new String[] { "GET /files/absent", "GET /filesabsent", "GET /files/sub/", "GET /deep/er/sub?x",
                "GET /deep/er/f.txt", "GET /deep/er", "GET /deep/er/", "GET /files//f.txt", "GET /files/.hid", "GET /files/../f.txt" }) {
            String answer = ask(under.getAddress().getPort(), line);
            int p = answer.indexOf("<p>");
            int h = answer.indexOf("<h1>");
            System.out.println(line + " -> " + status(answer) + " " + field(answer, "Location") + " "
                    + (p < 0 ? "" : answer.substring(p, answer.indexOf("</p>"))) + (h < 0 ? "" : answer.substring(h, answer.indexOf("</h1>"))));
        }
        under.stop(0);

        System.out.println("--- a file's time as the file system keeps it, and as it is served (" + ROOT.startsWith("/tmp") + ")");
        HttpServer timed = SimpleFileServer.createFileServer(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), root,
                OutputLevel.NONE);
        timed.start();
        String[] times = { "0", "-1", "-500", "-1000", "-1001", "999", "1500", "-86400001", "-2208988800000", "-12219292800001",
                "-62135596800000", "-62135596800001", "253402300799000", "253402300800000", "1000000000999" };
        for (String millis : times) {
            Path file = root.resolve("t" + millis + ".txt");
            Files.writeString(file, "x");
            Files.setLastModifiedTime(file, FileTime.fromMillis(Long.parseLong(millis)));
            FileTime kept = Files.getLastModifiedTime(file);
            System.out.println(millis + ": kept " + kept + " (" + kept.toMillis() + " ms) served "
                    + field(ask(timed.getAddress().getPort(), "HEAD /t" + millis + ".txt"), "Last-modified"));
        }
        timed.stop(0);

        System.out.println("--- a root named through a link");
        Path link = root.resolveSibling(root.getFileName() + "-link");
        Files.createSymbolicLink(link, root);
        try {
            HttpServer linked = SimpleFileServer.createFileServer(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), link,
                    OutputLevel.NONE);
            linked.start();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            linked.createContext("/v", SimpleFileServer.createFileHandler(link)).getFilters()
                .add(SimpleFileServer.createOutputFilter(out, OutputLevel.VERBOSE));
            for (String line : new String[] { "GET /f.txt", "GET /sub/", "GET /v/f.txt" }) {
                System.out.println(line + " -> " + status(ask(linked.getAddress().getPort(), line)));
            }
            Thread.sleep(100);
            linked.stop(0);
            for (String text : out.toString(StandardCharsets.UTF_8).split("\n")) {
                if (text.startsWith("Resource")) {
                    System.out.println(text.replace(ROOT, "<root>"));
                }
            }
        }
        finally {
            Files.delete(link);
        }
    }
}
