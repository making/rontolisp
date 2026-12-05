// Written here (.kb/java-frontend-provenance.md): which path below its context a JDK's
// SimpleFileServer resolves -- the attribute it leaves and the status, under contexts
// with and without a slash at their end, for a root named through a link, a root whose
// name is hidden, and requests with dot segments, empty segments and a context's path
// followed by no slash.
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

public class Probe4 {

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

    public static void main(String[] args) throws Exception {
        Path base = Files.createTempDirectory(Path.of("").toAbsolutePath(), "n78-probe4").toRealPath();
        String BASE = base.toString();
        Path real = Files.createDirectory(base.resolve("site"));
        Path hidden = Files.createDirectory(base.resolve(".site"));
        Path link = Files.createSymbolicLink(base.resolve("linked"), real);
        for (Path root : new Path[] { real, hidden }) {
            Files.writeString(root.resolve("f.txt"), "file\n");
            Files.createDirectory(root.resolve("sub"));
            Files.writeString(root.resolve("sub/in.txt"), "in\n");
        }
        String[] paths = { "/", "/f.txt", "/sub", "/sub/", "/sub/in.txt", "/./f.txt", "/sub/../f.txt", "/sub/.", "/sub/./", "/.",
                "//f.txt", "/sub//in.txt", "/v", "/v/", "/vf.txt", "/vsub", "/vsub/", "/v/f.txt", "/v//f.txt", "/v/sub/", "/v/./f.txt",
                "/v/sub/..", "/v/.", "/w", "/w/", "/w/f.txt", "/w//f.txt", "/w/sub", "/w/sub/in.txt" };
        for (Path root : new Path[] { real, hidden, link }) {
            System.out.println("=== the root " + root.toString().replace(BASE, "<base>"));
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            for (String context : new String[] { "/", "/v", "/w/" }) {
                server.createContext(context, SimpleFileServer.createFileHandler(root)).getFilters()
                    .add(SimpleFileServer.createOutputFilter(out, OutputLevel.VERBOSE));
            }
            server.start();
            for (String path : paths) {
                if (path.startsWith("//")) {
                    continue;
                }
                out.reset();
                String answer = raw(server.getAddress().getPort(), "GET " + path + " HTTP/1.1\r\nHost: p\r\nConnection: close\r\n\r\n");
                Thread.sleep(30);
                String resource = "-";
                for (String line : out.toString(StandardCharsets.UTF_8).split("\n")) {
                    if (line.startsWith("Resource requested: ")) {
                        resource = line.substring("Resource requested: ".length()).replace(BASE, "<base>");
                    }
                }
                String location = "";
                for (String line : answer.split("\n")) {
                    if (line.startsWith("Location: ")) {
                        location = " to " + line.substring(10);
                    }
                }
                String kind = answer.contains("Directory listing") ? " listing" : answer.contains("File not found") ? " not-found-page" : "";
                System.out.println(path + " -> " + answer.substring(9, 12) + location + kind + " [" + resource + "]");
            }
            server.stop(0);
        }
    }
}
