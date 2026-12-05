// Written here (.kb/java-frontend-provenance.md): the type a JDK's SimpleFileServer gives
// each extension of a list of candidates read as the program runs (candidates.txt: the
// names of /etc/mime.types, of Python's mimetypes table on this host, and every name of
// one to three lower-case letters and digits; none of a JDK's), each asked of the server
// by a HEAD request for a file of that extension.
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
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public class Types {

    public static void main(String[] args) throws Exception {
        List<String> candidates = Files.readAllLines(Path.of(args[0]));
        Path root = Files.createTempDirectory(Path.of("").toAbsolutePath(), "n78-types").toRealPath();
        for (String extension : candidates) {
            Files.writeString(root.resolve("f." + extension), "x");
        }
        HttpServer server = SimpleFileServer.createFileServer(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), root,
                OutputLevel.NONE);
        server.start();
        int port = server.getAddress().getPort();
        Map<String, String> typed = new TreeMap<>();
        for (String extension : candidates) {
            try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
                OutputStream out = socket.getOutputStream();
                out.write(("HEAD /f." + extension + " HTTP/1.1\r\nHost: p\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.ISO_8859_1));
                out.flush();
                InputStream in = socket.getInputStream();
                ByteArrayOutputStream all = new ByteArrayOutputStream();
                in.transferTo(all);
                String type = null;
                for (String line : all.toString(StandardCharsets.ISO_8859_1).split("\r\n")) {
                    if (line.toLowerCase().startsWith("content-type:")) {
                        type = line.substring("content-type:".length()).trim();
                    }
                }
                if (!"application/octet-stream".equals(type)) {
                    typed.put(extension, type);
                }
            }
        }
        server.stop(0);
        System.out.println(candidates.size() + " extensions asked, " + typed.size() + " typed:");
        typed.forEach((extension, type) -> System.out.println(extension + " " + type));
    }
}
