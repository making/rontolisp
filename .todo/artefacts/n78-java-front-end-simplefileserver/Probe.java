// Written here (.kb/java-frontend-provenance.md): what k15's probes of a JDK's
// SimpleFileServer left -- the factories' order of refusals and the text of a path they
// name, the characters a listing encodes in an href and escapes in its text, a 404
// page's path of every character, a redirect's Location of an encoded path and query,
// the time of an index file, where the filter of a server made with a level writes,
// the filter's lines in another zone, of a handler of a program's own and of one that
// throws, and what an exchange's response fields hold once its head was sent.
import com.sun.net.httpserver.Filter;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.SimpleFileServer;
import com.sun.net.httpserver.SimpleFileServer.OutputLevel;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.concurrent.Callable;

public class Probe {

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
            in.transferTo(all);
            return new String(all.toByteArray(), StandardCharsets.UTF_8).replace("\r", "").replace(ROOT, "<root>");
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
        return answer.substring(0, answer.indexOf('\n'));
    }

    static String between(String text, String from, String to) {
        int at = text.indexOf(from);
        return at < 0 ? "<none>" : text.substring(at + from.length(), text.indexOf(to, at + from.length()));
    }

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("n78-probe").toRealPath();
        ROOT = root.toString();
        Path cwd = Path.of("").toAbsolutePath();

        System.out.println("--- the factories' refusals, their order and the path they name");
        Files.createDirectories(Path.of("n78-rel/inner"));
        Files.writeString(Path.of("n78-rel/file.txt"), "x");
        for (String given : new String[] { "n78-rel", "./n78-rel", "n78-rel/./inner", "n78-rel/../n78-rel", "n78-rel/inner/..",
                "n78-rel/", "n78-rel/file.txt", "absent-n78", "./absent-n78", "a/../absent-n78", "", "." }) {
            System.out.println("[" + given + "]: " + attempt(() -> SimpleFileServer.createFileHandler(Path.of(given)) == null));
        }
        Files.createDirectory(root.resolve("d"));
        Files.writeString(root.resolve("d/f.txt"), "x");
        for (String given : new String[] { ROOT + "/d/../d", ROOT + "/d/./f.txt", ROOT + "/d/../absent", ROOT + "/d/", ROOT + "//d" }) {
            System.out.println("[" + given.replace(ROOT, "<root>") + "]: "
                    + attempt(() -> SimpleFileServer.createFileHandler(Path.of(given)) == null));
        }
        Files.createSymbolicLink(root.resolve("dlink"), root.resolve("d"));
        System.out.println("a directory named through a link: " + attempt(() -> SimpleFileServer.createFileHandler(root.resolve("dlink")) == null));
        System.out.println("server of null, a relative path, NONE: " + attempt(() -> SimpleFileServer.createFileServer(null, Path.of("absent-n78"), OutputLevel.NONE)));
        System.out.println("server of null, a relative path, null: " + attempt(() -> SimpleFileServer.createFileServer(new InetSocketAddress(0), Path.of("absent-n78"), null)));
        System.out.println("server of an address, null, INFO: " + attempt(() -> SimpleFileServer.createFileServer(new InetSocketAddress(0), null, OutputLevel.INFO)));
        System.out.println("filter of null, NONE: " + attempt(() -> SimpleFileServer.createOutputFilter(null, OutputLevel.NONE)));
        System.out.println("OutputLevel.valueOf(\"INFO\"): " + OutputLevel.valueOf("INFO") + " ordinal " + OutputLevel.VERBOSE.ordinal());

        System.out.println("--- what a listing and a 404 page make of each character");
        Path chars = Files.createDirectory(root.resolve("chars"));
        StringBuilder asked = new StringBuilder();
        for (int c = 0x20; c < 0x7f; c++) {
            if (c == '/') {
                continue;
            }
            Files.writeString(chars.resolve("a" + (char) c + "b"), "x");
        }
        Files.writeString(chars.resolve("a\u00a0b"), "x");
        Files.writeString(chars.resolve("a\u3042b"), "x");
        Files.writeString(chars.resolve("a\tb"), "x");
        Files.writeString(chars.resolve("a\u007fb"), "x");
        HttpServer server = SimpleFileServer.createFileServer(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), root,
                OutputLevel.NONE);
        server.start();
        int port = server.getAddress().getPort();
        String listing = ask(port, "GET /chars/");
        java.util.TreeMap<String, String> lines = new java.util.TreeMap<>();
        for (String line : listing.split("\n")) {
            if (line.startsWith("<li>")) {
                String href = between(line, "href=\"", "\">");
                String text = between(line, "\">", "</a>");
                lines.put(text, "href " + href + " text " + text);
            }
        }
        lines.values().forEach(System.out::println);
        for (int c = 0x20; c < 0x7f; c++) {
            String encoded = String.format("%%%02X", c);
            String answer = ask(port, "GET /zz" + encoded + "zz");
            asked.append(encoded).append(' ').append(status(answer).substring(9, 12)).append(' ')
                .append(between(answer, "<p>", "</p>")).append('\n');
        }
        String accent = ask(port, "GET /zz%C3%A9%E3%81%82zz");
        asked.append("%C3%A9%E3%81%82 ").append(between(accent, "<p>", "</p>")).append(' ')
            .append(field(accent, "Content-length")).append('\n');
        System.out.print(asked);
        System.out.println("a 404 of a query: " + between(ask(port, "GET /absent?q=%3Cx%3E"), "<p>", "</p>"));
        System.out.println("a 404 of a raw ' and \": " + between(ask(port, "GET /ab'\"c"), "<p>", "</p>"));

        System.out.println("--- redirects and headings of encoded paths");
        Files.createDirectory(root.resolve("sp ace"));
        Files.createDirectory(root.resolve("pct%41"));
        Files.createDirectory(root.resolve("\u00e9"));
        for (String line : new String[] { "GET /sp%20ace", "GET /sp%20ace?a=%20b&c", "GET /pct%2541", "GET /%C3%A9", "GET /sp%20ace?",
                "GET /sp%20ace#frag" }) {
            String answer = ask(port, line);
            System.out.println(line + " -> " + status(answer) + " " + field(answer, "Location"));
        }
        for (String line : new String[] { "GET /sp%20ace/", "GET /pct%2541/", "GET /%C3%A9/", "GET /sp%20ace/?q=1" }) {
            String answer = ask(port, line);
            System.out.println(line + " -> " + status(answer) + " " + between(answer, "<h1>", "</h1>"));
        }

        System.out.println("--- the time of a directory's index, of a listing, of odd times");
        Path indexed = Files.createDirectory(root.resolve("indexed"));
        Files.writeString(indexed.resolve("index.html"), "<p>i</p>");
        Files.setLastModifiedTime(indexed.resolve("index.html"), FileTime.fromMillis(1_000_000_000_000L));
        Files.setLastModifiedTime(indexed, FileTime.fromMillis(1_100_000_000_000L));
        System.out.println("index: " + field(ask(port, "GET /indexed/"), "Last-modified"));
        String[] times = { "0", "-1", "999", "1500", "-86400001", "-2208988800000", "-12219292800001", "253402300799000",
                "253402300800000", "1000000000999" };
        for (String millis : times) {
            Files.writeString(root.resolve("t" + millis + ".txt"), "x");
            Files.setLastModifiedTime(root.resolve("t" + millis + ".txt"), FileTime.fromMillis(Long.parseLong(millis)));
            System.out.println(millis + ": " + field(ask(port, "HEAD /t" + millis + ".txt"), "Last-modified"));
        }
        Files.writeString(root.resolve("empty.txt"), "");
        String empty = ask(port, "HEAD /empty.txt");
        System.out.println("HEAD of an empty file: " + empty.replaceAll("(?m)^Date: .*$", "Date: <now>").replaceAll("(?m)^Last-modified: .*$", "Last-modified: <then>"));
        System.out.println("the Date of a response: " + field(ask(port, "HEAD /empty.txt"), "Date"));
        Files.writeString(root.resolve("f."), "x");
        Files.writeString(root.resolve("f.tXt"), "x");
        Files.createDirectory(root.resolve("d.txt"));
        Files.writeString(root.resolve("d.txt/noext"), "x");
        System.out.println("f.: " + field(ask(port, "HEAD /f."), "Content-type") + "; f.tXt: " + field(ask(port, "HEAD /f.tXt"), "Content-type")
                + "; d.txt/noext: " + field(ask(port, "HEAD /d.txt/noext"), "Content-type"));
        System.out.println("GET with a body: " + status(raw(port, "GET /f.tXt HTTP/1.1\r\nHost: p\r\nContent-Length: 3\r\nConnection: close\r\n\r\nabc")));
        System.out.println("a directory's index that is a directory: " + attempt(() -> {
            Path d = Files.createDirectory(root.resolve("dirindex"));
            Files.createDirectory(d.resolve("index.html"));
            String answer = ask(port, "GET /dirindex/");
            return status(answer) + " " + field(answer, "Content-type") + " " + between(answer, "<ul>", "</ul>").replace("\n", "|");
        }));
        System.out.println("a hidden index.html: " + attempt(() -> {
            Path d = Files.createDirectory(root.resolve("hiddenindex"));
            Files.writeString(d.resolve("index.htm"), "htm");
            Files.writeString(d.resolve("index.html"), "html");
            String answer = ask(port, "GET /hiddenindex/");
            return status(answer) + " " + field(answer, "Content-type") + " " + answer.substring(answer.indexOf("\n\n") + 2);
        }));
        server.stop(0);

        System.out.println("--- where the filter of a server made with a level writes");
        PrintStream standard = System.out;
        ByteArrayOutputStream before = new ByteArrayOutputStream();
        ByteArrayOutputStream after = new ByteArrayOutputStream();
        System.setOut(new PrintStream(before, true, StandardCharsets.UTF_8));
        HttpServer logged = SimpleFileServer.createFileServer(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), root,
                OutputLevel.INFO);
        System.setOut(new PrintStream(after, true, StandardCharsets.UTF_8));
        logged.start();
        ask(logged.getAddress().getPort(), "GET /f.tXt");
        Thread.sleep(200);
        logged.stop(0);
        System.setOut(standard);
        System.out.println("the System.out at creation: " + before.size() + " octets; the one set later: " + after.size() + " octets");
        System.out.println("filters of the context: " + logged.createContext("/other").getServer().getClass().getName().startsWith("sun."));

        System.out.println("--- the filter around a handler of a program's own");
        for (OutputLevel level : new OutputLevel[] { OutputLevel.INFO, OutputLevel.VERBOSE }) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            HttpServer own = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            Filter filter = SimpleFileServer.createOutputFilter(out, level);
            own.createContext("/own", exchange -> {
                exchange.getResponseHeaders().add("X-Mine", "1");
                exchange.getResponseHeaders().add("X-Mine", "2");
                exchange.sendResponseHeaders(201, 5);
                standard.println("fields once the head went: " + exchange.getResponseHeaders());
                exchange.getResponseBody().write("hello".getBytes(StandardCharsets.UTF_8));
                exchange.close();
            }).getFilters().add(filter);
            own.createContext("/chunked", exchange -> {
                exchange.sendResponseHeaders(200, 0);
                standard.println("fields once a chunked head went: " + exchange.getResponseHeaders());
                exchange.close();
            }).getFilters().add(filter);
            own.createContext("/none", exchange -> {
                exchange.sendResponseHeaders(204, -1);
                standard.println("fields once a head of no body went: " + exchange.getResponseHeaders());
            }).getFilters().add(filter);
            own.createContext("/head", exchange -> {
                exchange.sendResponseHeaders(200, 7);
                standard.println("fields once a HEAD's head went: " + exchange.getResponseHeaders());
                exchange.close();
            }).getFilters().add(filter);
            own.createContext("/throws", exchange -> {
                throw new java.io.IOException("thrown");
            }).getFilters().add(filter);
            own.createContext("/open", exchange -> {
            }).getFilters().add(filter);
            own.createContext("/attr", exchange -> {
                SimpleFileServer.createFileHandler(root).handle(exchange);
                standard.println("context attributes after the file handler: " + exchange.getHttpContext().getAttributes());
            }).getFilters().add(filter);
            own.start();
            int p = own.getAddress().getPort();
            ask(p, "GET /own?x=%20y");
            ask(p, "GET /chunked");
            ask(p, "GET /none");
            ask(p, "HEAD /head");
            raw(p, "GET /throws HTTP/1.1\r\nHost: probe\r\nConnection: close\r\n\r\n");
            new Thread(() -> {
                try {
                    raw(p, "GET /open HTTP/1.1\r\nHost: probe\r\nConnection: close\r\n\r\n");
                }
                catch (Exception ignored) {
                }
            }).start();
            ask(p, "GET /attr/%C3%A9.txt");
            Files.writeString(root.resolve("\u00e9.txt"), "x");
            ask(p, "GET /attr/%C3%A9.txt");
            raw(p, "GET /own HTTP/1.0\r\nHost: probe\r\nUser-Agent: a b\r\n\r\n");
            Thread.sleep(300);
            own.stop(0);
            System.out.println("=== " + level);
            System.out.println(new String(out.toByteArray(), StandardCharsets.UTF_8).replace(ROOT, "<root>")
                .replaceAll("(?m)^(. )?Date: .*$", "$1Date: <now>")
                .replaceAll("\\[\\d\\d/\\w+/\\d{4}:\\d\\d:\\d\\d:\\d\\d ", "[<when> "));
            System.out.println("raw octets of the first line: " + java.util.HexFormat.of().formatHex(out.toByteArray(), 0,
                    Math.min(16, out.size())) + " line end " + (new String(out.toByteArray(), StandardCharsets.UTF_8).contains("\r\n") ? "CRLF" : "LF"));
        }
        System.out.println("cwd " + (cwd != null));
    }
}
