// Written here (.kb/java-frontend-provenance.md): whether a JDK's SimpleFileServer
// redirects a directory asked with an encoded slash at its end, and whether the output
// filter's line follows the default locale (run with -Duser.language=.. -Duser.country=..).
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
import java.util.Locale;

public class Probe6 {

    static String raw(int port, String request) throws Exception {
        try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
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
        Path root = Files.createTempDirectory(Path.of("").toAbsolutePath(), "n78-probe6").toRealPath();
        Files.createDirectory(root.resolve("sub"));
        ByteArrayOutputStream lines = new ByteArrayOutputStream();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", SimpleFileServer.createFileHandler(root)).getFilters()
            .add(SimpleFileServer.createOutputFilter(lines, OutputLevel.INFO));
        server.start();
        for (String path : new String[] { "/sub%2F", "/sub%2F?q", "/sub/%2F" }) {
            String answer = raw(server.getAddress().getPort(), "GET " + path + " HTTP/1.1\r\nHost: p\r\nConnection: close\r\n\r\n");
            String location = "";
            for (String line : answer.split("\n")) {
                if (line.startsWith("Location: ")) {
                    location = " to " + line.substring(10);
                }
            }
            System.out.println(path + " -> " + answer.substring(9, 12) + location + (answer.contains("Directory listing") ? " listing" : ""));
        }
        Thread.sleep(100);
        server.stop(0);
        System.out.println("locale " + Locale.getDefault() + ": "
                + lines.toString(StandardCharsets.UTF_8).split("\n")[0].replaceAll(":\\d\\d:\\d\\d:\\d\\d ", ":<hh:mm:ss> "));
    }
}
