// Written here (.kb/java-frontend-provenance.md): what Served.java left open of a JDK's
// SimpleFileServer -- a relative directory that exists, the type of each extension, a
// context that is not the root, entries that cannot be read, the order of a listing
// against the order Files.list gives, names of marks in a listing and in a refusal.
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
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

public class More {

    static String raw(int port, String request) throws Exception {
        try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
            socket.setSoTimeout(3000);
            OutputStream out = socket.getOutputStream();
            out.write(request.getBytes(StandardCharsets.ISO_8859_1));
            out.flush();
            InputStream in = socket.getInputStream();
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            in.transferTo(all);
            return new String(all.toByteArray(), StandardCharsets.UTF_8).replace("\r", "");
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
        }
        return null;
    }

    static String status(String answer) {
        return answer.substring(0, answer.indexOf('\n'));
    }

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("k15-more").toRealPath();
        String[] extensions = { "txt", "text", "htm", "html", "xhtml", "css", "js", "mjs", "json", "xml", "csv", "md", "java",
                "c", "h", "py", "sh", "png", "jpg", "jpeg", "gif", "svg", "ico", "bmp", "webp", "tif", "tiff", "pdf", "zip",
                "gz", "tar", "jar", "wasm", "class", "bin", "exe", "mp3", "mp4", "wav", "ogg", "webm", "avi", "mov", "mpeg",
                "woff", "woff2", "ttf", "otf", "doc", "rtf", "ps", "yaml", "yml", "toml", "properties", "log", "TXT", "Html" };
        for (String extension : extensions) {
            Files.writeString(root.resolve("f." + extension), "x");
        }
        Files.writeString(root.resolve("two.tar.gz"), "x");
        Files.writeString(root.resolve("q\"u'o#t?e%25.txt"), "x");
        Files.writeString(root.resolve("😀.txt"), "x");
        Path locked = Files.writeString(root.resolve("locked.txt"), "x");
        Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("---------"));
        Path shut = Files.createDirectory(root.resolve("shut"));
        Files.writeString(shut.resolve("in.txt"), "x");
        Files.setPosixFilePermissions(shut, PosixFilePermissions.fromString("---------"));
        Files.createDirectory(root.resolve("dir"));
        Files.writeString(root.resolve("dir/.index.html"), "x");
        Files.createDirectory(root.resolve("linkedindex"));
        Files.createSymbolicLink(root.resolve("linkedindex/index.html"), root.resolve("f.txt"));
        Files.createDirectory(root.resolve("order"));
        for (String name : new String[] { "b", "a", "C", "10", "9", "z.txt", "é", "B" }) {
            Files.writeString(root.resolve("order").resolve(name), "x");
        }

        System.out.println("--- a relative directory that exists");
        try {
            SimpleFileServer.createFileHandler(Path.of("."));
            System.out.println("made");
        }
        catch (Throwable thrown) {
            System.out.println(thrown);
        }

        HttpServer server = SimpleFileServer.createFileServer(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), root,
                OutputLevel.NONE);
        server.start();
        int port = server.getAddress().getPort();
        System.out.println("--- the type of each extension");
        StringBuilder types = new StringBuilder();
        for (String extension : extensions) {
            types.append(extension).append('=').append(field(ask(port, "HEAD /f." + extension), "Content-type")).append("; ");
        }
        System.out.println(types);
        System.out.println("two.tar.gz=" + field(ask(port, "HEAD /two.tar.gz"), "Content-type"));
        System.out.println("--- entries that cannot be read");
        System.out.println("a file of no permission: " + status(ask(port, "GET /locked.txt")));
        System.out.println("a directory of no permission: " + status(ask(port, "GET /shut/")) + "; a file in it: "
                + status(ask(port, "GET /shut/in.txt")));
        System.out.println("a directory whose index is hidden: " + status(ask(port, "GET /dir/")) + " "
                + field(ask(port, "GET /dir/"), "Content-type"));
        System.out.println("a directory whose index is a link: " + status(ask(port, "GET /linkedindex/")) + " "
                + field(ask(port, "GET /linkedindex/"), "Content-type"));
        System.out.println("--- marks in names");
        String listing = ask(port, "GET /");
        for (String line : listing.split("\n")) {
            if (line.contains("u'o") || line.contains(".txt\">\uD83D") || line.contains("locked") || line.contains("shut")) {
                System.out.println(line);
            }
        }
        String refused = ask(port, "GET /a%3Cb%3E%26%22'x");
        System.out.println(status(refused) + " " + refused.substring(refused.indexOf("<p>"), refused.indexOf("</p>") + 4));
        System.out.println("a slash written %2F: " + status(ask(port, "GET /order%2Fa")));
        System.out.println("a redirect asked by HEAD: " + status(ask(port, "HEAD /order")) + " "
                + field(ask(port, "HEAD /order"), "Location"));
        System.out.println("--- the order of a listing, and the order Files.list gives");
        List<String> listed = new ArrayList<>();
        for (String line : ask(port, "GET /order/").split("\n")) {
            if (line.startsWith("<li>")) {
                listed.add(line.substring(line.indexOf("\">") + 2, line.indexOf("</a>")));
            }
        }
        List<String> walked = new ArrayList<>();
        try (Stream<Path> entries = Files.list(root.resolve("order"))) {
            entries.forEach(entry -> walked.add(entry.getFileName().toString()));
        }
        System.out.println(listed + " " + (listed.equals(walked) ? "as Files.list" : "not as Files.list: " + walked));
        server.stop(0);

        System.out.println("--- a context that is not the root");
        HttpServer under = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        under.createContext("/files", SimpleFileServer.createFileHandler(root));
        under.createContext("/slash/", SimpleFileServer.createFileHandler(root));
        under.start();
        int other = under.getAddress().getPort();
        for (String line : new String[] { "GET /files/f.txt", "GET /files", "GET /files/", "GET /filesf.txt", "GET /files/order",
                "GET /slash/f.txt", "GET /slash/order", "GET /slash" }) {
            String answer = ask(other, line);
            System.out.println(line + " -> " + status(answer) + (field(answer, "Location") == null ? "" : " to " + field(answer, "Location"))
                    + (field(answer, "Content-type") == null ? "" : " " + field(answer, "Content-type")));
        }
        String title = ask(other, "GET /files/order/");
        System.out.println(title.substring(title.indexOf("<h1>"), title.indexOf("</h1>") + 5));
        under.stop(0);
        Files.setPosixFilePermissions(shut, PosixFilePermissions.fromString("rwx------"));
    }
}
